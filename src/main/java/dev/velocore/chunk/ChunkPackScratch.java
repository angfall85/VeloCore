package dev.velocore.chunk;

import java.util.Arrays;
import java.util.function.IntUnaryOperator;

/** Per-thread non-escaping scratch buffers for PalettedContainer.pack. Never retained past the call. */
public final class ChunkPackScratch {
    public static final int MAX_REMAP_PALETTE = 256;

    private static final ThreadLocal<ChunkPackScratch> LOCAL = ThreadLocal.withInitial(ChunkPackScratch::new);

    private final int[] blockBuffer = new int[4096];
    private final int[] biomeBuffer = new int[64];
    private final int[] remap = new int[MAX_REMAP_PALETTE];

    private ChunkPackScratch() {}

    public static ChunkPackScratch current() {
        return LOCAL.get();
    }

    public int[] dataBuffer(int size) {
        if (size == 4096) return blockBuffer;
        if (size == 64) return biomeBuffer;
        return new int[size];
    }

    public int[] clearedRemap(int paletteSize) {
        Arrays.fill(this.remap, 0, paletteSize, -1);
        return this.remap;
    }

    /**
     * Remaps unpacked indices in-place in exact vanilla first-encounter order while calling {@code mapper}
     * at most once per distinct source palette index in {@code [0, paletteSize)}.
     */
    public void remapIndexed(int[] data, int paletteSize, IntUnaryOperator mapper) {
        if (paletteSize <= 0 || paletteSize > MAX_REMAP_PALETTE) {
            remapFallback(data, mapper);
            return;
        }
        int[] table = this.remap;
        Arrays.fill(table, 0, paletteSize, -1);
        for (int k = 0; k < data.length; k++) {
            int oldId = data[k];
            if (oldId >= 0 && oldId < paletteSize) {
                int newId = table[oldId];
                if (newId < 0) {
                    newId = mapper.applyAsInt(oldId);
                    table[oldId] = newId;
                }
                data[k] = newId;
            } else {
                // Unexpected out-of-range id (e.g. custom palette implementation): fall back without caching.
                data[k] = mapper.applyAsInt(oldId);
            }
        }
    }

    /** Exact vanilla run-length cached remap fallback for global palettes (> 256 entries). */
    public static void remapFallback(int[] data, IntUnaryOperator mapper) {
        int lastOld = -1;
        int lastNew = -1;
        for (int k = 0; k < data.length; k++) {
            int oldId = data[k];
            if (oldId != lastOld) {
                lastOld = oldId;
                lastNew = mapper.applyAsInt(oldId);
            }
            data[k] = lastNew;
        }
    }
}
