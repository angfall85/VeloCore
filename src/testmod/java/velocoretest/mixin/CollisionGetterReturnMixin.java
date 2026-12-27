package velocoretest.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import velocoretest.Ghost;

/** Adds a shape to the result of the default getBlockCollisions. */
@Mixin(CollisionGetter.class)
interface CollisionGetterReturnMixin {
    @ModifyReturnValue(method = "getBlockCollisions", at = @At("RETURN"))
    private Iterable<VoxelShape> velocoretest$append(Iterable<VoxelShape> original, @Nullable Entity entity, AABB box) {
        return Ghost.append(original, box);
    }
}
