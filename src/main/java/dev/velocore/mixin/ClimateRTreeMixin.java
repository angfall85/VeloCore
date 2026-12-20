package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.velocore.chunk.ClimateBounds;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Reuses a per-thread long[7] scratch array during Climate.RTree.search; never escapes the lookup. */
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree")
abstract class ClimateRTreeMixin {
    @WrapOperation(method = "search", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Climate$TargetPoint;toParameterArray()[J"))
    private long[] velocore$reuseTargetArray(Climate.TargetPoint point, Operation<long[]> original) {
        return ClimateBounds.fillTarget(point);
    }
}
