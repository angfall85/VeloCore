package dev.velocore.mixin;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import org.apache.commons.lang3.mutable.MutableDouble;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Every block below the terrain density limit looks for the three nearest of 12 aquifer centres. The 12 centres depend
 * only on the 16x12x16 aquifer cell, so they are unpacked once per cell and not once per block. Centres and fluid levels
 * are pure functions of the position, so remembering them changes no result. One aquifer belongs to one NoiseChunk,
 * which one generation step uses at a time (the vanilla location cache relies on the same).
 */
// Below the default priority: the aquiferScratch module and other mods still inject into the overwritten method.
@Mixin(targets = "net.minecraft.world.level.levelgen.Aquifer$NoiseBasedAquifer", priority = 500)
abstract class AquiferSearchMixin {
    @Unique private static final int VELOCORE$CENTRES = 12;

    @Shadow @Final private static double FLOWING_UPDATE_SIMULARITY;
    @Shadow @Final private PositionalRandomFactory positionalRandomFactory;
    @Shadow @Final protected long[] aquiferLocationCache;
    @Shadow @Final private Aquifer.FluidPicker globalFluidPicker;
    @Shadow protected boolean shouldScheduleFluidUpdate;

    @Unique private boolean velocore$cellReady;
    @Unique private int velocore$cellX;
    @Unique private int velocore$cellY;
    @Unique private int velocore$cellZ;
    /** Packed centres, their x, y, z coordinates and, once needed, their fluid. */
    @Unique private final long[] velocore$packed = new long[VELOCORE$CENTRES];
    @Unique private final int[] velocore$centres = new int[VELOCORE$CENTRES * 3];
    @Unique private final Aquifer.FluidStatus[] velocore$fluids = new Aquifer.FluidStatus[VELOCORE$CENTRES];

    @Shadow protected abstract int getIndex(int x, int y, int z);
    @Shadow private Aquifer.FluidStatus getAquiferStatus(long packed) { throw new AssertionError(); }
    @Shadow private double calculatePressure(DensityFunction.FunctionContext context, MutableDouble barrier,
                                             Aquifer.FluidStatus first, Aquifer.FluidStatus second) { throw new AssertionError(); }
    @Shadow protected static double similarity(int first, int second) { throw new AssertionError(); }

