package velocoretest.mixin;

import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import velocoretest.Ghost;

/** Gives Level its own getBlockCollisions, like a Level subclass that overrides it. */
@Mixin(Level.class)
abstract class LevelOverrideMixin implements CollisionGetter {
    @Override
    public Iterable<VoxelShape> getBlockCollisions(@Nullable Entity entity, AABB box) {
        // The body of the vanilla default method. CollisionGetter.super.getBlockCollisions(...) crashes on NeoForge
        // 21.1.22: its Mixin 0.8.6 turns that call into an invalid one.
        return Ghost.append(() -> new BlockCollisions<>(this, entity, box, false, (pos, shape) -> shape), box);
    }
}
