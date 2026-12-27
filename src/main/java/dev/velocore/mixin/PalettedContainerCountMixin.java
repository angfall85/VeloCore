package dev.velocore.mixin;

import dev.velocore.chunk.PaletteCounter;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Block counts of a loaded chunk section are summed in an array instead of a hash map. Keeps no state. */
@Mixin(PalettedContainer.class)
abstract class PalettedContainerCountMixin<T> {
    @Shadow private volatile PalettedContainer.Data<T> data;

    @Inject(method = "count", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$countInArray(PalettedContainer.CountConsumer<T> consumer, CallbackInfo ci) {
        PalettedContainer.Data<T> data = this.data;
        int[] counts = PaletteCounter.count(data.storage(), data.palette().getSize());
        if (counts == null) return;
        for (int id = 0; id < counts.length; id++) {
            if (counts[id] != 0) consumer.accept(data.palette().valueFor(id), counts[id]);
        }
        ci.cancel();
    }
}
