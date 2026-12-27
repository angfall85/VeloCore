package dev.velocore.mixin;

import dev.velocore.chunk.NoiseBuffers;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The sum of two density functions fills a thread-local array instead of a new one. Other operations stay vanilla. */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Ap2")
abstract class DensityAp2Mixin {
    @Shadow @Final private DensityFunction argument1;
    @Shadow @Final private DensityFunction argument2;
    @Unique private boolean velocore$add;

    @Inject(method = "<init>", at = @At("TAIL"), require = 0)
    private void velocore$readType(@Coerce Object type, DensityFunction argument1, DensityFunction argument2,
                                   double minValue, double maxValue, CallbackInfo ci) {
        this.velocore$add = type instanceof Enum<?> constant && constant.name().equals("ADD");
    }

    @Inject(method = "fillArray", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$fillSum(double[] values, DensityFunction.ContextProvider provider, CallbackInfo ci) {
        if (!this.velocore$add) return;
        this.argument1.fillArray(values, provider);
        NoiseBuffers buffers = NoiseBuffers.local();
        double[] addend = buffers.acquire(values.length);
        try {
            this.argument2.fillArray(addend, provider);
            for (int i = 0; i < values.length; i++) values[i] += addend[i];
        } finally {
            buffers.release();
        }
        ci.cancel();
    }
}
