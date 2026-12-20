package dev.velocore;

import java.util.Arrays;

public final class StatsCheck {
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    private static void near(double actual, double expected, String label) {
        check(Math.abs(actual - expected) < 1e-8, label + " " + actual);
    }

    public static void main(String[] args) {
        var empty = Stats.frames(new long[0]);
        check(empty.fps() == null && empty.times().p99Ms() == null, "empty window");
        var two = Stats.frames(new long[]{10_000_000, 30_000_000});
        near(two.fps(), 50, "reciprocal mean, not average of instantaneous FPS");
        check(two.low1Fps() == null && two.low01Fps() == null, "short window");
        long[] frames = new long[1000];
        Arrays.fill(frames, 10_000_000);
        frames[0] = 100_000_000;
        var f = Stats.frames(frames);
        near(f.low01Fps(), 10, "slowest one");
        near(f.low1Fps(), 1000.0 / 19, "slowest ten");
        check(f.tail1Count() == 10 && f.tail01Count() == 1, "tail sizes");
        check(frames[0] == 100_000_000, "preserve input order");
        long[] sequence = new long[1001];
        Arrays.setAll(sequence, i -> (i + 1L) * 1_000_000);
        var q = Stats.frames(sequence);
        near(q.times().p50Ms(), 501, "p50");
        near(q.times().p90Ms(), 901, "p90");
        near(q.times().p95Ms(), 951, "p95");
        near(q.times().p99Ms(), 991, "p99");
        near(q.times().p999Ms(), 1000, "p99.9");
        check(q.tail1Count() == 11 && q.tail01Count() == 2, "round up");
        near(Stats.tps(21, 15, 1_000_000_015), 20, "tick boundaries");
        near(Stats.tps(11, 0, 1_000_000_000), 10, "slow server");
        check(Stats.tps(1, 0, 0) == null, "missing tick interval");
        var baseline = new MemoryProbe.Gc(4L, 20L);
        var delta = new MemoryProbe.Gc(6L, 20L).since(baseline);
        check(delta.collections() == 2 && delta.collectionMs() == 0, "zero is data");
        var missing = new MemoryProbe.Gc(null, 1L).since(baseline);
        check(missing.collections() == null && missing.collectionMs() == null, "unsupported or reset counter");
        System.out.println("VeloCore statistics checks passed");
    }
}
