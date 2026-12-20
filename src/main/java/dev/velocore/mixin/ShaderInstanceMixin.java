package dev.velocore.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.velocore.client.RenderSupport;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Vanilla binds the 12 default samplers on every draw call by building "Sampler" + i, i.e. 12 new strings per draw.
 * The loop bound is read once before the first iteration; this handler performs the identical calls in the identical
 * order with constant names and returns 0 so the original loop body never runs. If the constant is not found the vanilla
 * loop stays untouched.
 */
@Mixin(ShaderInstance.class)
abstract class ShaderInstanceMixin {
    @ModifyConstant(method = "setDefaultUniforms", require = 0, allow = 1, constant = @Constant(intValue = 12))
    private int velocore$bindSamplers(int count) {
        ShaderInstance self = (ShaderInstance) (Object) this;
        for (int i = 0; i < count; i++) {
            int texture = RenderSystem.getShaderTexture(i);
            String name = i < RenderSupport.SAMPLER_NAMES.length ? RenderSupport.SAMPLER_NAMES[i] : "Sampler" + i;
            self.setSampler(name, texture);
        }
        return 0;
    }
}
