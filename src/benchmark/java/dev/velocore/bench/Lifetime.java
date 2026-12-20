package dev.velocore.bench;

import com.sun.management.ThreadMXBean;
import io.netty.buffer.PooledByteBufAllocator;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** Only weak references to objects from a previous visit. No collection requests. */
final class Lifetime {
    private final Map<String, WeakReference<?>> watched = new LinkedHashMap<>();
    private final List<Map<String, Object>> history = new ArrayList<>();
    private final ThreadMXBean threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private long render, server, total, serverId, begin;

    void watch(int visit, Minecraft mc) {
        var integrated = mc.getSingleplayerServer();
        String prefix = visit + "/";
        watched.put(prefix + "clientLevel", new WeakReference<>(mc.level));
        watched.put(prefix + "serverLevel", new WeakReference<>(integrated.overworld()));
        watched.put(prefix + "server", new WeakReference<>(integrated));
        watched.put(prefix + "connection", new WeakReference<>(mc.getConnection()));
        watched.put(prefix + "chunks", new WeakReference<>(mc.level.getChunkSource()));
        watched.put(prefix + "player", new WeakReference<>(mc.player));
    }

    void mark(int visit, String phase) {
        var point = new LinkedHashMap<String, Object>();
        point.put("visit", visit);
        point.put("phase", phase);
        point.put("epochMs", System.currentTimeMillis());
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        point.put("used", heap.getUsed());
        point.put("committed", heap.getCommitted());
        for (var pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if (pool.getName().equals("direct")) {
                point.put("directBytes", pool.getMemoryUsed());
                point.put("directCount", pool.getCount());
            }
        }
        for (var pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getName().endsWith("Old Gen")) {
                point.put("oldUsed", pool.getUsage().getUsed());
                var after = pool.getCollectionUsage();
                point.put("lastOldCollectionUsed", after == null ? null : after.getUsed());
            }
        }
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            point.put(gc.getName(), gc.getCollectionCount());
        }
        // Read Netty's existing counters only once the first local channel has opened.
        if (visit > 1 || !phase.equals("opening")) {
            var metrics = PooledByteBufAllocator.DEFAULT.metric();
            point.put("nettyDirectBytes", metrics.usedDirectMemory());
            point.put("nettyChunkBytes", metrics.chunkSize());
            point.put("nettyThreadCaches", metrics.numThreadLocalCaches());
            point.put("nettyDirectArenas", metrics.numDirectArenas());
            long usedArenas = 0;
            long pooledBlocks = 0;
            long occupiedBytes = 0;
            for (var arena : metrics.directArenas()) {
                if (arena.numActiveBytes() != 0) usedArenas++;
                for (var list : arena.chunkLists()) {
                    for (var block : list) {
                        pooledBlocks++;
                        occupiedBytes += block.chunkSize() - block.freeBytes();
                    }
                }
            }
            point.put("nettyUsedArenas", usedArenas);
            point.put("nettyPooledBlocks", pooledBlocks);
            point.put("nettyOccupiedBytes", occupiedBytes);
        }
        point.put("stillReachableOrPending", watched.entrySet().stream()
                .filter(e -> !e.getValue().refersTo(null)).map(Map.Entry::getKey).toList());
        history.add(point);
    }

    private int gcRounds;
    private long lastGc;

    /** True if an object of a closed world is still reachable (valid after {@link #collectStep} returned true). */
    boolean retained() {
        return watched.values().stream().anyMatch(ref -> !ref.refersTo(null));
    }

    /**
     * Only after the last visit, outside every measured window. Called once per frame while the title screen keeps
     * rendering, so references that the game and other mods release on the next frames are released as in real play:
     * an explicit collection every 250 ms, at most 40 (10 s). Returns true when every watched object is unreachable
     * or the rounds are used up; the result is then recorded.
     */
    boolean collectStep(int visit) {
        boolean cleared = watched.values().stream().allMatch(ref -> ref.refersTo(null));
        if (cleared || gcRounds >= 40) {
            mark(visit, "forcedGc");
            history.getLast().put("forcedGcRounds", gcRounds);
            return true;
        }
        long now = System.nanoTime();
        if (now - lastGc >= 250_000_000L) {
            System.gc();
            gcRounds++;
            lastGc = now;
        }
        return false;
    }

    void begin(Minecraft mc) {
        begin = System.currentTimeMillis();
        if (enabled()) {
            serverId = mc.getSingleplayerServer().getRunningThread().threadId();
            total = threads.getTotalThreadAllocatedBytes();
            render = threads.getCurrentThreadAllocatedBytes();
            server = threads.getThreadAllocatedBytes(serverId);
        }
    }

    private boolean enabled() {
        return threads != null && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled();
    }

    private static Long delta(long start, long end) {
        return start < 0 || end < start ? null : end - start;
    }

    Map<String, Object> end() {
        long stop = System.currentTimeMillis();
        var data = new LinkedHashMap<String, Object>();
        data.put("startEpochMs", begin);
        data.put("endEpochMs", stop);
        data.put("renderAllocatedBytes", enabled() ? delta(render, threads.getCurrentThreadAllocatedBytes()) : null);
        data.put("serverAllocatedBytes", enabled() ? delta(server, threads.getThreadAllocatedBytes(serverId)) : null);
        data.put("totalAllocatedBytes", enabled() ? delta(total, threads.getTotalThreadAllocatedBytes()) : null);
        return data;
    }

    List<Map<String, Object>> history() { return history; }
}
