package dev.velocore.bench;

import com.mojang.logging.LogUtils;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import dev.velocore.MemoryProbe;
import dev.velocore.Meter;
import dev.velocore.MixinAudit;
import dev.velocore.VeloCore;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Development benchmark only (excluded from JAR). World generation throughput on a dedicated server with a normal world.
 *
 * <p>Every square of chunks runs through SURFACE (biomes, noise, aquifers, ore veins, surface rules) and then FULL
 * (carvers, features, light), each phase timed on its own while the server thread only waits and serves chunk tasks, as
 * vanilla does. All chunks of a phase are requested at once, so the generation workers run in parallel. After SURFACE,
 * which is a pure function of the seed, every chunk is hashed: two configurations must give the same digests. Some
 * squares are unloaded and loaded again from disk. The first squares of the overworld only warm up the JVM.
 */
@Mod(value = VeloCore.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class GenBenchmark {
    private static final int WARMUP = 2;
    private static final int RELOADS = Integer.getInteger("velocore.genReloads", 3);
    private record Square(ResourceKey<Level> dimension, int x, int z, boolean measured, boolean reload) {}
    private record Usage(long wallNs, long processCpuNs, long allocated, long workerAllocated, long workerCpuNs, long gcCount, long gcMs) {}

    private final String id = System.getProperty("velocore.genBench");
    private final int size = Integer.getInteger("velocore.genSize", 20);
    private final ThreadMXBean threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private final OperatingSystemMXBean os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
    private final MemoryProbe memory = new MemoryProbe();
    private final List<Square> squares = new ArrayList<>();
    private final List<Map<String, Object>> phases = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private int index = -1;
    private long idleSince;
    private int waited;
    private int reloads;
    private List<String> saved = List.of();
    private List<WeakReference<ChunkAccess>> previous = List.of();
    private final Map<ResourceKey<Level>, Integer> resting = new java.util.HashMap<>();
    private int lastLoaded;
    private int steady;
    private boolean finished;
    private long started;

    public GenBenchmark() {
        if (id == null) return;
        NeoForge.EVENT_BUS.addListener(this::onStarted);
        NeoForge.EVENT_BUS.addListener(this::afterTick);
    }

    private void onStarted(ServerStartedEvent event) {
        Path dir = Path.of("").toAbsolutePath();
        if (!dir.getFileName().toString().equals("gen-bench-" + id) || Files.exists(dir.resolve("gen.json"))) {
            throw new IllegalStateException("Refusing an unexpected or used profile " + dir);
        }
        // Far apart, so no square reuses proto chunks of another one. Overworld squares cross different climates.
        int[][] overworld = {{-300, -300}, {-300, 300}, {0, 400}, {400, 0}, {400, 400}, {-700, 0}, {0, -700}, {800, -500}};
        int only = Integer.getInteger("velocore.genSquares", overworld.length);
        int count = Math.min(only, overworld.length);
        for (int i = 0; i < count; i++) {
            squares.add(new Square(Level.OVERWORLD, overworld[i][0], overworld[i][1], i >= WARMUP, RELOADS > 0 && i >= count - 3));
        }
        if (Boolean.parseBoolean(System.getProperty("velocore.genDimensions", "true"))) {
            squares.add(new Square(Level.NETHER, 100, 100, false, false));
            squares.add(new Square(Level.END, 100, 100, false, false));
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            resting.put(level.dimension(), level.getChunkSource().getLoadedChunksCount());
        }
        started = System.nanoTime();
        report.put("id", id);
        report.put("size", size);
        report.put("seed", event.getServer().overworld().getSeed());
        report.put("cpus", Runtime.getRuntime().availableProcessors());
        report.put("maxHeapMiB", Runtime.getRuntime().maxMemory() >> 20);
        LogUtils.getLogger().info("VeloCore generation benchmark '{}': {} squares of {}x{} chunks", id, squares.size(), size, size);
    }

    private void afterTick(ServerTickEvent.Post event) {
        if (finished || started == 0) return;
        MinecraftServer server = event.getServer();
        try {
            advance(server);
        } catch (RuntimeException | IOException ex) {
            finished = true;
            LogUtils.getLogger().error("VeloCore generation benchmark failed", ex);
            server.halt(false);
        }
    }

    private void advance(MinecraftServer server) throws IOException {
        if (index >= 0) {
            // Between phases: chunks lose their tickets, are saved and unloaded, and the I/O workers finish.
            ServerLevel level = server.getLevel(squares.get(index).dimension());
            int loaded = level.getChunkSource().getLoadedChunksCount();
            // Mods may load the surroundings of the spawn point after the resting count was taken (C2ME: 49 chunks): a small
            // count that stays the same for 200 ticks is also at rest. The revived count of each row checks the result.
            steady = loaded == lastLoaded ? steady + 1 : 0;
            lastLoaded = loaded;
            boolean unloaded = loaded <= resting.get(squares.get(index).dimension()) || loaded < 100 && steady >= 200;
            if (++waited > 2400) throw new IllegalStateException("Chunks were not unloaded: " + loaded);
            // Real time, not ticks: after a long phase the server runs missed ticks at once, and an unloading chunk that is
            // still being saved would be revived instead of loaded.
            if (!unloaded) idleSince = System.nanoTime();
            if (!unloaded || System.nanoTime() - idleSince < (squares.get(index).reload() ? 2_500_000_000L : 500_000_000L)) return;
        }
        idleSince = System.nanoTime();
        waited = 0;
        if (index >= 0 && squares.get(index).reload() && reloads < RELOADS) {
            reloads++;
            List<ChunkAccess> chunks = measure(server, squares.get(index), "load", ChunkStatus.FULL);
            int revived = 0;
            for (int i = 0; i < chunks.size(); i++) if (previous.get(i).refersTo(chunks.get(i) instanceof ImposterProtoChunk imposter ? imposter.getWrapped() : chunks.get(i))) revived++;
            phases.getLast().put("revived", revived);
            phases.getLast().put("measured", reloads > 1);
            previous = references(chunks);
            List<String> loaded = digests(chunks);
            int equal = 0;
            for (int i = 0; i < loaded.size(); i++) if (loaded.get(i).equals(saved.get(i))) equal++;
            phases.getLast().put("equalToSaved", equal);
            return;
        }
        reloads = 0;
        if (++index >= squares.size()) {
            finish(server);
            return;
        }
        Square square = squares.get(index);
        List<ChunkAccess> surface = measure(server, square, "surface", ChunkStatus.SURFACE);
        phases.getLast().put("chunkDigests", digests(surface));
        structures(server.getLevel(square.dimension()), surface);
        if (index == 0 && Boolean.getBoolean("velocore.genProbes")) report.put("probes", GenProbes.run(surface));
        List<ChunkAccess> full = measure(server, square, "full", ChunkStatus.FULL);
        saved = square.reload() ? digests(full) : List.of();
        previous = square.reload() ? references(full) : List.of();
    }

    private static List<WeakReference<ChunkAccess>> references(List<ChunkAccess> chunks) {
        return chunks.stream().map(chunk -> new WeakReference<ChunkAccess>(chunk instanceof ImposterProtoChunk imposter ? imposter.getWrapped() : chunk)).toList();
    }

    private List<ChunkAccess> measure(MinecraftServer server, Square square, String phase, ChunkStatus status) {
        var cache = server.getLevel(square.dimension()).getChunkSource();
        var futures = new ArrayList<CompletableFuture<ChunkResult<ChunkAccess>>>(size * size);
        Usage before = usage();
        // From another thread the request only queues a chunk task; on the server thread it would wait chunk by chunk.
        CompletableFuture<?> all = CompletableFuture.supplyAsync(() -> {
            for (int dz = 0; dz < size; dz++) {
                for (int dx = 0; dx < size; dx++) futures.add(cache.getChunkFuture(square.x() + dx, square.z() + dz, status, true));
            }
            return null;
        }, task -> Thread.ofPlatform().name("velocore-bench-request").start(task))
                .thenCompose(ignored -> CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)));
        while (!all.isDone()) {
            if (!cache.pollTask()) java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
        }
        Usage after = usage();
        all.join();
        var chunks = new ArrayList<ChunkAccess>(futures.size());
        for (var future : futures) chunks.add(future.join().orElseThrow(() -> new IllegalStateException("Chunk missing in " + phase)));
        var row = new LinkedHashMap<String, Object>();
        row.put("phase", phase);
        row.put("dimension", square.dimension().location().getPath());
        row.put("x", square.x());
        row.put("z", square.z());
        row.put("measured", square.measured());
        row.put("chunks", chunks.size());
        row.put("wallMs", (after.wallNs - before.wallNs) / 1e6);
        row.put("processCpuMs", (after.processCpuNs - before.processCpuNs) / 1e6);
        row.put("workerCpuMs", (after.workerCpuNs - before.workerCpuNs) / 1e6);
        row.put("allocatedBytes", after.allocated - before.allocated);
        row.put("workerAllocatedBytes", after.workerAllocated - before.workerAllocated);
        row.put("gcCount", after.gcCount - before.gcCount);
        row.put("gcMs", after.gcMs - before.gcMs);
        row.put("startEpochMs", System.currentTimeMillis() - (after.wallNs - before.wallNs) / 1_000_000);
        row.put("endEpochMs", System.currentTimeMillis());
        phases.add(row);
        LogUtils.getLogger().info("VeloCore generation benchmark: {} {} {},{} {} ms", phase, square.dimension().location(), square.x(), square.z(),
                Math.round((after.wallNs - before.wallNs) / 1e6));
        return chunks;
    }

    private Usage usage() {
        long allocated = 0;
        long cpu = 0;
        long[] ids = threads.getAllThreadIds();
        ThreadInfo[] infos = threads.getThreadInfo(ids);
        long[] bytes = threads.getThreadAllocatedBytes(ids);
        long[] times = threads.getThreadCpuTime(ids);
        for (int i = 0; i < ids.length; i++) {
            if (infos[i] == null || !infos[i].getThreadName().startsWith("Worker-Main")) continue;
            allocated += Math.max(0, bytes[i]);
            cpu += Math.max(0, times[i]);
        }
        MemoryProbe.Gc gc = memory.gc();
        return new Usage(System.nanoTime(), os.getProcessCpuTime(), threads.getTotalThreadAllocatedBytes(), allocated, cpu, gc.collections(), gc.collectionMs());
    }

    /** One short SHA-256 per chunk: all block states, biomes and world-generation heightmaps. */
    private static List<String> digests(List<ChunkAccess> chunks) {
        return chunks.parallelStream().map(chunk -> {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                var ids = new IdentityHashMap<BlockState, Integer>();
                byte[] buffer = new byte[4096 * 4];
                for (LevelChunkSection section : chunk.getSections()) {
                    int n = 0;
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                int id = ids.computeIfAbsent(section.getBlockState(x, y, z), Block::getId);
                                buffer[n++] = (byte) (id >> 24);
                                buffer[n++] = (byte) (id >> 16);
                                buffer[n++] = (byte) (id >> 8);
                                buffer[n++] = (byte) id;
                            }
                        }
                    }
                    md.update(buffer);
                    for (int i = 0; i < 64; i++) {
                        Holder<Biome> biome = section.getNoiseBiome(i & 3, i >> 4, i >> 2 & 3);
                        md.update(biome.unwrapKey().orElseThrow().location().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        md.update((byte) 0);
                    }
                }
                for (Heightmap.Types type : Heightmap.Types.values()) {
                    if (!chunk.hasPrimedHeightmap(type)) continue;
                    md.update((byte) type.ordinal());
                    var longs = java.nio.ByteBuffer.allocate(8 * 64);
                    for (long word : chunk.getOrCreateHeightmapUnprimed(type).getRawData()) longs.putLong(word);
                    md.update(longs.array(), 0, longs.position());
                }
                return HexFormat.of().formatHex(md.digest(), 0, 8);
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }).toList();
    }

    /** Assembled structures (villages, trial chambers, mineshafts...) are also a pure function of the seed. */
    private void structures(ServerLevel level, List<ChunkAccess> chunks) {
        var registry = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
        int starts = 0;
        int pieces = 0;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (ChunkAccess chunk : chunks) {
                var sorted = new java.util.TreeMap<String, net.minecraft.world.level.levelgen.structure.StructureStart>();
                chunk.getAllStarts().forEach((structure, start) -> sorted.put(String.valueOf(registry.getKey(structure)), start));
                for (var entry : sorted.entrySet()) {
                    if (!entry.getValue().isValid()) continue;
                    starts++;
                    md.update((chunk.getPos() + entry.getKey()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    for (var piece : entry.getValue().getPieces()) {
                        pieces++;
                        String text = piece.getClass().getName() + piece.getBoundingBox() + piece.getRotation() + piece.getMirror();
                        if (piece instanceof net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece pool) {
                            // Some elements print object identities, which differ between runs.
                            String element = pool.getElement().toString();
                            text += (element.indexOf('@') < 0 ? element : pool.getElement().getClass().getName()) + pool.getPosition() + pool.getGroundLevelDelta();
                        }
                        md.update(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }
            phases.getLast().put("structureStarts", starts);
            phases.getLast().put("structurePieces", pieces);
            phases.getLast().put("structureDigest", HexFormat.of().formatHex(md.digest(), 0, 8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void finish(MinecraftServer server) throws IOException {
        finished = true;
        report.put("totalMs", (System.nanoTime() - started) / 1e6);
        report.put("phases", phases);
        report.put("mixinAudit", MixinAudit.verify());
        report.put("config", ConfigProbe.report());
        Meter.write(Path.of("").toAbsolutePath().resolve("gen.json"), report);
        LogUtils.getLogger().info("VeloCore generation benchmark '{}' exported", id);
        server.halt(false);
    }
}
