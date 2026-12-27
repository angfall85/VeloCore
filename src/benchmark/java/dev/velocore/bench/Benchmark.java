package dev.velocore.bench;

import com.mojang.logging.LogUtils;
import dev.velocore.Meter;
import dev.velocore.MixinAudit;
import dev.velocore.ModuleSelector;
import dev.velocore.Stats;
import dev.velocore.VeloCore;
import dev.velocore.client.PositionTableState;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Development source set only. No existing profile is accepted. */
@Mod(value = VeloCore.MOD_ID, dist = Dist.CLIENT)
public final class Benchmark {
    private static final String WORLD = "VeloCore-Test";
    private static final long SEED = 2101202601L;
    private static final long SECOND = 1_000_000_000L;
    private enum State { MENU, SCREEN, BUSY, LOADING, POSITION, WARMUP, RECORD, ARRIVE, REBUILD, CHUNKS, COLLECT, DONE }

    private final ChunkProbe chunks = new ChunkProbe();
    private final RenderProbe render = new RenderProbe();
    private final Meter meter = Boolean.getBoolean("velocore.control") ? null : new Meter();
    private State state = State.MENU;
    private long startup, opened, ready, start, deadline = System.nanoTime() + 300 * SECOND;
    private double loadMs;
    private int frames;
    private boolean reload;
    private int visit = 1;
    private final int visits = Integer.getInteger("velocore.visits", 2);
    private final long interval = Integer.getInteger("velocore.seconds", 45) * SECOND;
    private final Lifetime lifetime = new Lifetime();
    private Path profile;
    private Map<String, Object> report;
    private CompletableFuture<List<ChunkProbe.Request>> requests;
    private final ScreenProbe screenProbe = Boolean.getBoolean("velocore.screenProbe") ? new ScreenProbe() : null;
    private Map<String, Object> screenResult;
    private final double speed = Double.parseDouble(System.getProperty("velocore.fly", "0"));
    private final Flight flight = speed > 0 ? new Flight(speed) : null;

    public Benchmark() {
        // The test JAR (benchJar) is inert in a real client unless a probe is requested.
        if (System.getProperty("velocore.connectProbe") != null) {
            new ConnectProbe().register();
            return;
        }
        if (System.getProperty("velocore.bench") == null) {
            LogUtils.getLogger().info("VeloCore test JAR without -Dvelocore.bench: benchmark inactive");
            return;
        }
        NeoForge.EVENT_BUS.addListener(this::frame);
        NeoForge.EVENT_BUS.addListener(chunks::loaded);
        if (flight != null) {
            NeoForge.EVENT_BUS.addListener(flight::chunk);
            NeoForge.EVENT_BUS.addListener(flight::tick);
        }
    }

    private void frame(RenderFrameEvent.Post event) {
        if (state == State.BUSY || state == State.DONE) return;
        try {
            advance();
        } catch (IllegalStateException ex) {
            state = State.DONE;
            if (meter != null) meter.cancel();
            LogUtils.getLogger().error("VeloCore benchmark rejected", ex);
            Minecraft.getInstance().stop();
        }
    }

