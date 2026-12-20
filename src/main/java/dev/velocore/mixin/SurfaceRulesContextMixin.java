package dev.velocore.mixin;

import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Single-threaded per chunk in SurfaceSystem.buildSurface. Reuses one lazy biome Supplier across Y steps. */
@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$Context")
abstract class SurfaceRulesContextMixin {
    @Shadow @Final private Function<BlockPos, Holder<Biome>> biomeGetter;
    @Shadow @Final BlockPos.MutableBlockPos pos;
    @Shadow Supplier<Holder<Biome>> biome;
    @Shadow long lastUpdateY;
    @Shadow int blockY;
    @Shadow int waterHeight;
    @Shadow int stoneDepthBelow;
    @Shadow int stoneDepthAbove;

    @Unique private int velocore$biomeX;
    @Unique private int velocore$biomeY;
    @Unique private int velocore$biomeZ;
    @Unique private Holder<Biome> velocore$cachedBiome;
    @Unique private boolean velocore$biomeValid;
    @Unique private final Supplier<Holder<Biome>> velocore$biomeSupplier = () -> {
        if (!this.velocore$biomeValid) {
            this.velocore$cachedBiome = this.biomeGetter.apply(
                    this.pos.set(this.velocore$biomeX, this.velocore$biomeY, this.velocore$biomeZ));
            this.velocore$biomeValid = true;
        }
        return this.velocore$cachedBiome;
    };

    @Inject(method = "updateY", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$updateY(int stoneDepthAbove, int stoneDepthBelow, int waterHeight,
                                  int x, int y, int z, CallbackInfo ci) {
        this.lastUpdateY++;
        this.velocore$biomeX = x;
        this.velocore$biomeY = y;
        this.velocore$biomeZ = z;
        this.velocore$cachedBiome = null;
        this.velocore$biomeValid = false;
        this.biome = this.velocore$biomeSupplier;
        this.blockY = y;
        this.waterHeight = waterHeight;
        this.stoneDepthBelow = stoneDepthBelow;
        this.stoneDepthAbove = stoneDepthAbove;
        ci.cancel();
    }
}
