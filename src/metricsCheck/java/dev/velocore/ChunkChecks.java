package dev.velocore;

import dev.velocore.chunk.ChunkPackScratch;
import dev.velocore.chunk.ClimateBounds;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Climate;

public final class ChunkChecks {
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private static void checkPackRemap() {
        var scratch = ChunkPackScratch.current();
        check(scratch.dataBuffer(4096).length == 4096, "block buffer size");
        check(scratch.dataBuffer(64).length == 64, "biome buffer size");
        check(scratch.dataBuffer(4096) == scratch.dataBuffer(4096), "reuses block buffer");
        check(scratch.dataBuffer(64) == scratch.dataBuffer(64), "reuses biome buffer");
        check(scratch.dataBuffer(128).length == 128, "custom size fallback");

        var rng = new Random(2101202604L);
        for (int paletteSize : new int[]{1, 2, 4, 16, 64, 256, 300}) {
            // Include intentional duplicate values in the simulated source palette to verify exact deduplication.
            String[] sourcePalette = new String[paletteSize];
            for (int i = 0; i < paletteSize; i++) {
                sourcePalette[i] = (i > 1 && i % 17 == 0) ? sourcePalette[i - 1] : ("state_" + i);
            }
            int[] vanilla = new int[4096];
            for (int k = 0; k < vanilla.length; k++) {
                vanilla[k] = rng.nextInt(paletteSize);
            }
            int[] fast = vanilla.clone();

            Map<String, Integer> vanillaMap = new HashMap<>();
            ChunkPackScratch.remapFallback(vanilla, oldId -> vanillaMap.computeIfAbsent(sourcePalette[oldId], k -> vanillaMap.size()));

            Map<String, Integer> fastMap = new HashMap<>();
            scratch.remapIndexed(fast, paletteSize, oldId -> fastMap.computeIfAbsent(sourcePalette[oldId], k -> fastMap.size()));

            check(Arrays.equals(vanilla, fast), "packed indices mismatch for paletteSize=" + paletteSize);
            check(vanillaMap.equals(fastMap), "packed palette order mismatch for paletteSize=" + paletteSize);
        }

        // Verify out-of-range id fallback does not throw or alias.
        int[] weird = new int[]{0, 5, -1, 2};
        scratch.remapIndexed(weird, 4, id -> id + 10);
        check(Arrays.equals(weird, new int[]{10, 15, 9, 12}), "out-of-range fallback");
    }

    private static long vanillaDistance(Climate.Parameter[] space, long[] values) {
        long sum = 0L;
        for (int j = 0; j < 7; j++) {
            sum += Mth.square(space[j].distance(values[j]));
        }
        return sum;
    }

    private static void checkClimateBounds() {
        check(ClimateBounds.flatten(null) == null, "null parameterSpace");
        check(ClimateBounds.flatten(new Climate.Parameter[6]) == null, "non-7D parameterSpace");

        var targetPoint = new Climate.TargetPoint(-12345L, 6789L, 0L, -1L, 20000L, -20000L);
        check(Arrays.equals(ClimateBounds.fillTarget(targetPoint),
                new long[]{-12345L, 6789L, 0L, -1L, 20000L, -20000L, 0L}), "fillTarget exact match");

        var rng = new Random(2101202604L);
        long[] edges = new long[]{-20000L, -10000L, -1L, 0L, 1L, 10000L, 20000L};
        for (int trial = 0; trial < 100_000; trial++) {
            var space = new Climate.Parameter[7];
            long[] values = new long[7];
            for (int d = 0; d < 7; d++) {
                long a = trial < 1000 ? edges[rng.nextInt(edges.length)] : rng.nextInt(40001) - 20000L;
                long b = trial < 1000 ? edges[rng.nextInt(edges.length)] : rng.nextInt(40001) - 20000L;
                space[d] = new Climate.Parameter(Math.min(a, b), Math.max(a, b));
                values[d] = trial < 1000 ? edges[rng.nextInt(edges.length)] : rng.nextInt(40001) - 20000L;
            }
            long[] flat = ClimateBounds.flatten(space);
            long expected = vanillaDistance(space, values);
            long actual = ClimateBounds.distance(flat, values);
            if (actual != expected) {
                throw new AssertionError("Climate distance mismatch: expected=" + expected + " actual=" + actual);
            }
        }
    }

    public static void main(String[] args) {
        checkPackRemap();
        checkClimateBounds();
        System.out.println("VeloCore chunk checks passed (pack remap + 100000 climate lookups)");
    }
}
