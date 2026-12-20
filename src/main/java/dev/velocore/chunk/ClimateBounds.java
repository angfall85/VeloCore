package dev.velocore.chunk;

import net.minecraft.world.level.biome.Climate;

/** Exact integer helpers for Climate.RTree lookups without per-node pointer chasing or long[7] allocations. */
public final class ClimateBounds {
    private static final ThreadLocal<long[]> TARGET_BUFFER = ThreadLocal.withInitial(() -> new long[7]);

    private ClimateBounds() {}

    public static long[] fillTarget(Climate.TargetPoint point) {
        long[] buf = TARGET_BUFFER.get();
        buf[0] = point.temperature();
        buf[1] = point.humidity();
        buf[2] = point.continentalness();
        buf[3] = point.erosion();
        buf[4] = point.depth();
        buf[5] = point.weirdness();
        buf[6] = 0L;
        return buf;
    }

    /** Flattens a 7-dimensional parameterSpace into [min0, max0, ..., min6, max6], or null if non-7D. */
    public static long[] flatten(Climate.Parameter[] space) {
        if (space == null || space.length != 7) return null;
        long[] bounds = new long[14];
        for (int i = 0; i < 7; i++) {
            Climate.Parameter p = space[i];
            if (p == null) return null;
            bounds[i << 1] = p.min();
            bounds[(i << 1) | 1] = p.max();
        }
        return bounds;
    }

    /** Bit-for-bit identical 64-bit integer distance matching vanilla Climate.RTree.Node.distance(long[]). */
    public static long distance(long[] bounds, long[] values) {
        long sum = 0L;
        long d0 = axisDistance(bounds[0], bounds[1], values[0]);
        sum += d0 * d0;
        long d1 = axisDistance(bounds[2], bounds[3], values[1]);
        sum += d1 * d1;
        long d2 = axisDistance(bounds[4], bounds[5], values[2]);
        sum += d2 * d2;
        long d3 = axisDistance(bounds[6], bounds[7], values[3]);
        sum += d3 * d3;
        long d4 = axisDistance(bounds[8], bounds[9], values[4]);
        sum += d4 * d4;
        long d5 = axisDistance(bounds[10], bounds[11], values[5]);
        sum += d5 * d5;
        long d6 = axisDistance(bounds[12], bounds[13], values[6]);
        sum += d6 * d6;
        return sum;
    }

    private static long axisDistance(long min, long max, long value) {
        long high = value - max;
        if (high > 0L) return high;
        long low = min - value;
        return low > 0L ? low : 0L;
    }
}
