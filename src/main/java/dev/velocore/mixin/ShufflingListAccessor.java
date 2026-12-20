package dev.velocore.mixin;

import java.util.List;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ShufflingList.class)
public interface ShufflingListAccessor<U> {
    @Accessor("entries")
    List<ShufflingList.WeightedEntry<U>> velocore$entries();
}
