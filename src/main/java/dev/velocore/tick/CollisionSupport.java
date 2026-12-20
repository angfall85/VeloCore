package dev.velocore.tick;

import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Cursor3D;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Exact-semantics fast paths for CollisionGetter.findSupportingBlock and block collision existence checks.
 * Avoids allocating BlockCollisions iterators, Shapes.create(box) on full-cube paths, and Shapes.block().move().
 */
public final class CollisionSupport {
    private CollisionSupport() {}

    public static Optional<BlockPos> findSupportingBlock(CollisionGetter getter, Entity entity, AABB box) {
        CollisionContext context = CollisionContext.of(entity);
        int minX = Mth.floor(box.minX - 1.0E-7) - 1;
        int maxX = Mth.floor(box.maxX + 1.0E-7) + 1;
        int minY = Mth.floor(box.minY - 1.0E-7) - 1;
        int maxY = Mth.floor(box.maxY + 1.0E-7) + 1;
        int minZ = Mth.floor(box.minZ - 1.0E-7) - 1;
        int maxZ = Mth.floor(box.maxZ + 1.0E-7) + 1;
        Cursor3D cursor = new Cursor3D(minX, minY, minZ, maxX, maxY, maxZ);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Vec3 entityPos = entity.position();

        BlockGetter cachedChunk = null;
        long cachedChunkPos = Long.MIN_VALUE;
        VoxelShape entityShape = null;

        boolean hasBest = false;
        int bestX = 0, bestY = 0, bestZ = 0;
        double bestDist = Double.MAX_VALUE;

        while (cursor.advance()) {
            int type = cursor.getNextType();
            if (type == 3) continue;
            int x = cursor.nextX();
            int y = cursor.nextY();
            int z = cursor.nextZ();
            int cx = SectionPos.blockToSectionCoord(x);
            int cz = SectionPos.blockToSectionCoord(z);
            long chunkKey = ChunkPos.asLong(cx, cz);
            BlockGetter chunk;
            if (cachedChunk != null && cachedChunkPos == chunkKey) {
                chunk = cachedChunk;
            } else {
                chunk = getter.getChunkForCollisions(cx, cz);
                cachedChunk = chunk;
                cachedChunkPos = chunkKey;
            }
            if (chunk == null) continue;

            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if ((type == 1 && !state.hasLargeCollisionShape())
                    || (type == 2 && !state.is(Blocks.MOVING_PISTON))) {
                continue;
            }

            VoxelShape shape = state.getCollisionShape(getter, pos, context);
            boolean collides;
            if (shape == Shapes.block()) {
                collides = box.intersects((double) x, (double) y, (double) z, (double) x + 1.0, (double) y + 1.0, (double) z + 1.0);
            } else if (shape.isEmpty()) {
                collides = false;
            } else if (cannotOverlap(box, shape, x, y, z)) {
                collides = false;
            } else {
                VoxelShape moved = shape.move((double) x, (double) y, (double) z);
                if (moved.isEmpty()) {
                    collides = false;
                } else {
                    if (entityShape == null) entityShape = Shapes.create(box);
                    collides = Shapes.joinIsNotEmpty(moved, entityShape, BooleanOp.AND);
                }
            }

            if (collides) {
                double dist = pos.distToCenterSqr(entityPos);
                if (dist < bestDist || (dist == bestDist && (!hasBest || compareBlockPos(bestX, bestY, bestZ, x, y, z) < 0))) {
                    hasBest = true;
                    bestX = x;
                    bestY = y;
                    bestZ = z;
                    bestDist = dist;
                }
            }
        }

        return hasBest ? Optional.of(new BlockPos(bestX, bestY, bestZ)) : Optional.empty();
    }

