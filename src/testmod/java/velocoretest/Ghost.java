package velocoretest;

import com.google.common.collect.Iterables;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One solid but invisible block, far away from everything the benchmark scenarios and probes touch. */
public final class Ghost {
    public static final BlockPos POS = new BlockPos(1000, 250, 1000);
    private static final AABB BOX = new AABB(POS);
    private static final VoxelShape SHAPE = Shapes.create(BOX);

    private Ghost() {}

    public static Iterable<VoxelShape> append(Iterable<VoxelShape> shapes, AABB box) {
        return box.intersects(BOX) ? Iterables.concat(shapes, List.of(SHAPE)) : shapes;
    }
}
