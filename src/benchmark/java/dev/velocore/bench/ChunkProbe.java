package dev.velocore.bench;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** Runs only on the integrated server, outside the FPS/TPS window. */
final class ChunkProbe {
    record Request(int x, int z, Boolean generated, Long elapsedNs, String digest) {}
    /** Digest of a chunk generated only up to SURFACE: noise, aquifers, biomes, surface rules; no features. */
    /**
     * statusBefore/status are read before and after hashing. stable is true only if both are equal and the digest computed
     * again after the part digests equals the first one: another mod (C2ME) may generate the same proto chunk further
     * (carvers) on a worker thread while it is hashed, and the status changes only after that step.
     */
    record Surface(int x, int z, String statusBefore, String status, boolean stable, String digest, java.util.Map<String, String> parts) {}

    private volatile List<Surface> surface = List.of();

    List<Surface> surface() {
        return surface;
    }

    private ServerLevel level;
    private ChunkPos target;
    private Boolean generated;

    void loaded(ChunkEvent.Load event) {
        // The event fires before FULL promotion. Never request another chunk from here.
        if (target != null && event.getLevel() == level && target.equals(event.getChunk().getPos())) {
            generated = event.isNewChunk();
        }
    }

    List<Request> run(ServerLevel world) {
        var results = new ArrayList<Request>();
        var cache = world.getChunkSource();
        level = world;
        try {
            for (int i = 0; i < 8; i++) {
                int x = 300 + i * 24;
                int z = 300;
                if (cache.getChunkNow(x, z) != null) {
                    results.add(new Request(x, z, null, null, null));
                    continue;
                }
                target = new ChunkPos(x, z);
                generated = null;
                long begin = System.nanoTime();
                var chunk = cache.getChunk(x, z, ChunkStatus.FULL, true);
                long elapsed = System.nanoTime() - begin;
                target = null;
                boolean valid = generated != null && chunk != null;
                // Compute deterministic content digest strictly after timing ends.
                String digest = valid ? digestChunk(chunk) : null;
                results.add(new Request(x, z, generated, valid ? elapsed : null, digest));
            }
            // FULL chunks can differ between vanilla runs (features of neighbours are decorated in scheduling
            // order); SURFACE chunks are a deterministic function of seed and worldgen code, so ON/OFF must match.
            var surfaces = new ArrayList<Surface>();
            for (int i = 0; i < 8; i++) {
                int x = -400 - i * 24;
                int z = -400;
                ChunkAccess chunk = cache.getChunk(x, z, ChunkStatus.SURFACE, true);
                String before = chunk == null ? null : chunk.getPersistedStatus().getName();
                String digest = chunk == null ? null : digestChunk(chunk);
                var parts = chunk == null ? null : partDigests(chunk);
                String again = chunk == null ? null : digestChunk(chunk);
                String after = chunk == null ? null : chunk.getPersistedStatus().getName();
                boolean stable = chunk != null && before.equals(after) && digest.equals(again);
                surfaces.add(new Surface(x, z, before, after, stable, digest, parts));
            }
            surface = List.copyOf(surfaces);
        } finally {
            target = null;
            level = null;
        }
        return results;
    }

    /**
     * The same content in separate digests (blocks, biomes, each persisted heightmap, plus the set of heightmaps), so a
     * difference after saving and loading can be attributed to one part.
     */
    private static java.util.Map<String, String> partDigests(ChunkAccess chunk) {
        try {
            var parts = new java.util.LinkedHashMap<String, String>();
            MessageDigest blocks = MessageDigest.getInstance("SHA-256");
            MessageDigest biomes = MessageDigest.getInstance("SHA-256");
            ByteBuffer intBuf = ByteBuffer.allocate(4);
            for (LevelChunkSection section : chunk.getSections()) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            intBuf.clear();
                            intBuf.putInt(Block.getId(section.getBlockState(x, y, z)));
                            blocks.update(intBuf.array());
                        }
                    }
                }
                for (int qy = 0; qy < 4; qy++) {
                    for (int qz = 0; qz < 4; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            biomes.update(section.getNoiseBiome(qx, qy, qz).unwrapKey().map(k -> k.location().toString()).orElse("?")
                                    .getBytes(StandardCharsets.UTF_8));
                            biomes.update((byte) 0);
                        }
                    }
                }
            }
            parts.put("blocks", HexFormat.of().formatHex(blocks.digest()).substring(0, 16));
            parts.put("biomes", HexFormat.of().formatHex(biomes.digest()).substring(0, 16));
            var present = new ArrayList<String>();
            for (Heightmap.Types type : Heightmap.Types.values()) {
                if (!chunk.hasPrimedHeightmap(type)) continue;
                present.add(type.getSerializationKey());
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                ByteBuffer longBuf = ByteBuffer.allocate(8);
                for (long word : chunk.getOrCreateHeightmapUnprimed(type).getRawData()) {
                    longBuf.clear();
                    longBuf.putLong(word);
                    md.update(longBuf.array());
                }
                parts.put("heightmap." + type.getSerializationKey(), HexFormat.of().formatHex(md.digest()).substring(0, 16));
            }
            parts.put("primedHeightmaps", String.join(",", present));
            return parts;
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Deterministic SHA-256 over all block states, biome keys, and persisted heightmaps of a chunk. */
    private static String digestChunk(ChunkAccess chunk) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            ByteBuffer intBuf = ByteBuffer.allocate(4);
            ByteBuffer longBuf = ByteBuffer.allocate(8);
            for (LevelChunkSection section : chunk.getSections()) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            intBuf.clear();
                            intBuf.putInt(Block.getId(section.getBlockState(x, y, z)));
                            md.update(intBuf.array());
                        }
                    }
                }
                for (int qy = 0; qy < 4; qy++) {
                    for (int qz = 0; qz < 4; qz++) {
                        for (int qx = 0; qx < 4; qx++) {
                            String key = section.getNoiseBiome(qx, qy, qz)
                                    .unwrapKey().map(k -> k.location().toString()).orElse("?");
                            md.update(key.getBytes(StandardCharsets.UTF_8));
                            md.update((byte) 0);
                        }
                    }
                }
            }
            for (Heightmap.Types type : Heightmap.Types.values()) {
                if (!type.keepAfterWorldgen() || !chunk.hasPrimedHeightmap(type)) continue;
                md.update(type.getSerializationKey().getBytes(StandardCharsets.UTF_8));
                for (long word : chunk.getOrCreateHeightmapUnprimed(type).getRawData()) {
                    longBuf.clear();
                    longBuf.putLong(word);
                    md.update(longBuf.array());
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
