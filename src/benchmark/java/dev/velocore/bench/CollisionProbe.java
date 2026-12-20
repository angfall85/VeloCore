package dev.velocore.bench;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.phys.AABB;

/**
 * Development probe: fills an isolated volume with a deterministic sample of every block state (plus moving pistons
 * with block entities) and compares, for many boxes and entity contexts, the optimized BlockCollisions iterator and
 * Level collision queries with the vanilla reference code (VanillaBlockCollisions, VanillaCollisionReference), which
 * gradle/vanilla-reference.gradle copies from the local Minecraft sources at build time. Any difference is reported as
 * a mismatch.
 */
final class CollisionProbe {
    private static final int SIZE_X = 64;
    private static final int SIZE_Y = 6;
    private static final int SIZE_Z = 64;
    private static final int STATES_PER_BLOCK = 24;
    private static final double[] SIZES = {0.0, 1.0E-8, 0.25, 0.5, 0.6, 0.98, 1.0, 1.4, 1.8, 2.0, 3.2};
    private static final double[] EDGE_OFFSETS = {0.0, 1.0E-8, -1.0E-8, 1.0E-7, -1.0E-7, 2.0E-7, -2.0E-7, 1.0E-6, -1.0E-6, 0.0625, 0.5};

    private record Hit(BlockPos pos, List<AABB> boxes) {}

    private final ServerLevel level;
    private final VanillaCollisionReference vanilla;
    private final int originX;
    private final int originY;
    private final int originZ;
    private long boxes, iterations, hits, queries, mismatches, mutantDifferences;
    private int movingPistons, placementErrors;
    private String firstMismatch;
    private final java.util.Map<String, Long> mismatchKinds = new java.util.HashMap<>();
    private final java.util.Map<String, String> firstByKind = new java.util.HashMap<>();

    CollisionProbe(ServerLevel level, int originX, int originY, int originZ) {
        this.level = level;
        this.vanilla = new VanillaCollisionReference(level);
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
    }

