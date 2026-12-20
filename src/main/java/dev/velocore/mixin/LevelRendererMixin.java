package dev.velocore.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.velocore.client.SectionPositions;
import dev.velocore.client.PositionTableState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin implements PositionTableState {
    @Unique private SectionPositions velocore$positions;

    @Override
    public boolean velocore$hasPositionTable() {
        return velocore$positions != null;
    }

    // The only use of this value in compileSections is the light engine's coordinate lookup.
    @WrapOperation(method = "compileSections", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/SectionPos;of(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/SectionPos;"))
    private SectionPos velocore$position(BlockPos origin, Operation<SectionPos> original) {
        if (velocore$positions == null) velocore$positions = new SectionPositions();
        SectionPos cached = velocore$positions.find(origin);
        if (cached != null) return cached;
        SectionPos result = original.call(origin);
        velocore$positions.remember(result);
        return result;
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void velocore$release(ClientLevel level, CallbackInfo info) {
        velocore$positions = null;
    }
}
