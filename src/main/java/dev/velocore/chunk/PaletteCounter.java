package dev.velocore.chunk;

import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;

/** Counts the palette indices of a section. */
public final class PaletteCounter {
    /** Sections with their own palette have at most 256 entries; the global palette (tens of thousands) stays vanilla. */
    private static final int MAX_PALETTE = 512;

    private PaletteCounter() {}

    /** Entries per palette index, or null if the vanilla code has to count (one value, global palette, foreign storage, invalid index). */
    public static int[] count(BitStorage storage, int paletteSize) {
        if (paletteSize < 2 || paletteSize > MAX_PALETTE || storage.getClass() != SimpleBitStorage.class) return null;
        int[] counts = new int[paletteSize];
        int bits = storage.getBits();
        int perLong = 64 / bits;
        long mask = (1L << bits) - 1L;
        int left = storage.getSize();
        for (long word : storage.getRaw()) {
            for (int i = Math.min(perLong, left); i > 0; i--) {
                int id = (int) (word & mask);
                if (id >= paletteSize) return null;
                counts[id]++;
                word >>>= bits;
            }
            left -= perLong;
            if (left <= 0) break;
        }
        return counts;
    }
}
