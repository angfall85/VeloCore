package dev.velocore.client;

import java.util.List;
import net.minecraft.util.random.WeightedEntry;

/** Allocation-free helpers for the Stage 6 rendering modules. Pure functions, safe on any thread. */
public final class RenderSupport {
    /** Constant names of the 12 default shader samplers, equal to vanilla "Sampler" + i. */
    public static final String[] SAMPLER_NAMES = {
            "Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5",
            "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11"
    };

    private RenderSupport() {}

    /**
     * Same choice as {@code WeightedRandom.getWeightedItem(entries, index)} without the iterator and Optional:
     * subtract weights in list order and return the first entry (wrapper) that makes the index negative, or null.
     */
    public static <T> WeightedEntry.Wrapper<T> selectVariant(List<WeightedEntry.Wrapper<T>> entries, int index) {
        for (int i = 0, n = entries.size(); i < n; i++) {
            WeightedEntry.Wrapper<T> entry = entries.get(i);
            index -= entry.getWeight().asInt();
            if (index < 0) return entry;
        }
        return null;
    }
}
