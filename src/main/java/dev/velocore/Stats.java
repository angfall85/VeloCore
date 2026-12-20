package dev.velocore;

import java.util.Arrays;

/** Times are monotonic wall-clock intervals in nanoseconds. Sort only after the window closes. */
public final class Stats {
    public record Times(int count, Double meanMs, Double p50Ms, Double p90Ms, Double p95Ms,
                        Double p99Ms, Double p999Ms, Double maxMs) {}
    public record Frames(Times times, Double fps, Double low1Fps, Double low01Fps,
                         int tail1Count, int tail01Count) {}

    private Stats() {}

    public static Times times(long[] samples) {
        if (samples.length == 0) return new Times(0, null, null, null, null, null, null, null);
        long[] sorted = samples.clone();
        Arrays.sort(sorted);
        double mean = Arrays.stream(sorted).average().orElseThrow() / 1e6;
        return new Times(sorted.length, mean, percentile(sorted, 500), percentile(sorted, 900),
                percentile(sorted, 950), percentile(sorted, 990), percentile(sorted, 999),
                sorted[sorted.length - 1] / 1e6);
    }

    private static double percentile(long[] sorted, int permille) {
        int rank = (int) ((sorted.length * (long) permille + 999) / 1000);
        return sorted[rank - 1] / 1e6;
    }

    public static Frames frames(long[] samples) {
        Times t = times(samples);
        if (t.count == 0) return new Frames(t, null, null, null, 0, 0);
        long[] sorted = samples.clone();
        Arrays.sort(sorted);
        int one = (sorted.length + 99) / 100;
        int tenth = (sorted.length + 999) / 1000;
        return new Frames(t, 1000 / t.meanMs, sorted.length < 100 ? null : tailFps(sorted, one),
                sorted.length < 1000 ? null : tailFps(sorted, tenth), one, tenth);
    }

    private static double tailFps(long[] sorted, int count) {
        double sum = 0;
        for (int i = sorted.length - count; i < sorted.length; i++) sum += sorted[i];
        return count * 1e9 / sum;
    }

    public static Double tps(int ticks, long firstStart, long lastStart) {
        return ticks < 2 || lastStart <= firstStart ? null : (ticks - 1) * 1e9 / (lastStart - firstStart);
    }
}
