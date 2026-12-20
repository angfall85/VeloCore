package dev.velocore;

import dev.velocore.client.BiomeBlendSampler;
import dev.velocore.client.RenderSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.util.CubicSampler;
import net.minecraft.util.random.WeightedEntry;
import net.minecraft.util.random.WeightedRandom;
import net.minecraft.world.phys.Vec3;

/** Stage 6: proves the rendering helpers reproduce vanilla results bit for bit. Runs without a game instance. */
public final class RenderChecks {
    public static void main(String[] args) {
        var rng = new Random(2101202606L);
        checkBlend(rng);
        checkVariants(rng);
        for (int i = 0; i < RenderSupport.SAMPLER_NAMES.length; i++) {
            if (!RenderSupport.SAMPLER_NAMES[i].equals("Sampler" + i)) throw new AssertionError("Sampler name " + i);
        }
        if (RenderSupport.SAMPLER_NAMES.length != 12) throw new AssertionError("Sampler count");
        System.out.println("VeloCore render checks passed (sky/fog blend bit-exact, variant selection, sampler names)");
    }

    private static void same(Vec3 expected, Vec3 actual, String what) {
        if (Double.doubleToRawLongBits(expected.x) != Double.doubleToRawLongBits(actual.x)
                || Double.doubleToRawLongBits(expected.y) != Double.doubleToRawLongBits(actual.y)
                || Double.doubleToRawLongBits(expected.z) != Double.doubleToRawLongBits(actual.z)) {
            throw new AssertionError(what + ": expected " + expected + " but got " + actual);
        }
    }

    private static void checkBlend(Random rng) {
        int cases = 0;
        for (int biomeCount : new int[]{1, 2, 3, 7, 40}) {           // 40 > memo size exercises the fallback path
            Object[] biomes = new Object[biomeCount];
            Vec3[] colors = new Vec3[biomeCount];
            for (int b = 0; b < biomeCount; b++) {
                biomes[b] = new Object();
                int rgb = rng.nextInt(0x1000000);
                double brightness = rng.nextDouble();
                // shaped like the vanilla fog fetcher: fromRGB24 then a brightness-dependent multiply
                colors[b] = Vec3.fromRGB24(rgb).multiply(brightness * 0.94 + 0.06, brightness * 0.94 + 0.06, brightness * 0.91 + 0.09);
            }
            int cell = 1 + rng.nextInt(4);
            BiomeBlendSampler.QuartKey keys = (x, y, z) -> biomes[Math.floorMod(Math.floorDiv(x, cell) * 31 + Math.floorDiv(y, cell) * 17 + Math.floorDiv(z, cell), biomeCount)];
            CubicSampler.Vec3Fetcher fetcher = (x, y, z) -> {
                Object key = keys.key(x, y, z);
                for (int b = 0; b < biomeCount; b++) if (biomes[b] == key) return colors[b];
                throw new AssertionError("unknown key");
            };
            // fresh objects per call, like the vanilla lambdas (identity of values must not matter)
            CubicSampler.Vec3Fetcher fresh = (x, y, z) -> { Vec3 v = fetcher.fetch(x, y, z); return new Vec3(v.x, v.y, v.z); };
            for (int i = 0; i < 4000; i++) {
                double span = i % 4 == 0 ? 30_000_000.0 / 4 : 2048;
                Vec3 pos = new Vec3((rng.nextDouble() * 2 - 1) * span, rng.nextDouble() * 200 - 20, (rng.nextDouble() * 2 - 1) * span);
                if (i % 50 == 0) pos = new Vec3(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z)); // integer corners
                same(CubicSampler.gaussianSampleVec3(pos, fresh), BiomeBlendSampler.sample(pos, fresh, keys), "blend " + biomeCount);
                cases++;
            }
        }
        // a fetcher that ignores keys entirely still matches when every key is distinct (null keys are never memoized)
        CubicSampler.Vec3Fetcher positional = (x, y, z) -> new Vec3(x * 0.001, y * 0.002, z * 0.003);
        for (int i = 0; i < 500; i++) {
            Vec3 pos = new Vec3(rng.nextGaussian() * 1000, rng.nextGaussian() * 100, rng.nextGaussian() * 1000);
            same(CubicSampler.gaussianSampleVec3(pos, positional), BiomeBlendSampler.sample(pos, positional, (x, y, z) -> null), "null keys");
            cases++;
        }
        System.out.println("  blend cases: " + cases);
    }

    private static void checkVariants(Random rng) {
        int cases = 0;
        for (int round = 0; round < 2000; round++) {
            List<WeightedEntry.Wrapper<String>> list = new ArrayList<>();
            int size = 1 + rng.nextInt(8);
            for (int i = 0; i < size; i++) list.add(WeightedEntry.wrap("v" + i, 1 + rng.nextInt(round % 3 == 0 ? 1 : 20)));
            int total = WeightedRandom.getTotalWeight(list);
            for (int index = -1; index <= total; index++) {
                WeightedEntry.Wrapper<String> expected = WeightedRandom.getWeightedItem(list, index).orElse(null);
                WeightedEntry.Wrapper<String> actual = RenderSupport.selectVariant(list, index);
                if (expected != actual) throw new AssertionError("variant mismatch at " + index + " in " + list);
                cases++;
            }
        }
        System.out.println("  variant cases: " + cases);
    }
}
