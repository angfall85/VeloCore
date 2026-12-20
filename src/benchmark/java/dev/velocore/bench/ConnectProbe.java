package dev.velocore.bench;

import com.mojang.logging.LogUtils;
import dev.velocore.Meter;
import dev.velocore.MixinAudit;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client side of the client-server test (-Dvelocore.connectProbe=id, started with --quickPlayMultiplayer): waits until
 * the server world is shown, switches to spectator and visits four overworld places and the dimensions in -Dvelocore.connectDimensions by command, so the server sends new chunks,
 * records chunks, frame rate and the connection at each, takes screenshots, disconnects cleanly and quits.
 * The account must be an operator on the test server. Results go to connect-<id>.json in the game directory.
 */
final class ConnectProbe {
    private static final long SECOND = 1_000_000_000L;
    private record Place(String dimension, int x, int z) {}

    // Four places in the overworld (new chunks each time), then every dimension in -Dvelocore.connectDimensions.
    private static final List<Place> PLACES = places();

    private static List<Place> places() {
        List<Place> list = new ArrayList<>(List.of(new Place("minecraft:overworld", 0, 0), new Place("minecraft:overworld", 640, 0),
                new Place("minecraft:overworld", 640, 640), new Place("minecraft:overworld", -480, 320)));
        String dims = System.getProperty("velocore.connectDimensions", "");
        for (String d : dims.split(",")) {
            if (!d.isBlank()) list.add(new Place(d.trim(), 0, 0));
        }
        return List.copyOf(list);
    }
    private final String id = System.getProperty("velocore.connectProbe");
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> places = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    // Large modpacks need minutes from mod construction to the joined world.
    private long deadline = System.nanoTime() + 600 * SECOND;
    private long phaseStart;
    private int place = -1;
    private int frames;
    private long frameStart;
    private int step;
    private boolean done;

    void register() {
        NeoForge.EVENT_BUS.addListener(this::frame);
        LogUtils.getLogger().info("VeloCore connect probe {} waiting for the server world", id);
    }

    private void frame(RenderFrameEvent.Post event) {
        if (done) return;
        var mc = Minecraft.getInstance();
        long now = System.nanoTime();
        try {
            if (now > deadline) throw new IllegalStateException("timeout in step " + step + ", place " + place);
            advance(mc, now);
        } catch (RuntimeException e) {
            failures.add(e.toString());
            LogUtils.getLogger().error("VeloCore connect probe failed", e);
            finish(mc);
        }
    }

    private void advance(Minecraft mc, long now) {
        switch (step) {
            case 0 -> {
                if (mc.level == null || mc.player == null || mc.screen != null || mc.getOverlay() != null) return;
                if (mc.isLocalServer()) throw new IllegalStateException("connected to an integrated server, not to the test server");
                report.put("joinedAfterMs", ManagementFactory.getRuntimeMXBean().getUptime());
                report.put("server", mc.getCurrentServer() == null ? null : mc.getCurrentServer().ip);
                mc.player.connection.sendCommand("gamemode spectator");
                phaseStart = now;
                step = 1;
            }
            case 1 -> {
                if (!mc.player.isSpectator()) {
                    if (now - phaseStart > 15 * SECOND) throw new IllegalStateException("no spectator mode: is the account an operator?");
                    return;
                }
                nextPlace(mc, now);
            }
            case 2 -> {
                Place p = PLACES.get(place);
                boolean arrived = mc.level.dimension().location().toString().equals(p.dimension())
                        && Math.abs(mc.player.getX() - (p.x() + 0.5)) < 0.01 && Math.abs(mc.player.getZ() - (p.z() + 0.5)) < 0.01;
                if (!arrived) {
                    if (now - phaseStart > 30 * SECOND) throw new IllegalStateException("teleport to " + p + " not received");
                    return;
                }
                phaseStart = now;
                frames = 0;
                frameStart = now;
                step = 3;
            }
            case 3 -> {
                frames++;
                if (now - phaseStart < 12 * SECOND) return;
                int loaded = mc.level.getChunkSource().getLoadedChunksCount();
                // Heavy world generation (content mods) needs longer than 12 s; wait up to 90 s for the view area.
                if (loaded < 300 && now - phaseStart < 90 * SECOND) return;
                Place p = PLACES.get(place);
                var entry = new LinkedHashMap<String, Object>();
                entry.put("dimension", p.dimension());
                entry.put("secondsToLoad", (now - phaseStart) / 1e9);
                entry.put("x", p.x());
                entry.put("z", p.z());
                entry.put("loadedChunks", mc.level.getChunkSource().getLoadedChunksCount());
                entry.put("renderedSections", mc.levelRenderer.countRenderedSections());
                entry.put("entities", mc.level.getEntityCount());
                entry.put("fps", frames * 1e9 / (now - frameStart));
                entry.put("connected", mc.getConnection() != null && mc.getConnection().getConnection().isConnected());
                places.add(entry);
                if (!(Boolean) entry.get("connected")) throw new IllegalStateException("connection lost at " + p);
                if ((Integer) entry.get("loadedChunks") < 300) throw new IllegalStateException("only " + entry.get("loadedChunks") + " chunks at " + p);
                Screenshot.grab(mc.gameDirectory, "connect-" + id + "-" + place + ".png", mc.getMainRenderTarget(), message -> {});
                if (place + 1 < PLACES.size()) nextPlace(mc, now);
                else finish(mc);
            }
            default -> { }
        }
    }

    private void nextPlace(Minecraft mc, long now) {
        place++;
        Place p = PLACES.get(place);
        // Block centre: p + 0.5 (for -480 that is -479.5, not the string "-480.5"). Spectators pass through blocks.
        mc.player.connection.sendCommand("execute in " + p.dimension() + " run tp @s " + (p.x() + 0.5) + " "
                + (p.dimension().equals("minecraft:overworld") ? 180 : 100) + " " + (p.z() + 0.5) + " 0 30");
        phaseStart = now;
        step = 2;
    }

    private void finish(Minecraft mc) {
        done = true;
        report.put("places", places);
        report.put("mixinAudit", MixinAudit.verify());
        report.put("config", ConfigProbe.report());
        report.put("failures", failures);
        report.put("ok", failures.isEmpty() && places.size() == PLACES.size());
        try {
            Meter.write(Path.of(mc.gameDirectory.getAbsolutePath(), "connect-" + id + ".json"), report);
        } catch (IOException e) {
            LogUtils.getLogger().error("VeloCore connect probe could not write its report", e);
        }
        if (mc.level != null) mc.level.disconnect();
        mc.disconnect();
        mc.setScreen(new TitleScreen());
        LogUtils.getLogger().info("VeloCore connect probe {} finished: ok={}", id, report.get("ok"));
        mc.stop();
    }
}
