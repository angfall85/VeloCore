package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.velocore.client.BiomeBlendSampler;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fog colour blending without per-sample Vec3 objects. Within one call the vanilla fetcher is a function of the biome at
 * the quart position only (fog colour plus a brightness factor fixed for the call), so its result is reused per biome.
 */
@Mixin(FogRenderer.class)
abstract class FogRendererMixin {
    @WrapOperation(method = "setupColor", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/CubicSampler;gaussianSampleVec3(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/util/CubicSampler$Vec3Fetcher;)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 velocore$fogColor(Vec3 pos, CubicSampler.Vec3Fetcher fetcher, Operation<Vec3> original,
                                          Camera camera, float partialTick, ClientLevel level, int renderDistance, float darkenAmount) {
        var biomes = level.getBiomeManager();
        return BiomeBlendSampler.sample(pos, fetcher, biomes::getNoiseBiomeAtQuart);
    }
}