    Map<String, Object> run(List<Entity> entities, int boxCount) {
        Random random = new Random(0x5EED_C011L);
        int states = build(random);
        VanillaBlockCollisions.partialShapesOutsideCell = 0;
        VanillaBlockCollisions.partialShapesInsideCellNotIntersecting = 0;
        List<Entity> contexts = new ArrayList<>();
        contexts.add(null);
        contexts.addAll(entities);
        for (int n = 0; n < boxCount; n++) {
            AABB box = randomBox(random);
            boxes++;
            for (Entity entity : contexts) {
                compareIterators(entity, box, false);
                compareIterators(entity, box, true);
                compareQueries(entity, box);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("placedStates", states);
        result.put("movingPistons", movingPistons);
        result.put("placementErrors", placementErrors);
        result.put("boxes", boxes);
        result.put("entityContexts", contexts.size());
        result.put("iterations", iterations);
        result.put("hits", hits);
        result.put("queries", queries);
        result.put("partialShapesOutsideCell", VanillaBlockCollisions.partialShapesOutsideCell);
        result.put("partialShapesInsideCellNotIntersecting", VanillaBlockCollisions.partialShapesInsideCellNotIntersecting);
        result.put("mutantDifferences", mutantDifferences);
        result.put("mismatches", mismatches);
        result.put("firstMismatch", firstMismatch);
        result.put("mismatchKinds", new java.util.TreeMap<>(mismatchKinds));
        result.put("firstMismatchByKind", new java.util.TreeMap<>(firstByKind));
        return result;
    }

    /** Places a deterministic random arrangement of all sampled states. Returns the number of distinct states. */
    private int build(Random random) {
        List<BlockState> pool = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block == Blocks.TNT || block == Blocks.MOVING_PISTON) continue;
            List<BlockState> possible = new ArrayList<>(block.getStateDefinition().getPossibleStates());
            if (possible.size() > STATES_PER_BLOCK) {
                java.util.Collections.shuffle(possible, random);
                possible = possible.subList(0, STATES_PER_BLOCK);
            }
            pool.addAll(possible);
        }
        for (int cx = originX >> 4; cx <= (originX + SIZE_X) >> 4; cx++) {
            for (int cz = originZ >> 4; cz <= (originZ + SIZE_Z) >> 4; cz++) {
                level.getChunk(cx, cz);
            }
        }
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        int next = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < SIZE_Y; y++) {
            for (int x = 0; x < SIZE_X; x++) {
                for (int z = 0; z < SIZE_Z; z++) {
                    pos.set(originX + x, originY + y, originZ + z);
                    int roll = random.nextInt(100);
                    if (roll < 25) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
                    } else if (roll < 27) {
                        placeMovingPiston(pos.immutable(), random, pool, flags);
                    } else {
                        // first pass guarantees every sampled state appears at least once, then random states
                        BlockState state = next < pool.size() ? pool.get(next++) : pool.get(random.nextInt(pool.size()));
                        try {
                            level.setBlock(pos, state, flags);
                        } catch (RuntimeException e) {
                            placementErrors++;
                        }
                    }
                }
            }
        }
        return Math.min(next, pool.size());
    }

    private void placeMovingPiston(BlockPos pos, Random random, List<BlockState> pool, int flags) {
        Direction direction = Direction.values()[random.nextInt(6)];
        BlockState moving = Blocks.MOVING_PISTON.defaultBlockState()
                .setValue(MovingPistonBlock.FACING, direction)
                .setValue(MovingPistonBlock.TYPE, random.nextBoolean() ? PistonType.DEFAULT : PistonType.STICKY);
        BlockState moved = pool.get(random.nextInt(pool.size()));
        level.setBlock(pos, moving, flags);
        level.setBlockEntity(MovingPistonBlock.newMovingBlockEntity(pos, moving, moved, direction,
                random.nextBoolean(), random.nextInt(4) == 0));
        movingPistons++;
    }

    private AABB randomBox(Random random) {
        double[] min = new double[3];
        double[] max = new double[3];
        int[] origin = {originX, originY, originZ};
        int[] size = {SIZE_X, SIZE_Y, SIZE_Z};
        boolean aligned = random.nextInt(3) == 0;
        for (int a = 0; a < 3; a++) {
            double extent = SIZES[random.nextInt(SIZES.length)];
            double start = origin[a] - 1 + random.nextDouble() * (size[a] + 1);
            if (aligned) {
                start = Math.floor(start) + EDGE_OFFSETS[random.nextInt(EDGE_OFFSETS.length)];
                if (random.nextBoolean()) extent = Math.round(extent) + EDGE_OFFSETS[random.nextInt(EDGE_OFFSETS.length)];
            }
            min[a] = start;
            max[a] = start + Math.max(0.0, extent);
        }
        return new AABB(min[0], min[1], min[2], max[0], max[1], max[2]);
    }

    private void compareIterators(@Nullable Entity entity, AABB box, boolean suffocating) {
        List<Hit> expected = new ArrayList<>();
        new VanillaBlockCollisions<>(level, entity, box, suffocating, (p, s) -> new Hit(p.immutable(), s.toAabbs()))
                .forEachRemaining(expected::add);
        List<Hit> actual = new ArrayList<>();
        new BlockCollisions<>(level, entity, box, suffocating, (p, s) -> new Hit(p.immutable(), s.toAabbs()))
                .forEachRemaining(actual::add);
        iterations++;
        hits += expected.size();
        // Sensitivity control: the same comparison must notice a deliberately wrong (cell-overlap) algorithm.
        List<Hit> mutant = new ArrayList<>();
        new VanillaBlockCollisions<>(level, entity, box, suffocating, (p, s) -> new Hit(p.immutable(), s.toAabbs()))
                .mutant().forEachRemaining(mutant::add);
        if (!expected.equals(mutant)) mutantDifferences++;
        if (!expected.equals(actual)) {
            mismatch("BlockCollisions(suffocating=" + suffocating + ", entity=" + describe(entity) + ", box=" + box
                    + "): expected " + expected.size() + " hits, got " + actual.size());
        }
    }

    private void compareQueries(@Nullable Entity entity, AABB box) {
        queries++;
        if (level.noBlockCollision(entity, box) != vanilla.noBlockCollision(entity, box)) {
            mismatch("noBlockCollision(entity=" + describe(entity) + ", box=" + box + ")");
        }
        if (level.noCollision(entity, box) != vanilla.noCollision(entity, box)) {
            mismatch("noCollision(entity=" + describe(entity) + ", box=" + box + ")");
        }
        if (level.collidesWithSuffocatingBlock(entity, box) != vanilla.collidesWithSuffocatingBlock(entity, box)) {
            mismatch("collidesWithSuffocatingBlock(entity=" + describe(entity) + ", box=" + box + ")");
        }
        if (entity != null) {
            Optional<BlockPos> expected = vanilla.findSupportingBlock(entity, box);
            Optional<BlockPos> actual = level.findSupportingBlock(entity, box);
            if (!expected.equals(actual)) {
                mismatch("findSupportingBlock(entity=" + describe(entity) + ", box=" + box + "): expected " + expected + ", got " + actual);
            }
        }
    }

    private static String describe(@Nullable Entity entity) {
        return entity == null ? "null" : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
    }

    private void mismatch(String detail) {
        mismatches++;
        if (firstMismatch == null) firstMismatch = detail;
        // Per query kind, so a compatibility run can tell which subsystem (and therefore which mod) differs.
        String kind = detail.indexOf('(') > 0 ? detail.substring(0, detail.indexOf('(')) : detail;
        if (kind.startsWith("pack")) kind = "pack";
        mismatchKinds.merge(kind, 1L, Long::sum);
        firstByKind.putIfAbsent(kind, detail);
    }
}
