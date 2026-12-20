package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.velocore.chunk.ClimateBounds;
import java.util.List;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flattens 7 Climate.Parameter bounds into one contiguous long[14] for exact integer distance checks without boxing. */
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree$Node")
abstract class ClimateRTreeNodeMixin {
    @Shadow @Final protected Climate.Parameter[] parameterSpace;
    @Unique private long[] velocore$bounds;

    @Inject(method = "<init>", at = @At("TAIL"), require = 0)
    private void velocore$flattenBounds(List<Climate.Parameter> params, CallbackInfo ci) {
        this.velocore$bounds = ClimateBounds.flatten(this.parameterSpace);
    }

    @WrapMethod(method = "distance([J)J", require = 0)
    private long velocore$distance(long[] values, Operation<Long> original) {
        long[] bounds = this.velocore$bounds;
        if (bounds != null && values.length >= 7) {
            return ClimateBounds.distance(bounds, values);
        }
        return original.call(values);
    }
}
