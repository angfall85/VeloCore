package dev.velocore.mixin;

import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Terrain adjustment reaches at most 12 blocks beyond a structure piece or junction; everywhere else every vanilla
 * contribution is exactly 0.0. Blocks outside the box around all pieces and junctions therefore skip the loops over
 * them. One Beardifier belongs to one NoiseChunk, which one generation step uses at a time (vanilla shares its
 * iterators in the same way).
 */
// Below the default priority: other mods' injectors (YUNG's API adds to the returned value) may still target the method.
@Mixin(value = Beardifier.class, priority = 500)
abstract class BeardifierMixin {
    @Unique private static final int VELOCORE$REACH = 12;

    @Shadow @Final protected ObjectListIterator<Beardifier.Rigid> pieceIterator;
    @Shadow @Final protected ObjectListIterator<JigsawJunction> junctionIterator;

    /** Null until the first call. */
    @Unique private Beardifier.Rigid[] velocore$pieces;
    @Unique private JigsawJunction[] velocore$junctions;
    @Unique private int velocore$minX;
    @Unique private int velocore$minY;
    @Unique private int velocore$minZ;
    @Unique private int velocore$maxX;
    @Unique private int velocore$maxY;
    @Unique private int velocore$maxZ;

    @Shadow protected static double getBuryContribution(double x, double y, double z) { throw new AssertionError(); }
    @Shadow protected static double getBeardContribution(int x, int y, int z, int height) { throw new AssertionError(); }

    /**
     * @author Angfall
     * @reason The same contributions in the same order; blocks that no piece or junction can reach return 0.0 at once.
     */
    @Overwrite
    public double compute(DensityFunction.FunctionContext context) {
        if (this.velocore$pieces == null) this.velocore$prepare();
        int y = context.blockY();
        if (y < this.velocore$minY || y > this.velocore$maxY) return 0.0;
        int x = context.blockX();
        int z = context.blockZ();
        if (x < this.velocore$minX || x > this.velocore$maxX || z < this.velocore$minZ || z > this.velocore$maxZ) return 0.0;

        double sum = 0.0;
        for (Beardifier.Rigid piece : this.velocore$pieces) {
            BoundingBox box = piece.box();
            TerrainAdjustment adjustment = piece.terrainAdjustment();
            int dx = Math.max(0, Math.max(box.minX() - x, x - box.maxX()));
            int dz = Math.max(0, Math.max(box.minZ() - z, z - box.maxZ()));
            int ground = box.minY() + piece.groundLevelDelta();
            int height = y - ground;
            if (adjustment == TerrainAdjustment.BURY) {
                sum += getBuryContribution(dx, height / 2.0, dz);
            } else if (adjustment == TerrainAdjustment.BEARD_THIN) {
                sum += getBeardContribution(dx, height, dz, height) * 0.8;
            } else if (adjustment == TerrainAdjustment.BEARD_BOX) {
                sum += getBeardContribution(dx, Math.max(0, Math.max(ground - y, y - box.maxY())), dz, height) * 0.8;
            } else if (adjustment == TerrainAdjustment.ENCAPSULATE) {
                int dy = Math.max(0, Math.max(box.minY() - y, y - box.maxY()));
                sum += getBuryContribution(dx / 2.0, dy / 2.0, dz / 2.0) * 0.8;
            }
        }
        for (JigsawJunction junction : this.velocore$junctions) {
            int dy = y - junction.getSourceGroundY();
            sum += getBeardContribution(x - junction.getSourceX(), dy, z - junction.getSourceZ(), dy) * 0.4;
        }
        return sum;
    }

    @Unique
    private void velocore$prepare() {
        this.velocore$minX = this.velocore$minY = this.velocore$minZ = Integer.MAX_VALUE;
        this.velocore$maxX = this.velocore$maxY = this.velocore$maxZ = Integer.MIN_VALUE;
        List<JigsawJunction> junctions = new ArrayList<>();
        while (this.junctionIterator.hasNext()) {
            JigsawJunction junction = this.junctionIterator.next();
            junctions.add(junction);
            this.velocore$include(junction.getSourceX(), junction.getSourceGroundY(), junction.getSourceZ());
        }
        this.junctionIterator.back(Integer.MAX_VALUE);
        List<Beardifier.Rigid> pieces = new ArrayList<>();
        while (this.pieceIterator.hasNext()) {
            Beardifier.Rigid piece = this.pieceIterator.next();
            if (piece.terrainAdjustment() == TerrainAdjustment.NONE) continue;
            pieces.add(piece);
            BoundingBox box = piece.box();
            int ground = box.minY() + piece.groundLevelDelta();
            this.velocore$include(box.minX(), Math.min(box.minY(), ground), box.minZ());
            this.velocore$include(box.maxX(), Math.max(box.maxY(), ground), box.maxZ());
        }
        this.pieceIterator.back(Integer.MAX_VALUE);
        this.velocore$junctions = junctions.toArray(new JigsawJunction[0]);
        this.velocore$pieces = pieces.toArray(new Beardifier.Rigid[0]);
    }

    @Unique
    private void velocore$include(int x, int y, int z) {
        this.velocore$minX = Math.min(this.velocore$minX, x - VELOCORE$REACH);
        this.velocore$minY = Math.min(this.velocore$minY, y - VELOCORE$REACH);
        this.velocore$minZ = Math.min(this.velocore$minZ, z - VELOCORE$REACH);
        this.velocore$maxX = Math.max(this.velocore$maxX, x + VELOCORE$REACH);
        this.velocore$maxY = Math.max(this.velocore$maxY, y + VELOCORE$REACH);
        this.velocore$maxZ = Math.max(this.velocore$maxZ, z + VELOCORE$REACH);
    }
}