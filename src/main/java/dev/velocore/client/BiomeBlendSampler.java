package dev.velocore.client;

import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Bit-exact replacement for {@link CubicSampler#gaussianSampleVec3} at call sites whose fetcher depends only on the
 * biome at the sampled quart position (vanilla sky and fog colour blending).
 *
 * <p>Vanilla creates two to three {@link Vec3} objects for each of the 216 samples. This version keeps the running
 * sum in primitives and calls the original fetcher once per distinct biome key of the 6×6×6 neighbourhood. The weights,
 * summation order and every floating point operation are identical to vanilla, so the result is equal bit for bit.
 * Instances are never shared: all state lives on the stack of a single call.</p>
 */
public final class BiomeBlendSampler {
    /** Same kernel as vanilla {@code CubicSampler.GAUSSIAN_SAMPLE_KERNEL}. */
    private static final double[] KERNEL = {0.0, 1.0, 4.0, 6.0, 4.0, 1.0, 0.0};
    /** Distinct keys remembered per call. Further keys fall back to calling the fetcher every time. */
    static final int MEMO = 16;

    /** Returns the identity key that fully determines the fetcher result at a quart position. */
    @FunctionalInterface
    public interface QuartKey {
        Object key(int x, int y, int z);
    }

    private BiomeBlendSampler() {}

    public static Vec3 sample(Vec3 pos, CubicSampler.Vec3Fetcher fetcher, QuartKey keys) {
        int i = Mth.floor(pos.x());
        int j = Mth.floor(pos.y());
        int k = Mth.floor(pos.z());
        double d0 = pos.x() - (double) i;
        double d1 = pos.y() - (double) j;
        double d2 = pos.z() - (double) k;
        double d3 = 0.0;
        double sx = 0.0, sy = 0.0, sz = 0.0;
        Object[] memoKeys = new Object[MEMO];
        Vec3[] memoValues = new Vec3[MEMO];
        int memoSize = 0;

        for (int l = 0; l < 6; l++) {
            double d4 = Mth.lerp(d0, KERNEL[l + 1], KERNEL[l]);
            int i1 = i - 2 + l;
            for (int j1 = 0; j1 < 6; j1++) {
                double d5 = Mth.lerp(d1, KERNEL[j1 + 1], KERNEL[j1]);
                int k1 = j - 2 + j1;
                for (int l1 = 0; l1 < 6; l1++) {
                    double d6 = Mth.lerp(d2, KERNEL[l1 + 1], KERNEL[l1]);
                    int i2 = k - 2 + l1;
                    double d7 = d4 * d5 * d6;
                    d3 += d7;
                    Object key = keys.key(i1, k1, i2);
                    Vec3 value = null;
                    for (int m = 0; m < memoSize; m++) {
                        if (memoKeys[m] == key) {
                            value = memoValues[m];
                            break;
                        }
                    }
                    if (value == null) {
                        value = fetcher.fetch(i1, k1, i2);
                        if (memoSize < MEMO && key != null) {
                            memoKeys[memoSize] = key;
                            memoValues[memoSize++] = value;
                        }
                    }
                    // vanilla: vec3 = vec3.add(fetch(...).scale(d7)) -> x + (fx * d7), in the same order
                    sx = sx + value.x * d7;
                    sy = sy + value.y * d7;
                    sz = sz + value.z * d7;
                }
            }
        }
        // vanilla: vec3.scale(1.0 / d3)
        double inv = 1.0 / d3;
        return new Vec3(sx * inv, sy * inv, sz * inv);
    }
}
