package dev.velocore.bench;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.JigsawBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;

/** Compares the world generation modules with the vanilla algorithms on random input, edge cases and several threads. */
final class GenProbes {
    private GenProbes() {}

    static Map<String, Object> run(List<ChunkAccess> chunks) {
        var result = new LinkedHashMap<String, Object>();
        result.put("beardifier", beardifier());
        result.put("joints", joints());
        result.put("blockCounts", blockCounts(chunks));
        result.put("noiseSums", noiseSums());
        result.put("nestedSums", nestedSums());
        long mismatches = 0;
        for (Object part : result.values()) mismatches += ((Number) ((Map<?, ?>) part).get("mismatches")).longValue();
        result.put("mismatches", mismatches);
        return result;
    }

    private static Map<String, Object> beardifier() {
        var random = new Random(12);
        long points = 0, mismatches = 0, nonZero = 0, nonZeroAtReach = 0, noStructures = 0;
        for (int round = 0; round < 600; round++) {
            var pieces = new ObjectArrayList<Beardifier.Rigid>();
            var junctions = new ObjectArrayList<JigsawJunction>();
            int minX = random.nextInt(-400, 400), minY = random.nextInt(-60, 200), minZ = random.nextInt(-400, 400);
            for (int i = random.nextInt(5); i > 0; i--) {
                int x = minX + random.nextInt(24), y = minY + random.nextInt(24), z = minZ + random.nextInt(24);
                var box = new BoundingBox(x, y, z, x + random.nextInt(16), y + random.nextInt(12), z + random.nextInt(16));
                TerrainAdjustment[] kinds = TerrainAdjustment.values();
                pieces.add(new Beardifier.Rigid(box, kinds[random.nextInt(kinds.length)], random.nextInt(-14, 15)));
            }
            for (int i = random.nextInt(4); i > 0; i--) {
                junctions.add(new JigsawJunction(minX + random.nextInt(24), minY + random.nextInt(24), minZ + random.nextInt(24), 0,
                        StructureTemplatePool.Projection.RIGID));
            }
            if (pieces.isEmpty() && junctions.isEmpty()) noStructures++;
            var optimized = new Beardifier(pieces.iterator(), junctions.iterator());
            var vanilla = new VanillaBeardifier(pieces.iterator(), junctions.iterator());
            for (int i = 0; i < 4000; i++) {
                int x = minX + random.nextInt(-16, 56), y = minY + random.nextInt(-30, 66), z = minZ + random.nextInt(-16, 56);
                var at = new DensityFunction.SinglePointContext(x, y, z);
                double expected = vanilla.compute(at);
                points++;
                if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(optimized.compute(at))) mismatches++;
                if (expected != 0.0) {
                    nonZero++;
                    // Shows that the skipped region begins right behind the last block with an effect.
                    if (pieces.stream().allMatch(p -> p.box().inflatedBy(10).isInside(x, y, z) == false) && junctions.isEmpty()) nonZeroAtReach++;
                }
            }
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("points", points);
        row.put("nonZero", nonZero);
        row.put("nonZeroBeyond10Blocks", nonZeroAtReach);
        row.put("withoutStructures", noStructures);
        row.put("mismatches", mismatches);
        return row;
    }

    private static Map<String, Object> joints() {
        long mismatches = 0, checked = 0;
        String[] names = {"rollable", "aligned", "", "ROLLABLE", "Aligned", "rollable ", "minecraft:aligned", null};
        for (String name : names) {
            Optional<JigsawBlockEntity.JointType> expected = java.util.Arrays.stream(JigsawBlockEntity.JointType.values())
                    .filter(type -> type.getSerializedName().equals(name)).findFirst();
            checked++;
            if (!expected.equals(JigsawBlockEntity.JointType.byName(name))) mismatches++;
        }
        return new LinkedHashMap<>(Map.of("names", checked, "mismatches", mismatches));
    }

