package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.velocore.client.BiomeBlendSampler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sky colour blending without per-sample Vec3 objects. The vanilla fetcher depends only on the biome at the quart
 * position, so it is called once per distinct biome and the weighted sum is kept in primitives (bit-exact result).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelSkyMixin {
    @WrapOperation(method = "getSkyColor", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/CubicSampler;gaussianSampleVec3(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/util/CubicSampler$Vec3Fetcher;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 velocore$skyColor(Vec3 pos, CubicSampler.Vec3Fetcher fetcher, Operation<Vec3> original) {
        var biomes = ((ClientLevel) (Object) this).getBiomeManager();
        return BiomeBlendSampler.sample(pos, fetcher, biomes::getNoiseBiomeAtQuart);
    }
}
