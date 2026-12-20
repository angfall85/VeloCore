package dev.velocore;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.function.LongSupplier;

public final class MemoryProbe {
    public record Point(double elapsedMs, long heapUsedBytes, long heapCommittedBytes, Long heapMaxBytes,
                        Long workingSetBytes, Long systemUsedBytes, Long systemTotalBytes) {}
    public record Gc(Long collections, Long collectionMs) {
        public Gc since(Gc baseline) {
            return new Gc(delta(collections, baseline.collections), delta(collectionMs, baseline.collectionMs));
        }
        private static Long delta(Long end, Long start) {
            return end == null || start == null || end < start ? null : end - start;
        }
    }

    private final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
    private final LongSupplier workingSet = workingSetReader();

    public Point sample(long elapsedNs) {
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        Long used = null;
        Long total = null;
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
                long capacity = os.getTotalMemorySize();
                long free = os.getFreeMemorySize();
                if (capacity > 0 && free >= 0 && free <= capacity) {
                    total = capacity;
                    used = capacity - free;
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A missing counter must not invalidate the heap samples.
        }
        long rss = workingSet.getAsLong();
        return new Point(elapsedNs / 1e6, heap.getUsed(), heap.getCommitted(),
                heap.getMax() < 0 ? null : heap.getMax(), rss > 0 ? rss : null, used, total);
    }

    public Gc gc() {
        long count = 0;
        long ms = 0;
        boolean hasCount = !collectors.isEmpty();
        boolean hasTime = hasCount;
        for (var gc : collectors) {
            long n = gc.getCollectionCount();
            long time = gc.getCollectionTime();
            hasCount &= n >= 0;
            hasTime &= time >= 0;
            count += n;
            ms += time;
        }
        return new Gc(hasCount ? count : null, hasTime ? ms : null);
    }

    // The game already ships JNA. Read only this process, using the Win64 PROCESS_MEMORY_COUNTERS layout.
    private static LongSupplier workingSetReader() {
        if (System.getProperty("os.name", "").startsWith("Windows") && "64".equals(System.getProperty("sun.arch.data.model"))) {
            try {
                Function read = NativeLibrary.getInstance("kernel32").getFunction("K32GetProcessMemoryInfo");
                return () -> {
                    try (var counters = new Memory(72)) {
                        counters.setInt(0, 72);
                        int ok = read.invokeInt(new Object[]{Pointer.createConstant(-1L), counters, 72});
                        return ok != 0 ? counters.getLong(16) : -1;
                    } catch (RuntimeException | LinkageError ignored) {
                        return -1;
                    }
                };
            } catch (RuntimeException | LinkageError ignored) {
                // No native support. Never substitute heap or virtual memory for the working set.
            }
        }
        return () -> -1;
    }
}
