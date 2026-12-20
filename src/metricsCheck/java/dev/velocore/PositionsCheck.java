package dev.velocore;

import dev.velocore.client.SectionPositions;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

public final class PositionsCheck {
    private static void verify(SectionPositions table, BlockPos origin) {
        var expected = SectionPos.of(origin);
        var hit = table.find(origin);
        if (hit != null && !hit.equals(expected)) throw new AssertionError("Alias " + origin);
        table.remember(expected);
        if (table.find(origin) != expected) throw new AssertionError("Miss " + origin);
    }

    public static void main(String[] args) {
        var cache = new SectionPositions();
        var origin = new BlockPos.MutableBlockPos();
        cache.remember(null);

        // Full 32-section vertical column (512 blocks, covering Overworld -64..319 and taller modded dimensions) must not collide.
        for (int baseX : new int[]{-30_000_000, -513, -16, 0, 511, 30_000_000}) {
            var expectedColumn = new SectionPos[32];
            for (int sy = -16; sy < 16; sy++) {
                origin.set(baseX, sy * 16, -baseX);
                expectedColumn[sy + 16] = SectionPos.of(origin);
                cache.remember(expectedColumn[sy + 16]);
            }
            for (int sy = -16; sy < 16; sy++) {
                // Check both start and end block offsets inside each section, including negative coordinates.
                for (int dy : new int[]{0, 15}) {
                    origin.set(baseX, sy * 16 + dy, -baseX);
                    if (cache.find(origin) != expectedColumn[sy + 16]) {
                        throw new AssertionError("Unexpected vertical eviction at " + origin);
                    }
                }
            }
        }

        // Negative coordinates, modded non-standard heights (up to datapack limits -2032..2031 and beyond), and exact 512-block wrap collisions.
        for (int x : new int[]{-30_000_000, -513, -512, -17, -16, -1, 0, 1, 15, 16, 511, 512, 30_000_000}) {
            for (int y : new int[]{-32768, -4096, -2048, -2032, -513, -512, -64, -17, -16, -1, 0, 15, 16, 255, 319, 511, 512, 2031, 2047, 4095, 32767}) {
                verify(cache, origin.set(x, y, -x));
                // Offsets of 128, 256, 384 blocks vertically must not collide in the same (x, z) column.
                for (int dy : new int[]{128, 256, 384}) {
                    verify(cache, origin.set(x, y + dy, -x));
                    if (cache.find(origin.set(x, y, -x)) == null) {
                        throw new AssertionError("Unexpected Y collision at dy=" + dy + " for " + origin);
                    }
                }
                // Exact 512-block (32-section) offset collides cleanly without aliasing.
                verify(cache, origin.set(x, y + 512, -x));
                if (cache.find(origin.set(x, y, -x)) != null) throw new AssertionError("Expected Y wrap eviction");
                verify(cache, origin.set(x, y, -x));
                verify(cache, origin.set(x + 512, y, -x - 512));
                if (cache.find(origin.set(x, y, -x)) != null) throw new AssertionError("Expected XZ wrap eviction");
            }
        }

        // Extreme int boundaries (arithmetic right shift edge cases) and mutable BlockPos safety.
        for (int extreme : new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE + 15, -1, 0, Integer.MAX_VALUE - 15, Integer.MAX_VALUE}) {
            verify(cache, origin.set(extreme, extreme, extreme));
        }

        var rng = new Random(2101202601L);
        for (int i = 0; i < 100_000; i++) {
            verify(cache, origin.set(rng.nextInt(), rng.nextInt(), rng.nextInt()));
        }
        System.out.println("VeloCore position checks passed (negative, modded heights, collisions, random)");
    }
}
