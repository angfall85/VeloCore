package dev.velocore;

import dev.velocore.tick.CollisionSupport;
import java.util.Random;
import net.minecraft.core.BlockPos;

public final class TickChecks {
    public static void main(String[] args) {
        var rng = new Random(2101202605L);
        int[] vals = new int[]{-30_000_000, -100, -1, 0, 1, 100, 30_000_000};
        for (int ax : vals) {
            for (int ay : new int[]{-64, 0, 64}) {
                for (int az : new int[]{-10, 0, 10}) {
                    BlockPos a = new BlockPos(ax, ay, az);
                    for (int bx : new int[]{ax - 1, ax, ax + 1}) {
                        for (int by : new int[]{ay - 1, ay, ay + 1}) {
                            for (int bz : new int[]{az - 1, az, az + 1}) {
                                BlockPos b = new BlockPos(bx, by, bz);
                                int expected = Integer.signum(a.compareTo(b));
                                int actual = Integer.signum(CollisionSupport.compareBlockPos(ax, ay, az, bx, by, bz));
                                if (expected != actual) {
                                    throw new AssertionError("compareBlockPos mismatch for " + a + " vs " + b);
                                }
                            }
                        }
                    }
                }
            }
        }
        for (int i = 0; i < 50_000; i++) {
            int ax = rng.nextInt(10000) - 5000;
            int ay = rng.nextInt(10000) - 5000;
            int az = rng.nextInt(10000) - 5000;
            int bx = rng.nextInt(10000) - 5000;
            int by = rng.nextInt(10000) - 5000;
            int bz = rng.nextInt(10000) - 5000;
            int expected = Integer.signum(new BlockPos(ax, ay, az).compareTo(new BlockPos(bx, by, bz)));
            int actual = Integer.signum(CollisionSupport.compareBlockPos(ax, ay, az, bx, by, bz));
            if (expected != actual) {
                throw new AssertionError("Random compareBlockPos mismatch");
            }
        }
        System.out.println("VeloCore tick checks passed (compareBlockPos ordering)");
    }
}
