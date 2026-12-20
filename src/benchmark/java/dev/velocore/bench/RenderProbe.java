package dev.velocore.bench;

import com.sun.management.ThreadMXBean;
import dev.velocore.client.BiomeBlendSampler;
import java.lang.management.ManagementFactory;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;

/**
 * Stage 6 probes (development source set only).
 * <ul>
 *   <li>{@link #checkBlend}: compares vanilla {@link CubicSampler#gaussianSampleVec3} with {@link BiomeBlendSampler}
 *   on the real biomes of the loaded test world, for the vanilla sky and fog fetchers, bit for bit.</li>
 *   <li>Rebuild: {@code LevelRenderer.allChanged()} (the same as F3+A), then waits until the section queue is empty and
 *   records the time, frames and allocated bytes of the full mesh rebuild.</li>
 * </ul>
 */
final class RenderProbe {
    private static final long SECOND = 1_000_000_000L;
    private final ThreadMXBean threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private long start, lastBusy, maxFrameNs, previous, renderBytes, totalBytes, gcCount, gcMs;
    private int frames, idleFrames, busyFrames;

    Map<String, Object> checkBlend(Minecraft mc, long seed) {
        var level = mc.level;
        var biomes = level.getBiomeManager();
        var camera = mc.gameRenderer.getMainCamera().getPosition();
        int samples = 0, mismatches = 0;
        long vanillaFetches = 0, blendFetches = 0;
        var distinct = new IdentityHashMap<Object, Boolean>();
        float[] brightness = {0.0F, 0.37F, 1.0F};
        for (int dx = -144; dx <= 144; dx += 48) {
            for (int dz = -144; dz <= 144; dz += 48) {
                for (int dy = -32; dy <= 32; dy += 32) {
                    // same transform as ClientLevel.getSkyColor / FogRenderer.setupColor, with a fractional offset
                    Vec3 pos = camera.add(dx + 0.37, dy + 0.11, dz + 0.73).subtract(2.0, 2.0, 2.0).scale(0.25);
                    for (int f = -1; f < brightness.length; f++) {
                        final float b = f < 0 ? 0 : brightness[f];
                        CubicSampler.Vec3Fetcher fetcher = f < 0
                                ? (x, y, z) -> Vec3.fromRGB24(biomes.getNoiseBiomeAtQuart(x, y, z).value().getSkyColor())
                                : (x, y, z) -> level.effects().getBrightnessDependentFogColor(
                                        Vec3.fromRGB24(biomes.getNoiseBiomeAtQuart(x, y, z).value().getFogColor()), b);
                        long[] calls = new long[2];
                        Vec3 expected = CubicSampler.gaussianSampleVec3(pos, (x, y, z) -> { calls[0]++; return fetcher.fetch(x, y, z); });
                        Vec3 actual = BiomeBlendSampler.sample(pos, (x, y, z) -> { calls[1]++; return fetcher.fetch(x, y, z); },
                                (x, y, z) -> { var key = biomes.getNoiseBiomeAtQuart(x, y, z); distinct.put(key, Boolean.TRUE); return key; });
                        samples++;
                        vanillaFetches += calls[0];
                        blendFetches += calls[1];
                        if (Double.doubleToRawLongBits(expected.x) != Double.doubleToRawLongBits(actual.x)
                                || Double.doubleToRawLongBits(expected.y) != Double.doubleToRawLongBits(actual.y)
                                || Double.doubleToRawLongBits(expected.z) != Double.doubleToRawLongBits(actual.z)) {
                            mismatches++;
                        }
                    }
                }
            }
        }
        if (mismatches != 0) throw new IllegalStateException("Sky/fog blend differs from vanilla in " + mismatches + " samples");
        var wiring = new LinkedHashMap<String, Object>();
        if (allocationSupported()) {
            // Allocation per call proves whether the mixins are applied in this JVM (vanilla: hundreds of Vec3 per call).
            for (int warm = 0; warm < 2000; warm++) level.getSkyColor(camera, 0.5F);
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < 1000; i++) level.getSkyColor(camera, 0.5F);
            wiring.put("skyColorBytesPerCall", (threads.getCurrentThreadAllocatedBytes() - before) / 1000.0);
            var model = mc.getBlockRenderer().getBlockModel(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            wiring.put("stoneModel", model.getClass().getSimpleName());
            var random = net.minecraft.util.RandomSource.create(42L);
            var data = net.neoforged.neoforge.client.model.data.ModelData.EMPTY;
            for (int warm = 0; warm < 20000; warm++) model.getQuads(null, net.minecraft.core.Direction.UP, random, data, null);
            before = threads.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < 10000; i++) model.getQuads(null, net.minecraft.core.Direction.UP, random, data, null);
            wiring.put("stoneQuadsBytesPerCall", (threads.getCurrentThreadAllocatedBytes() - before) / 10000.0);
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("samples", samples);
        data.put("mismatches", mismatches);
        data.put("distinctBiomes", distinct.size());
        data.put("vanillaFetches", vanillaFetches);
        data.put("wiring", wiring);
        data.put("blendFetches", blendFetches);
        return data;
    }

    private boolean allocationSupported() {
        return threads != null && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled();
    }

    private long[] gc() {
        long count = 0, ms = 0;
        for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0, bean.getCollectionCount());
            ms += Math.max(0, bean.getCollectionTime());
        }
        return new long[]{count, ms};
    }

    void beginRebuild(Minecraft mc, long now) {
        frames = idleFrames = busyFrames = 0;
        maxFrameNs = 0;
        long[] g = gc();
        gcCount = g[0];
        gcMs = g[1];
        if (allocationSupported()) {
            renderBytes = threads.getCurrentThreadAllocatedBytes();
            totalBytes = threads.getTotalThreadAllocatedBytes();
        }
        mc.levelRenderer.allChanged();
        start = previous = lastBusy = System.nanoTime();
    }

    /** Returns true once the queue has stayed empty for 30 frames after at least one busy frame. */
    boolean rebuildFrame(Minecraft mc, long now) {
        frames++;
        maxFrameNs = Math.max(maxFrameNs, now - previous);
        previous = now;
        if (!mc.levelRenderer.hasRenderedAllSections()) {
            busyFrames++;
            idleFrames = 0;
            lastBusy = now;
        } else {
            idleFrames++;
        }
        if (now - start > 60 * SECOND || (busyFrames == 0 && now - start > 10 * SECOND)) {
            throw new IllegalStateException("Section rebuild did not finish, busy frames=" + busyFrames);
        }
        if (busyFrames == 0 || idleFrames < 30 || now - start < SECOND) return false;
        long[] g = gc();
        var data = new LinkedHashMap<String, Object>();
        data.put("rebuildMs", (lastBusy - start) / 1e6);
        data.put("busyFrames", busyFrames);
        data.put("busyFps", busyFrames * 1e9 / Math.max(1, lastBusy - start));
        data.put("maxFrameMs", maxFrameNs / 1e6);
        data.put("renderedSections", mc.levelRenderer.countRenderedSections());
        data.put("renderAllocatedBytes", allocationSupported() ? threads.getCurrentThreadAllocatedBytes() - renderBytes : null);
        data.put("totalAllocatedBytes", allocationSupported() ? threads.getTotalThreadAllocatedBytes() - totalBytes : null);
        data.put("gcCount", g[0] - gcCount);
        data.put("gcMs", g[1] - gcMs);
        result = data;
        return true;
    }

    private Map<String, Object> result;

    Map<String, Object> rebuildResult() {
        return result;
    }
}
