package dev.velocore.mixin;

import java.util.Map;
import java.util.function.Function;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** One NoiseChunk belongs to one chunk and is used by one generation step at a time. */
// Below the default priority: other mods' injectors may still target an overwritten method then.
@Mixin(value = NoiseChunk.class, priority = 500)
abstract class NoiseChunkWrapMixin {
    @Shadow @Final private Map<DensityFunction, DensityFunction> wrapped;
    @Unique private Function<DensityFunction, DensityFunction> velocore$wrapNew;

    @Shadow
    private DensityFunction wrapNew(DensityFunction function) {
        throw new AssertionError();
    }

    /**
     * @author Angfall
     * @reason The same map lookup with one function object per NoiseChunk instead of one per density function node.
     */
    @Overwrite
    protected DensityFunction wrap(DensityFunction function) {
        // Called from the constructor, so the function object is created here and not by a field initializer.
        Function<DensityFunction, DensityFunction> create = this.velocore$wrapNew;
        if (create == null) this.velocore$wrapNew = create = this::wrapNew;
        return this.wrapped.computeIfAbsent(function, create);
    }
}