    public static boolean hasBlockCollision(CollisionGetter getter, @Nullable Entity entity, AABB box) {
        CollisionContext context = entity == null ? CollisionContext.empty() : CollisionContext.of(entity);
        int minX = Mth.floor(box.minX - 1.0E-7) - 1;
        int maxX = Mth.floor(box.maxX + 1.0E-7) + 1;
        int minY = Mth.floor(box.minY - 1.0E-7) - 1;
        int maxY = Mth.floor(box.maxY + 1.0E-7) + 1;
        int minZ = Mth.floor(box.minZ - 1.0E-7) - 1;
        int maxZ = Mth.floor(box.maxZ + 1.0E-7) + 1;
        Cursor3D cursor = new Cursor3D(minX, minY, minZ, maxX, maxY, maxZ);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        BlockGetter cachedChunk = null;
        long cachedChunkPos = Long.MIN_VALUE;
        VoxelShape entityShape = null;

        while (cursor.advance()) {
            int type = cursor.getNextType();
            if (type == 3) continue;
            int x = cursor.nextX();
            int y = cursor.nextY();
            int z = cursor.nextZ();
            int cx = SectionPos.blockToSectionCoord(x);
            int cz = SectionPos.blockToSectionCoord(z);
            long chunkKey = ChunkPos.asLong(cx, cz);
            BlockGetter chunk;
            if (cachedChunk != null && cachedChunkPos == chunkKey) {
                chunk = cachedChunk;
            } else {
                chunk = getter.getChunkForCollisions(cx, cz);
                cachedChunk = chunk;
                cachedChunkPos = chunkKey;
            }
            if (chunk == null) continue;

            pos.set(x, y, z);
            BlockState state = chunk.getBlockState(pos);
            if ((type == 1 && !state.hasLargeCollisionShape())
                    || (type == 2 && !state.is(Blocks.MOVING_PISTON))) {
                continue;
            }

            VoxelShape shape = state.getCollisionShape(getter, pos, context);
            if (shape == Shapes.block()) {
                if (box.intersects((double) x, (double) y, (double) z, (double) x + 1.0, (double) y + 1.0, (double) z + 1.0)) {
                    return true;
                }
            } else if (!shape.isEmpty()) {
                if (cannotOverlap(box, shape, x, y, z)) {
                    continue;
                }
                VoxelShape moved = shape.move((double) x, (double) y, (double) z);
                if (!moved.isEmpty()) {
                    if (entityShape == null) entityShape = Shapes.create(box);
                    if (Shapes.joinIsNotEmpty(moved, entityShape, BooleanOp.AND)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * True only when vanilla's {@code Shapes.joinIsNotEmpty(shape.move(x, y, z), Shapes.create(box), AND)} is
     * guaranteed false, so the move() allocation can be skipped. Uses the actual (context-dependent) shape bounds,
     * not the empty-context {@code hasLargeCollisionShape} flag:
     * if the non-empty shape lies inside its unit cell and the box does not intersect that cell's open interior,
     * then on the separating axis every coordinate of the moved shape is at most (or at least) every coordinate of
     * the box (IEEE addition is monotonic), so IndirectMerger produces no interval where both shapes are filled.
     */
    public static boolean cannotOverlap(AABB box, VoxelShape shape, int x, int y, int z) {
        if (box.intersects((double) x, (double) y, (double) z, (double) x + 1.0, (double) y + 1.0, (double) z + 1.0)) {
            return false;
        }
        return shape.min(Direction.Axis.X) >= 0.0 && shape.max(Direction.Axis.X) <= 1.0
                && shape.min(Direction.Axis.Y) >= 0.0 && shape.max(Direction.Axis.Y) <= 1.0
                && shape.min(Direction.Axis.Z) >= 0.0 && shape.max(Direction.Axis.Z) <= 1.0;
    }

    /** Exact Vec3i.compareTo ordering (Y, then Z, then X). */
    public static int compareBlockPos(int ax, int ay, int az, int bx, int by, int bz) {
        if (ay == by) {
            return az == bz ? ax - bx : az - bz;
        }
        return ay - by;
    }
}
