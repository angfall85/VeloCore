import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** JDK-only, offline JFR reader. Arguments after the file are start/end epoch-millisecond pairs. */
public final class AllocationReport {
    private record Key(String phase, String thread, String type, String stack) {}
    private static class Count { long samples, weight; }

    public static void main(String[] args) throws Exception {
        if (args.length % 2 != 1) throw new IllegalArgumentException("file.jfr [startMs endMs]...");
        long[] limits = Arrays.stream(args).skip(1).mapToLong(Long::parseLong).toArray();
        Map<Key, Count> rows = new HashMap<>();
        try (var input = new RecordingFile(Path.of(args[0]))) {
            while (input.hasMoreEvents()) {
                var e = input.readEvent();
                long time = e.getStartTime().toEpochMilli();
                String phase = "startup";
                for (int i = 0; i < limits.length; i += 2) {
                    if (time < limits[i]) break;
                    phase = (time < limits[i + 1] ? "window" : "after") + (i / 2 + 1);
                }
                switch (e.getEventType().getName()) {
                    case "jdk.GCHeapSummary" -> System.err.println(time + "," + phase + ","
                            + e.getLong("gcId") + "," + e.getString("when") + "," + e.getLong("heapUsed"));
                    case "jdk.GarbageCollection" -> System.err.println(time + "," + phase + ","
                            + e.getLong("gcId") + "," + e.getString("name") + "," + e.getString("cause"));
                    case "jdk.ObjectAllocationSample" -> {
                        var stack = new StringJoiner(" > ");
                        if (e.getStackTrace() != null) {
                            int n = 0;
                            for (var f : e.getStackTrace().getFrames()) {
                                var method = f.getMethod();
                                var type = method.getType().getName();
                                if (type.startsWith("java.") || type.startsWith("jdk.") || type.contains("$$Lambda")) continue;
                                stack.add(type.substring(type.lastIndexOf('.') + 1) + "." + method.getName() + ":" + f.getLineNumber());
                                if (++n == 5) break;
                            }
                        }
                        String thread = e.getThread() == null ? "other" : e.getThread().getJavaName();
                        if (!"Render thread".equals(thread) && !"Server thread".equals(thread)) thread = "other";
                        var key = new Key(phase, thread, e.getClass("objectClass").getName(), stack.toString());
                        Count count = rows.computeIfAbsent(key, ignored -> new Count());
                        count.samples++;
                        count.weight += e.getLong("weight");
                    }
                }
            }
        }
        System.out.println("phase,thread,type,stack,samples,estimatedBytes");
        rows.entrySet().stream().sorted(Comparator.comparingLong(entry -> -entry.getValue().weight))
                .forEach(entry -> {
                    var k = entry.getKey();
                    var c = entry.getValue();
                    System.out.println(k.phase + "," + k.thread + "," + k.type + "," + k.stack + "," + c.samples + "," + c.weight);
                });
    }
}
