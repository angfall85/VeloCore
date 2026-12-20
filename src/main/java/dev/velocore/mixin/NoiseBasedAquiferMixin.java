package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.apache.commons.lang3.mutable.MutableDouble;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Single-threaded per NoiseChunk. Reuses one MutableDouble scratch holder for barrier noise memoization. */
@Mixin(targets = "net.minecraft.world.level.levelgen.Aquifer$NoiseBasedAquifer")
abstract class NoiseBasedAquiferMixin {
    @Unique private final MutableDouble velocore$barrier = new MutableDouble(Double.NaN);

    @WrapOperation(method = "computeSubstance", require = 0, allow = 1,
            at = @At(value = "NEW", target = "(D)Lorg/apache/commons/lang3/mutable/MutableDouble;"))
    private MutableDouble velocore$reuseBarrier(double initial, Operation<MutableDouble> original) {
        this.velocore$barrier.setValue(initial);
        return this.velocore$barrier;
    }
}