    private static Map<String, Object> blockCounts(List<ChunkAccess> chunks) {
        long mismatches = 0, sections = 0, largest = 0, blind = 0;
        var containers = new ArrayList<PalettedContainer<BlockState>>();
        for (ChunkAccess chunk : chunks) for (LevelChunkSection section : chunk.getSections()) containers.add(section.getStates());
        long generated = containers.size();
        var random = new Random(5);
        for (int distinct : new int[] {1, 2, 3, 5, 16, 17, 32, 33, 128, 200, 256, 257, 400, 512, 513, 1500}) {
            for (int fill : new int[] {1, 300, 4096}) {
                var container = new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),
                        PalettedContainer.Strategy.SECTION_STATES);
                for (int i = 0; i < fill; i++) {
                    int at = fill == 4096 ? i : random.nextInt(4096);
                    container.set(at & 15, at >> 8, at >> 4 & 15, Block.BLOCK_STATE_REGISTRY.byId(random.nextInt(distinct)));
                }
                containers.add(container);
            }
        }
        for (PalettedContainer<BlockState> container : containers) {
            // Block states compare by identity; an IdentityHashMap would also compare the counts by identity.
            var expected = new HashMap<BlockState, Integer>();
            for (int i = 0; i < 4096; i++) expected.merge(container.get(i & 15, i >> 8, i >> 4 & 15), 1, Integer::sum);
            var actual = new HashMap<BlockState, Integer>();
            container.count((state, count) -> actual.merge(state, count, Integer::sum));
            sections++;
            largest = Math.max(largest, expected.size());
            if (!expected.equals(actual)) mismatches++;
            // Sensitivity control: one block moved between two counts must be noticed.
            actual.merge(expected.keySet().iterator().next(), 1, Integer::sum);
            if (expected.equals(actual)) blind++;
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("sections", sections);
        row.put("generatedSections", generated);
        row.put("largestPalette", largest);
        row.put("missedByControl", blind);
        row.put("mismatches", mismatches);
        return row;
    }

    /** A function that fails for one block, to prove that an exception leaves the shared arrays usable. */
    private record Failing(int y) implements DensityFunction.SimpleFunction {
        @Override public double compute(FunctionContext context) {
            if (context.blockY() == this.y) throw new IllegalStateException("probe");
            return context.blockY() * 0.25;
        }
        @Override public double minValue() { return -1e9; }
        @Override public double maxValue() { return 1e9; }
        @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }

    private record Column(int x, int z) implements DensityFunction.ContextProvider {
        @Override public DensityFunction.FunctionContext forIndex(int index) {
            return new DensityFunction.SinglePointContext(this.x + index % 7, index - 64, this.z - index);
        }
        @Override public void fillAllDirectly(double[] values, DensityFunction function) {
            for (int i = 0; i < values.length; i++) values[i] = function.compute(this.forIndex(i));
        }
    }

    /** What a function of another mod may do: fill an array of its own, larger or smaller, through a sum inside a sum. */
    private record OwnArray(DensityFunction inner, int length) implements DensityFunction.SimpleFunction {
        @Override public double compute(FunctionContext context) { return this.inner.compute(context); }
        @Override public void fillArray(double[] values, DensityFunction.ContextProvider provider) {
            var own = new double[this.length];
            this.inner.fillArray(own, provider);
            for (int i = 0; i < values.length; i++) values[i] = i < own.length ? own[i] : this.compute(provider.forIndex(i));
        }
        @Override public double minValue() { return -1e9; }
        @Override public double maxValue() { return 1e9; }
        @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }

    /**
     * Regression probe, 0.3.0-beta: a sum over more than 4096 points at the first level behind the table of noiseBuffers,
     * with a smaller sum inside it, threw an exception. Every level is tried on a new thread (a table never shrinks).
     */
    private static Map<String, Object> nestedSums() {
        DensityFunction a = DensityFunctions.yClampedGradient(-64, 320, 1.5, -1.5);
        DensityFunction b = new Failing(Integer.MIN_VALUE);
        var mismatches = new AtomicLong();
        var values = new AtomicLong();
        var firstError = new java.util.concurrent.atomic.AtomicReference<String>();
        for (int level = 0; level <= 20; level++) {
            for (int large = 1; large <= 3; large++) {
                DensityFunction sum = new OwnArray(DensityFunctions.add(a, b), 49);
                for (int i = 0; i < large; i++) sum = new OwnArray(DensityFunctions.add(b, sum), 5000 + i);
                for (int i = 0; i < level; i++) sum = DensityFunctions.add(i % 2 == 0 ? a : b, sum);
                DensityFunction nested = sum;
                String where = "level " + level + ", large " + large;
                CompletableFuture.runAsync(() -> {
                    for (int round = 0; round < 2; round++) {
                        var column = new Column(round, 7);
                        var filled = new double[128];
                        nested.fillArray(filled, column);
                        for (int i = 0; i < filled.length; i++) {
                            if (Double.doubleToRawLongBits(filled[i]) != Double.doubleToRawLongBits(nested.compute(column.forIndex(i)))) mismatches.incrementAndGet();
                        }
                        values.addAndGet(filled.length);
                    }
                }, task -> Thread.ofPlatform().name("velocore-probe-nested").start(task)).exceptionally(ex -> {
                    mismatches.incrementAndGet();
                    firstError.compareAndSet(null, where + ": " + ex.getCause());
                    return null;
                }).join();
            }
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("values", values.get());
        row.put("firstError", firstError.get());
        row.put("mismatches", mismatches.get());
        return row;
    }

    /** Sums inside sums, of two lengths, on eight threads that share the functions. */
    private static Map<String, Object> noiseSums() {
        DensityFunction a = DensityFunctions.yClampedGradient(-64, 320, 1.5, -1.5);
        DensityFunction b = new Failing(Integer.MIN_VALUE);
        DensityFunction c = DensityFunctions.yClampedGradient(0, 128, -0.75, 0.3);
        DensityFunction sum = DensityFunctions.add(DensityFunctions.add(b, DensityFunctions.add(a, b)),
                DensityFunctions.add(DensityFunctions.mul(b, c), DensityFunctions.add(DensityFunctions.max(b, c), a)));
        DensityFunction failing = DensityFunctions.add(b, DensityFunctions.add(a, new Failing(-60)));
        var mismatches = new AtomicLong();
        var values = new AtomicLong();
        var failures = new AtomicLong();
        var tasks = new ArrayList<CompletableFuture<Void>>();
        for (int t = 0; t < 8; t++) {
            int thread = t;
            tasks.add(CompletableFuture.runAsync(() -> {
                for (int round = 0; round < 4000; round++) {
                    int length = round % 3 == 0 ? 49 : round % 97 == 0 ? 5000 : 128;
                    var column = new Column(thread * 1000 + round, round);
                    var filled = new double[length];
                    sum.fillArray(filled, column);
                    for (int i = 0; i < length; i++) {
                        if (Double.doubleToRawLongBits(filled[i]) != Double.doubleToRawLongBits(sum.compute(column.forIndex(i)))) mismatches.incrementAndGet();
                    }
                    values.addAndGet(length);
                    if (round % 50 == 0) {
                        try {
                            failing.fillArray(new double[length], column);
                        } catch (IllegalStateException expected) {
                            failures.incrementAndGet();
                        }
                    }
                }
            }, task -> Thread.ofPlatform().name("velocore-probe-" + thread).start(task)));
        }
        CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).join();
        var row = new LinkedHashMap<String, Object>();
        row.put("values", values.get());
        row.put("survivedExceptions", failures.get());
        row.put("mismatches", mismatches.get());
        return row;
    }
}