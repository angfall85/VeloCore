package dev.velocore.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Single render thread. Each slot holds only a vanilla position, never a level, chunk or mutable origin. */
public final class SectionPositions {
    // 32 x 32 x 32 slots (512 blocks vertically without Y collisions). Collisions replace one value and cannot grow the table.
    private final SectionPos[] entries = new SectionPos[32768];

    private static int slot(int x, int y, int z) {
        return ((x & 31) << 10) | ((z & 31) << 5) | (y & 31);
    }

    public SectionPos find(BlockPos origin) {
        int x = SectionPos.blockToSectionCoord(origin.getX());
        int y = SectionPos.blockToSectionCoord(origin.getY());
        int z = SectionPos.blockToSectionCoord(origin.getZ());
        SectionPos pos = entries[slot(x, y, z)];
        return pos != null && pos.x() == x && pos.y() == y && pos.z() == z ? pos : null;
    }

    public void remember(SectionPos pos) {
        if (pos != null && pos.getClass() == SectionPos.class) {
            entries[slot(pos.x(), pos.y(), pos.z())] = pos;
        }
    }
}
