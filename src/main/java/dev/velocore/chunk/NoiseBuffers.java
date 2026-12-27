package dev.velocore.chunk;

import java.util.Arrays;

/**
 * Temporary arrays of nested density function sums, one set per thread. A sum inside a sum gets the next level, so no
 * array is handed out twice at the same time. Generation alternates between two lengths (a noise column and a noise
 * cell), so each level keeps two arrays.
 */
public final class NoiseBuffers {
    private static final ThreadLocal<NoiseBuffers> LOCAL = ThreadLocal.withInitial(NoiseBuffers::new);
    /** Larger requests (other generators) are not kept. */
    private static final int MAX_LENGTH = 4096;

    private double[][] first = new double[8][];
    private double[][] second = new double[8][];
    private int depth;

    private NoiseBuffers() {}

    public static NoiseBuffers local() {
        return LOCAL.get();
    }

    /** An array of zeros, exactly like a new one. Every call must be followed by {@link #release()}. */
    public double[] acquire(int length) {
        int level = this.depth++;
        if (length > MAX_LENGTH) return new double[length];
        // Not "==": larger requests return above without growing the table, so levels can be skipped here.
        if (level >= this.first.length) {
            this.first = Arrays.copyOf(this.first, level * 2);
            this.second = Arrays.copyOf(this.second, level * 2);
        }
        double[] buffer = this.first[level];
        if (buffer == null || buffer.length != length) {
            double[] other = this.second[level];
            this.second[level] = buffer;
            buffer = other;
            if (buffer == null || buffer.length != length) {
                return this.first[level] = new double[length];
            }
            this.first[level] = buffer;
        }
        Arrays.fill(buffer, 0.0);
        return buffer;
    }

    public void release() {
        this.depth--;
    }
}
