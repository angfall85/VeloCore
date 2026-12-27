package dev.velocore.mixin;

import dev.velocore.tick.CollisionSupport;
import dev.velocore.tick.VanillaCollisions;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Zero-allocation fast paths for Level.findSupportingBlock, noBlockCollision, and noCollision. They do not call
 * getBlockCollisions, so they run only where it is certainly vanilla's: see {@link VanillaCollisions}.
 */
@Mixin(CollisionGetter.class)
public interface CollisionGetterMixin {
    @Shadow List<VoxelShape> getEntityCollisions(@Nullable Entity entity, AABB box);
    @Shadow WorldBorder getWorldBorder();

    @Inject(method = "findSupportingBlock", at = @At("HEAD"), cancellable = true, require = 0)
    default void velocore$findSupportingBlock(Entity entity, AABB box, CallbackInfoReturnable<Optional<BlockPos>> cir) {
        if (VanillaCollisions.direct((CollisionGetter) this)) {
            cir.setReturnValue(CollisionSupport.findSupportingBlock((CollisionGetter) this, entity, box));
        }
    }

    @Inject(method = "noBlockCollision", at = @At("HEAD"), cancellable = true, require = 0)
    default void velocore$noBlockCollision(@Nullable Entity entity, AABB box, CallbackInfoReturnable<Boolean> cir) {
        if (VanillaCollisions.direct((CollisionGetter) this)) {
            cir.setReturnValue(!CollisionSupport.hasBlockCollision((CollisionGetter) this, entity, box));
        }
    }

    @Inject(method = "noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    default void velocore$noCollision(@Nullable Entity entity, AABB box, CallbackInfoReturnable<Boolean> cir) {
        if (!VanillaCollisions.direct((CollisionGetter) this)) return;
        if (CollisionSupport.hasBlockCollision((CollisionGetter) this, entity, box)) {
            cir.setReturnValue(false);
            return;
        }
        if (!this.getEntityCollisions(entity, box).isEmpty()) {
            cir.setReturnValue(false);
            return;
        }
        if (entity == null) {
            cir.setReturnValue(true);
            return;
        }
        WorldBorder border = this.getWorldBorder();
        if (!border.isInsideCloseToBorder(entity, box)) {
            cir.setReturnValue(true);
            return;
        }
        cir.setReturnValue(!Shapes.joinIsNotEmpty(border.getCollisionShape(), Shapes.create(box), BooleanOp.AND));
    }
}
