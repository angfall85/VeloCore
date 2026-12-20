package dev.velocore;

import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One render-thread-owned window. The integrated server writes only to the tick buffer. */
public final class Meter {
    private static final long SECOND = 1_000_000_000L;
    private final MemoryProbe memory = new MemoryProbe();
    private final long[] frames = new long[131072];
    private final long[] ticks = new long[4096];
    private final List<MemoryProbe.Point> points = new ArrayList<>(64);
    private MemoryProbe.Gc initialGc;
    private long start, previous, nextSample;
    private int frameCount, tickCount;
    private long tickStart, firstTick, lastTick;
    private boolean running, tickOverflow;
    private boolean frameOverflow;

    public Meter() {
        memory.sample(0); // Initialize platform bindings before the measurement.
        NeoForge.EVENT_BUS.addListener(this::beforeTick);
        NeoForge.EVENT_BUS.addListener(this::afterTick);
    }

    public synchronized void start(long now) {
        points.clear();
        initialGc = memory.gc();
        points.add(memory.sample(0));
        frameCount = tickCount = 0;
        frameOverflow = tickOverflow = false;
        firstTick = lastTick = tickStart = 0;
        previous = start = now;
        nextSample = now + SECOND;
        running = true;
    }

    public void frame(long now) {
        if (frameCount < frames.length) frames[frameCount++] = now - previous;
        else frameOverflow = true;
        previous = now;
        if (now >= nextSample) {
            points.add(memory.sample(now - start));
            nextSample = now + SECOND;
        }
    }

    private synchronized void beforeTick(ServerTickEvent.Pre event) {
        if (running && !event.getServer().isDedicatedServer()) tickStart = System.nanoTime();
    }

    private synchronized void afterTick(ServerTickEvent.Post event) {
        if (!running || tickStart == 0) return;
        long end = System.nanoTime();
        if (tickCount == 0) firstTick = tickStart;
        lastTick = tickStart;
        if (tickCount < ticks.length) ticks[tickCount++] = end - tickStart;
        else tickOverflow = true;
        tickStart = 0;
    }

    public synchronized void cancel() {
        running = false;
        tickStart = 0;
    }

    public Map<String, Object> finish() {
        cancel();
        var gc = memory.gc().since(initialGc);
        long[] frameNs = Arrays.copyOf(frames, frameCount);
        long[] tickNs = Arrays.copyOf(ticks, tickCount);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("durationMs", (previous - start) / 1e6);
        report.put("frames", frameOverflow ? null : Stats.frames(frameNs));
        report.put("ticks", tickOverflow ? null : Stats.times(tickNs));
        report.put("tps", tickOverflow ? null : Stats.tps(tickCount, firstTick, lastTick));
        report.put("gc", gc);
        report.put("memory", List.copyOf(points));
        report.put("frameIntervalsNs", frameOverflow ? null : frameNs);
        report.put("tickDurationsNs", tickOverflow ? null : tickNs);
        report.put("overflow", frameOverflow || tickOverflow);
        return report;
    }

    public static void write(Path path, Object report) throws IOException {
        Files.createDirectories(path.getParent());
        try (var out = Files.newBufferedWriter(path, StandardOpenOption.CREATE_NEW)) {
            new GsonBuilder().serializeNulls().create().toJson(report, out);
        }
    }
}
