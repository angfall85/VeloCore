package dev.velocore.mixin;

import com.google.common.collect.AbstractIterator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.velocore.tick.CollisionFlags;
import dev.velocore.tick.CollisionSupport;
import java.util.function.BiFunction;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Cursor3D;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Exact replacement of BlockCollisions.computeNext: creates entityShape only when a partial block shape must really
 * be joined with it, and skips VoxelShape.move() for partial shapes that provably cannot overlap the box.
 *
 * <p>The mixin extends the target's superclass so the inherited {@code AbstractIterator.endOfData()} is called
 * directly; a {@code @Shadow} cannot reach inherited methods (the root cause of the Stage 5 apply failure).
 */
@Mixin(BlockCollisions.class)
abstract class BlockCollisionsMixin<T> extends AbstractIterator<T> {
    @Shadow @Final private AABB box;
    @Shadow @Final private CollisionContext context;
    @Shadow @Final private Cursor3D cursor;
    @Shadow @Final private BlockPos.MutableBlockPos pos;
    @Shadow @Final @Mutable private VoxelShape entityShape;
    @Shadow @Final private CollisionGetter collisionGetter;
    @Shadow @Final private boolean onlySuffocatingBlocks;
    @Shadow @Final private BiFunction<BlockPos.MutableBlockPos, VoxelShape, T> resultProvider;

    @Shadow @Nullable
    private BlockGetter getChunk(int x, int z) {
        throw new AssertionError();
    }

    // Defers Shapes.create(box) only when the computeNext replacement below is confirmed wired (see CollisionFlags).
    @WrapOperation(method = "<init>", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;create(Lnet/minecraft/world/phys/AABB;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape velocore$deferEntityShape(AABB box, Operation<VoxelShape> original) {
        return CollisionFlags.deferEntityShape() ? null : original.call(box);
    }

    @Inject(method = "computeNext", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$computeNext(CallbackInfoReturnable<T> cir) {
        // entityShape is null only in iterators created while computeNext was replaced; those must finish here.
        if (!CollisionFlags.replaceIterator() && this.entityShape != null) return;
        Cursor3D cursor = this.cursor;
        AABB box = this.box;
        BlockPos.MutableBlockPos pos = this.pos;
        CollisionGetter getter = this.collisionGetter;
        CollisionContext context = this.context;
        boolean onlySuffocating = this.onlySuffocatingBlocks;

        while (cursor.advance()) {
            int x = cursor.nextX();
            int y = cursor.nextY();
            int z = cursor.nextZ();
            int type = cursor.getNextType();
            if (type == 3) continue;
            BlockGetter chunk = this.getChunk(x, z);
            if (chunk == null) continue;

            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if ((onlySuffocating && !state.isSuffocating(chunk, pos))
                    || (type == 1 && !state.hasLargeCollisionShape())
                    || (type == 2 && !state.is(Blocks.MOVING_PISTON))) {
                continue;
            }

            VoxelShape shape = state.getCollisionShape(getter, pos, context);
            if (shape == Shapes.block()) {
                if (box.intersects((double) x, (double) y, (double) z, (double) x + 1.0, (double) y + 1.0, (double) z + 1.0)) {
                    cir.setReturnValue(this.resultProvider.apply(pos, shape.move((double) x, (double) y, (double) z)));
                    return;
                }
            } else if (!shape.isEmpty() && !CollisionSupport.cannotOverlap(box, shape, x, y, z)) {
                VoxelShape moved = shape.move((double) x, (double) y, (double) z);
                if (!moved.isEmpty()) {
                    VoxelShape entity = this.entityShape;
                    if (entity == null) {
                        entity = Shapes.create(box);
                        this.entityShape = entity;
                    }
                    if (Shapes.joinIsNotEmpty(moved, entity, BooleanOp.AND)) {
                        cir.setReturnValue(this.resultProvider.apply(pos, moved));
                        return;
                    }
                }
            }
        }
        cir.setReturnValue(this.endOfData());
    }
}