    /**
     * @author Angfall
     * @reason The same search order, ties and decisions as vanilla; the centres are read from the current cell.
     */
    @Overwrite
    public BlockState computeSubstance(DensityFunction.FunctionContext context, double density) {
        if (density > 0.0) {
            this.shouldScheduleFluidUpdate = false;
            return null;
        }
        int x = context.blockX();
        int y = context.blockY();
        int z = context.blockZ();
        if (this.globalFluidPicker.computeFluid(x, y, z).at(y).is(Blocks.LAVA)) {
            this.shouldScheduleFluidUpdate = false;
            return Blocks.LAVA.defaultBlockState();
        }
        int cellX = Math.floorDiv(x - 5, 16);
        int cellY = Math.floorDiv(y + 1, 12);
        int cellZ = Math.floorDiv(z - 5, 16);
        if (!this.velocore$cellReady || cellY != this.velocore$cellY || cellX != this.velocore$cellX || cellZ != this.velocore$cellZ) {
            this.velocore$enterCell(cellX, cellY, cellZ);
        }

        int[] centres = this.velocore$centres;
        int nearest = 0, second = 0, third = 0;
        int nearestDistance = Integer.MAX_VALUE, secondDistance = Integer.MAX_VALUE, thirdDistance = Integer.MAX_VALUE;
        for (int i = 0; i < VELOCORE$CENTRES; i++) {
            int dx = centres[i * 3] - x;
            int dy = centres[i * 3 + 1] - y;
            int dz = centres[i * 3 + 2] - z;
            int distance = dx * dx + dy * dy + dz * dz;
            // At equal distances the later centre comes first, as in vanilla.
            if (nearestDistance >= distance) {
                third = second;
                second = nearest;
                nearest = i;
                thirdDistance = secondDistance;
                secondDistance = nearestDistance;
                nearestDistance = distance;
            } else if (secondDistance >= distance) {
                third = second;
                second = i;
                thirdDistance = secondDistance;
                secondDistance = distance;
            } else if (thirdDistance >= distance) {
                third = i;
                thirdDistance = distance;
            }
        }

        Aquifer.FluidStatus nearestFluid = this.velocore$fluid(nearest);
        double edge = similarity(nearestDistance, secondDistance);
        BlockState state = nearestFluid.at(y);
        if (edge <= 0.0) {
            this.shouldScheduleFluidUpdate = edge >= FLOWING_UPDATE_SIMULARITY;
            return state;
        }
        if (state.is(Blocks.WATER) && this.globalFluidPicker.computeFluid(x, y - 1, z).at(y - 1).is(Blocks.LAVA)) {
            this.shouldScheduleFluidUpdate = true;
            return state;
        }
        MutableDouble barrier = new MutableDouble(Double.NaN);
        Aquifer.FluidStatus secondFluid = this.velocore$fluid(second);
        if (density + edge * this.calculatePressure(context, barrier, nearestFluid, secondFluid) > 0.0) {
            this.shouldScheduleFluidUpdate = false;
            return null;
        }
        Aquifer.FluidStatus thirdFluid = this.velocore$fluid(third);
        double nearestToThird = similarity(nearestDistance, thirdDistance);
        if (nearestToThird > 0.0
                && density + edge * nearestToThird * this.calculatePressure(context, barrier, nearestFluid, thirdFluid) > 0.0) {
            this.shouldScheduleFluidUpdate = false;
            return null;
        }
        double secondToThird = similarity(secondDistance, thirdDistance);
        if (secondToThird > 0.0
                && density + edge * secondToThird * this.calculatePressure(context, barrier, secondFluid, thirdFluid) > 0.0) {
            this.shouldScheduleFluidUpdate = false;
            return null;
        }
        this.shouldScheduleFluidUpdate = true;
        return state;
    }

    @Unique
    private Aquifer.FluidStatus velocore$fluid(int centre) {
        Aquifer.FluidStatus fluid = this.velocore$fluids[centre];
        if (fluid == null) this.velocore$fluids[centre] = fluid = this.getAquiferStatus(this.velocore$packed[centre]);
        return fluid;
    }

    /** Reads the 12 centres in the vanilla search order through the vanilla location cache. */
    @Unique
    private void velocore$enterCell(int cellX, int cellY, int cellZ) {
        this.velocore$cellReady = false;
        int i = 0;
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    int gridX = cellX + dx;
                    int gridY = cellY + dy;
                    int gridZ = cellZ + dz;
                    int index = this.getIndex(gridX, gridY, gridZ);
                    long packed = this.aquiferLocationCache[index];
                    if (packed == Long.MAX_VALUE) {
                        RandomSource random = this.positionalRandomFactory.at(gridX, gridY, gridZ);
                        packed = BlockPos.asLong(gridX * 16 + random.nextInt(10), gridY * 12 + random.nextInt(9), gridZ * 16 + random.nextInt(10));
                        this.aquiferLocationCache[index] = packed;
                    }
                    this.velocore$packed[i] = packed;
                    this.velocore$centres[i * 3] = BlockPos.getX(packed);
                    this.velocore$centres[i * 3 + 1] = BlockPos.getY(packed);
                    this.velocore$centres[i * 3 + 2] = BlockPos.getZ(packed);
                    i++;
                }
            }
        }
        Arrays.fill(this.velocore$fluids, null);
        this.velocore$cellX = cellX;
        this.velocore$cellY = cellY;
        this.velocore$cellZ = cellZ;
        this.velocore$cellReady = true;
    }
}
