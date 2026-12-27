package dev.velocore.bench;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * Development source set only. A spectator flies along +x at a constant speed (-Dvelocore.fly=blocks per second) during
 * the measured window, so the integrated server generates (first visit) or loads (later visits) chunks in front of the
 * player. The movement is ordinary player movement: a velocity per client tick, sent to the server by the game.
 *
 * <p>FULL chunks are not reproducible in vanilla, so the check after the flight compares what is a pure function of the
 * seed: biomes and structure starts of the chunks along the path, and that every chunk is complete.
 */
final class Flight {
    static final double Y = 200;
    static final float YAW = -90, PITCH = 25;
    private static final int NEAR = 8;                          // chunks around the player that should be visible
    private static final int[] LINES = {-6, -3, 0, 3, 6};       // checked chunk rows beside the path

    private final double speed;
    private final boolean newLanes = Boolean.getBoolean("velocore.flyNewLanes");
    private final AtomicInteger generated = new AtomicInteger(), loaded = new AtomicInteger();
    /** Terrain sections drawn, once per client tick: frame rates are comparable only for the same amount of terrain. */
    private final List<Integer> sections = new ArrayList<>();
    private volatile boolean flying;
    private double lane, lastX;
    private int ticks, holeTicks, ticksWithGaps, worstPresent;
    private long presentSum, stopped;
    private Map<String, Object> result;

    Flight(double speed) {
        this.speed = speed;
    }

    /** The row of a visit: the same one (the second visit loads what the first one generated), or new terrain every time. */
    void visit(int visit) {
        lane = 8.5 + (newLanes ? (visit - 1) * 1024 : 0);
    }

    double lane() {
        return lane;
    }

    void begin(Minecraft mc) {
        ticks = holeTicks = ticksWithGaps = 0;
        presentSum = stopped = 0;
        worstPresent = Integer.MAX_VALUE;
        lastX = mc.player.getX();
        generated.set(0);
        loaded.set(0);
        sections.clear();
        flying = true;
    }

    void chunk(ChunkEvent.Load event) {
        if (!flying || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        (event.isNewChunk() ? generated : loaded).incrementAndGet();
    }

    void tick(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        if (!flying || mc.player == null || mc.level == null) return;
        mc.player.setDeltaMovement(speed / 20, 0, 0);
        int present = present(mc);
        sections.add(mc.levelRenderer.countRenderedSections());
        ticks++;
        presentSum += present;
        worstPresent = Math.min(worstPresent, present);
        if (present < area()) ticksWithGaps++;
        if (!mc.level.getChunkSource().hasChunk(mc.player.chunkPosition().x, mc.player.chunkPosition().z)) holeTicks++;
    }

    private static int area() {
        return (2 * NEAR + 1) * (2 * NEAR + 1);
    }

    private static int present(Minecraft mc) {
        var chunks = mc.level.getChunkSource();
        var at = mc.player.chunkPosition();
        int present = 0;
        for (int dz = -NEAR; dz <= NEAR; dz++) for (int dx = -NEAR; dx <= NEAR; dx++) if (chunks.hasChunk(at.x + dx, at.z + dz)) present++;
        return present;
    }

    boolean onCourse(Minecraft mc) {
        var p = mc.player;
        if (p == null || !p.isSpectator() || Math.abs(p.getY() - Y) > 0.001 || Math.abs(p.getZ() - lane) > 0.001 || p.getX() < lastX - 0.001) return false;
        lastX = p.getX();
        return true;
    }

    void end(Minecraft mc, long now) {
        flying = false;
        stopped = now;
        mc.player.setDeltaMovement(0, 0, 0);
        result = new LinkedHashMap<>();
        result.put("blocksPerSecond", speed);
        result.put("lane", lane);
        result.put("endX", mc.player.getX());
        result.put("ticks", ticks);
        result.put("chunksGenerated", generated.get());
        result.put("chunksLoaded", loaded.get());
        result.put("nearChunks", area());
        result.put("nearPresentMean", ticks == 0 ? null : (double) presentSum / ticks);
        result.put("nearPresentMin", ticks == 0 ? null : worstPresent);
        result.put("ticksWithNearGaps", ticksWithGaps);
        result.put("ticksOverMissingChunk", holeTicks);
        result.put("sectionsMean", sections.stream().mapToInt(Integer::intValue).average().orElse(0));
        result.put("sectionsPerTick", List.copyOf(sections));
    }

    /** Waits until all near chunks have arrived. A chunk that never arrives fails the run. */
    boolean settled(Minecraft mc, long now) {
        if (present(mc) < area()) {
            if (now - stopped > 60_000_000_000L) throw new IllegalStateException("Only " + present(mc) + " of " + area() + " near chunks arrived after the flight");
            return false;
        }
        result.put("catchUpMs", (now - stopped) / 1e6);
        return true;
    }

    Map<String, Object> result() {
        return result;
    }

    /** On the server thread, after the measured window. */
    void check(ServerLevel level) {
        int z0 = (int) Math.floor(lane) >> 4, last = (int) Math.floor((double) result.get("endX")) >> 4;
        var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        List<Map<String, Object>> path = new ArrayList<>();
        int incomplete = 0;
        for (int x = 0; x <= last; x++) {
            for (int line : LINES) {
                ChunkAccess chunk = level.getChunk(x, z0 + line, ChunkStatus.FULL, true);
                if (chunk == null || chunk.getPersistedStatus() != ChunkStatus.FULL) {
                    incomplete++;
                    continue;
                }
                var parts = ChunkProbe.partDigests(chunk);
                var row = new LinkedHashMap<String, Object>();
                row.put("x", x);
                row.put("z", z0 + line);
                row.put("biomes", parts.get("biomes"));
                row.put("blocks", parts.get("blocks"));
                var starts = new TreeMap<String, String>();
                chunk.getAllStarts().forEach((structure, start) -> {
                    if (start.isValid()) starts.put(String.valueOf(registry.getKey(structure)), start.getPieces().size() + " " + start.getBoundingBox());
                });
                row.put("structures", starts.toString());
                path.add(row);
            }
        }
        result.put("pathChunks", path.size());
        result.put("pathIncomplete", incomplete);
        result.put("pathStructures", path.stream().filter(row -> !row.get("structures").equals("{}")).count());
        result.put("pathBiomesDigest", digest(path, "biomes"));
        result.put("pathStructuresDigest", digest(path, "structures"));
        result.put("path", path);
        if (incomplete != 0) throw new IllegalStateException(incomplete + " chunks along the path are not complete");
    }

    private static String digest(List<Map<String, Object>> path, String key) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            for (var row : path) md.update((row.get("x") + "," + row.get("z") + "=" + row.get(key) + "\n").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest(), 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