    private void advance() {
        var mc = Minecraft.getInstance();
        long now = System.nanoTime();
        if (now > deadline) throw new IllegalStateException("Benchmark timeout in " + state);
        switch (state) {
            case MENU -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getOverlay() != null) return;
                if (startup == 0) startup = ManagementFactory.getRuntimeMXBean().getUptime();
                if (screenProbe != null && screenResult == null) {
                    state = State.SCREEN;
                    return;
                }
                if (mc.getWindow().getWidth() != 1280 || mc.getWindow().getHeight() != 720) {
                    org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1280, 720);
                }
                profile = mc.gameDirectory.toPath().toAbsolutePath().normalize();
                if (!profile.endsWith("bench-" + System.getProperty("velocore.bench"))
                        || Files.exists(profile.resolve("saves").resolve(WORLD))) {
                    throw new IllegalStateException("Refusing existing test world or unexpected profile");
                }
                state = State.BUSY;
                mc.tell(() -> open(mc));
            }
            case SCREEN -> {
                if (!screenProbe.frame(mc)) return;
                screenResult = screenProbe.result();
                LogUtils.getLogger().info("VeloCore screen probe finished: ok={}", screenResult.get("ok"));
                deadline = System.nanoTime() + 300 * SECOND;
                state = State.MENU;
            }
            case LOADING -> {
                if (mc.level == null || mc.player == null || mc.screen != null || mc.getOverlay() != null) return;
                loadMs = (now - opened) / 1e6;
                mc.mouseHandler.releaseMouse();
                var server = mc.getSingleplayerServer();
                var id = mc.player.getUUID();
                server.execute(() -> {
                    var world = server.overworld();
                    world.setDayTime(6000);
                    world.setWeatherParameters(60000, 0, false, false);
                    var player = server.getPlayerList().getPlayer(id);
                    if (flight == null) player.teleportTo(world, 8.5, 176, 8.5, 0, 30);
                    else player.teleportTo(world, 8.5, Flight.Y, flight.lane(), Flight.YAW, Flight.PITCH);
                });
                state = State.POSITION;
            }
            case POSITION -> {
                if (!positioned(mc)) return;
                ready = now;
                lifetime.mark(visit, "position");
                state = State.WARMUP;
                LogUtils.getLogger().info("VeloCore benchmark warmup, reload={}", reload);
            }
            case WARMUP -> {
                if (now - ready < 15 * SECOND) return;
                validate(mc);
                // The rendered world (shaders, mods) for visual checks; taken before the measured window starts.
                net.minecraft.client.Screenshot.grab(mc.gameDirectory, "world-" + scenario() + ".png", mc.getMainRenderTarget(), message -> {});
                lifetime.mark(visit, "warm");
                lifetime.begin(mc);
                frames = 0;
                start = now;
                if (flight != null) flight.begin(mc);
                if (meter != null) meter.start(now);
                state = State.RECORD;
            }
            case RECORD -> {
                if (mc.screen != null || mc.getOverlay() != null || !(flight == null ? positioned(mc) : flight.onCourse(mc)) || mc.isPaused()) {
                    throw new IllegalStateException("Interrupted measurement");
                }
                frames++;
                if (meter != null) meter.frame(now);
                if (now - start < interval) return;
                var allocation = lifetime.end();
                validate(mc);
                report = meter == null ? new LinkedHashMap<>() : meter.finish();
                if (flight != null) flight.end(mc, now);
                report.put("scenario", scenario());
                report.put("allocation", allocation);
                report.put("visit", visit);
                report.put("sectionPositionsActive", hasTable(mc));
                var modules = new LinkedHashMap<String, Boolean>();
                modules.put("sectionPositions", hasTable(mc));
                modules.put("chunkPacking", ModuleSelector.isModuleEnabled("chunkPacking"));
                modules.put("surfaceContext", ModuleSelector.isModuleEnabled("surfaceContext"));
                modules.put("aquiferScratch", ModuleSelector.isModuleEnabled("aquiferScratch"));
                modules.put("climateLookup", ModuleSelector.isModuleEnabled("climateLookup"));
                modules.put("materialRules", ModuleSelector.isModuleEnabled("materialRules"));
                modules.put("surfaceSequence", ModuleSelector.isModuleEnabled("surfaceSequence"));
                modules.put("jigsawJoints", ModuleSelector.isModuleEnabled("jigsawJoints"));
                modules.put("noiseBuffers", ModuleSelector.isModuleEnabled("noiseBuffers"));
                modules.put("noiseWrap", ModuleSelector.isModuleEnabled("noiseWrap"));
                modules.put("aquiferSearch", ModuleSelector.isModuleEnabled("aquiferSearch"));
                modules.put("beardifierBounds", ModuleSelector.isModuleEnabled("beardifierBounds"));
                modules.put("blockCounts", ModuleSelector.isModuleEnabled("blockCounts"));
                modules.put("brainTick", ModuleSelector.isModuleEnabled("brainTick"));
                modules.put("poiScan", ModuleSelector.isModuleEnabled("poiScan"));
                modules.put("blockCollision", ModuleSelector.isModuleEnabled("blockCollision"));
                modules.put("skyColor", ModuleSelector.isModuleEnabled("skyColor"));
                modules.put("shaderSamplers", ModuleSelector.isModuleEnabled("shaderSamplers"));
                modules.put("modelVariants", ModuleSelector.isModuleEnabled("modelVariants"));
                report.put("modules", modules);
                report.put("mixinAudit", MixinAudit.verify());
                report.put("config", ConfigProbe.report());
                if (screenResult != null) report.put("screenProbe", screenResult);
                lifetime.mark(visit, "measured");
                report.put("seed", SEED);
                report.put("metricsEnabled", meter != null);
                report.put("startupMs", startup);
                report.put("worldLoadMs", loadMs);
                report.put("warmupMs", (start - ready) / 1e6);
                report.put("elapsedNs", now - start);
                report.put("referenceFrames", frames);
                report.put("referenceFps", frames * 1e9 / (now - start));
                report.put("profile", System.getProperty("velocore.bench"));
                report.put("java", System.getProperty("java.version"));
                report.put("graphics", Map.of("width", mc.getWindow().getWidth(), "height", mc.getWindow().getHeight(),
                        "renderDistance", mc.options.renderDistance().get(), "simulationDistance", mc.options.simulationDistance().get(),
                        "graphics", mc.options.graphicsMode().get().name(), "vsync", mc.options.enableVsync().get(),
                        "maxFps", mc.options.framerateLimit().get(), "fov", mc.options.fov().get()));
                report.put("blendCheck", render.checkBlend(mc, start));
                if (flight != null) {
                    state = State.ARRIVE;
                    return;
                }
                state = State.REBUILD;
                LogUtils.getLogger().info("VeloCore benchmark window complete. Rebuilding all sections.");
                render.beginRebuild(mc, now);
            }
            case ARRIVE -> {
                if (!flight.settled(mc, now)) return;
                net.minecraft.client.Screenshot.grab(mc.gameDirectory, "flight-" + scenario() + ".png", mc.getMainRenderTarget(), message -> {});
                state = State.REBUILD;
                LogUtils.getLogger().info("VeloCore benchmark flight complete. Rebuilding all sections.");
                render.beginRebuild(mc, now);
            }
            case REBUILD -> {
                if (!render.rebuildFrame(mc, now)) return;
                report.put("rebuild", render.rebuildResult());
                state = State.CHUNKS;
                LogUtils.getLogger().info("VeloCore benchmark rebuild complete. Probing chunks.");
                var server = mc.getSingleplayerServer();
                requests = CompletableFuture.supplyAsync(() -> {
                    if (flight != null) flight.check(server.overworld());
                    return chunks.run(server.overworld());
                }, server);
            }
            case CHUNKS -> {
                if (!requests.isDone()) return;
                state = State.BUSY;
                mc.tell(() -> finish(mc));
            }
            case COLLECT -> collect(mc);
        }
    }

    private boolean positioned(Minecraft mc) {
        var p = mc.player;
        if (flight != null) {
            return p != null && p.isSpectator() && Math.abs(p.getX() - 8.5) < 0.001 && Math.abs(p.getY() - Flight.Y) < 0.001
                    && Math.abs(p.getZ() - flight.lane()) < 0.001 && Math.abs(p.getXRot() - Flight.PITCH) < 0.01 && Math.abs(p.getYRot() - Flight.YAW) < 0.01;
        }
        return p != null && p.isSpectator() && Math.abs(p.getX() - 8.5) < 0.001
                && Math.abs(p.getY() - 176) < 0.001 && Math.abs(p.getZ() - 8.5) < 0.001
                && Math.abs(p.getXRot() - 30) < 0.01 && Math.abs(p.getYRot()) < 0.01;
    }

    private void validate(Minecraft mc) {
        if (!(flight != null && state == State.RECORD ? flight.onCourse(mc) : positioned(mc)) || mc.getWindow().getWidth() != 1280 || mc.getWindow().getHeight() != 720
                || mc.options.enableVsync().get() || mc.options.framerateLimit().get() != 260
                || mc.options.renderDistance().get() != 10 || mc.options.simulationDistance().get() != 8
                || !mc.options.graphicsMode().get().name().equals("FANCY") || mc.options.fov().get() != 70
                || mc.level.getDayTime() != 6000 || mc.level.isRaining()) {
            throw new IllegalStateException("Unexpected camera, graphics or world conditions: "
                    + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + " time=" + mc.level.getDayTime());
        }
    }

    private void open(Minecraft mc) {
        lifetime.mark(visit, "opening");
        if (flight != null) flight.visit(visit);
        LogUtils.getLogger().info("VeloCore benchmark opening world, reload={}", reload);
        var flows = mc.createWorldOpenFlows();
        if (reload) {
            opened = System.nanoTime();
            flows.openWorld(WORLD, () -> { throw new IllegalStateException("Reopen failed"); });
        } else {
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            var settings = new LevelSettings(WORLD, GameType.SPECTATOR, false, Difficulty.PEACEFUL,
                    false, rules, WorldDataConfiguration.DEFAULT);
            opened = System.nanoTime();
            flows.createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                    WorldPresets::createNormalWorldDimensions, new TitleScreen());
        }
        state = State.LOADING;
    }

    private String scenario() {
        return visit == 1 ? "fresh" : visit == 2 ? "reload" : "reload" + (visit - 1);
    }

    private boolean hasTable(Minecraft mc) {
        return (Object) mc.levelRenderer instanceof PositionTableState state && state.velocore$hasPositionTable();
    }

    private void finish(Minecraft mc) {
        var samples = requests.join();
        var valid = samples.stream().filter(r -> r.elapsedNs() != null && r.generated() == !reload)
                .mapToLong(ChunkProbe.Request::elapsedNs).toArray();
        if (flight != null) report.put("flight", flight.result());
        report.put("chunkRequests", samples);
        report.put("chunkOperation", reload ? "load" : "generation");
        report.put("chunkTimes", Stats.times(valid));
        report.put("allChunksVerified", valid.length == samples.size());
        report.put("surfaceDigests", chunks.surface());
        try {
            Meter.write(profile.resolve(scenario() + ".json"), report);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot save benchmark", ex);
        }
        LogUtils.getLogger().info("VeloCore benchmark exported, verified chunks={}", valid.length);
        lifetime.watch(visit, mc);
        lifetime.mark(visit, "afterChunks");
        mc.level.disconnect();
        mc.disconnect();
        if (hasTable(mc)) throw new IllegalStateException("Position table survived disconnect");
        mc.setScreen(new TitleScreen());
        lifetime.mark(visit, "closed");
        requests = null;
        report = null;
        if (visit < visits) {
            visit++;
            reload = true;
            deadline = System.nanoTime() + 300 * SECOND;
            mc.tell(() -> open(mc));
        } else {
            // Leak check after every measurement is finished: explicit collections, frame by frame on the title
            // screen, until every world, server, connection, chunk cache and player of every visit is unreachable.
            deadline = System.nanoTime() + 120 * SECOND;
            state = State.COLLECT;
        }
    }

    private void collect(Minecraft mc) {
        if (!lifetime.collectStep(visit)) return;
        try {
            Meter.write(profile.resolve("lifetime.json"), lifetime.history());
            if (lifetime.retained()) {
                // Evidence for tools/HeapPath.java: which GC root or static field still holds the closed world.
                var diagnostic = ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
                diagnostic.dumpHeap(profile.resolve("retained.hprof").toString(), true);
                LogUtils.getLogger().warn("VeloCore benchmark: closed world still reachable, heap dump written");
            }
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        state = State.DONE;
        mc.stop();
    }
}
