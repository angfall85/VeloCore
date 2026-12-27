import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import jdk.jfr.consumer.*;

/**
 * Where world generation allocates and spends CPU time: samples of the generation workers inside the measured phases of
 * GenBenchmark. Usage: java tools/stage12/GenProfile.java runDirectory phase[,phase] [top]   (phase: surface, full, load)
 * -Dthreads=<prefix> selects other threads (empty = all).
 * A fourth argument (Class.method) prints who calls that method instead, as chains of six game frames.
 * "site" is the first game or library frame outside java.*, with the allocated type; "inclusive" counts every game method
 * on the stack once.
 */
public final class GenProfile {
    private static String name(RecordedFrame f) {
        String t = f.getMethod().getType().getName();
        return t.substring(t.lastIndexOf('.') + 1) + "." + f.getMethod().getName();
    }

    private static boolean java(RecordedFrame f) {
        String t = f.getMethod().getType().getName();
        return t.startsWith("java.") || t.startsWith("jdk.") || t.startsWith("sun.");
    }

    private static boolean game(RecordedFrame f) {
        String t = f.getMethod().getType().getName();
        return t.startsWith("net.minecraft") || t.startsWith("com.mojang") || t.startsWith("net.neoforged") || t.startsWith("dev.velocore");
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        Set<String> phases = Set.of(args[1].split(","));
        int top = args.length > 2 ? Integer.parseInt(args[2]) : 25;
        List<long[]> windows = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\\s*\"phase\"\\s*:\\s*\"(\\w+)\"(.*?)\"endEpochMs\"\\s*:\\s*(\\d+)", Pattern.DOTALL).matcher(Files.readString(dir.resolve("gen.json")));
        while (m.find()) {
            Matcher s = Pattern.compile("\"startEpochMs\"\\s*:\\s*(\\d+)").matcher(m.group(2));
            boolean measured = Pattern.compile("\"measured\"\\s*:\\s*true").matcher(m.group(2)).find();
            if (measured && phases.contains(m.group(1)) && s.find()) windows.add(new long[] {Long.parseLong(s.group(1)), Long.parseLong(m.group(3))});
        }
        Map<String, Long> site = new HashMap<>(), allocIncl = new HashMap<>(), cpuSelf = new HashMap<>(), cpuIncl = new HashMap<>();
        String callee = args.length > 3 ? args[3] : null;
        Map<String, Long> chains = new HashMap<>();
        long bytes = 0, cpu = 0;
        try (var in = new RecordingFile(dir.resolve("gen.jfr"))) {
            while (in.hasMoreEvents()) {
                RecordedEvent e = in.readEvent();
                boolean c = e.getEventType().getName().equals("jdk.ExecutionSample");
                if (!c && !e.getEventType().getName().equals("jdk.ObjectAllocationSample")) continue;
                RecordedThread t = c ? e.getThread("sampledThread") : e.getThread();
                if (t == null || t.getJavaName() == null || !t.getJavaName().startsWith(System.getProperty("threads", "Worker-Main")) || e.getStackTrace() == null) continue;
                long time = e.getStartTime().toEpochMilli();
                if (windows.stream().noneMatch(w -> time >= w[0] && time <= w[1])) continue;
                String first = null, firstGame = null;
                Set<String> seen = new LinkedHashSet<>();
                for (RecordedFrame f : e.getStackTrace().getFrames()) {
                    if (first == null && !java(f)) first = name(f) + ":" + f.getLineNumber();
                    if (!game(f)) continue;
                    if (firstGame == null) firstGame = name(f) + ":" + f.getLineNumber();
                    seen.add(name(f));
                }
                if (callee != null) {
                    List<String> names = new ArrayList<>();
                    for (RecordedFrame f : e.getStackTrace().getFrames()) if (game(f)) names.add(name(f) + ":" + f.getLineNumber());
                    for (int i = 0; i < names.size(); i++) {
                        if (!names.get(i).startsWith(callee + ":")) continue;
                        String chain = (c ? "cpu   " : "alloc ") + String.join(" < ", names.subList(i, Math.min(names.size(), i + 6)));
                        chains.merge(chain, c ? 1L : e.getLong("weight") >> 10, Long::sum);
                        break;
                    }
                }
                if (c) {                    cpu++;
                    cpuSelf.merge(String.valueOf(firstGame).replaceAll(":\\d+$", ""), 1L, Long::sum);
                    for (String s : seen) cpuIncl.merge(s, 1L, Long::sum);
                } else {
                    long w = e.getLong("weight");
                    bytes += w;
                    String type = e.getClass("objectClass").getName();
                    site.merge(type.substring(type.lastIndexOf('.') + 1) + "  <-  " + first + (first != null && first.equals(firstGame) ? "" : "  <-  " + firstGame), w, Long::sum);
                    for (String s : seen) allocIncl.merge(s, w, Long::sum);
                }
            }
        }
        System.out.println("phases " + phases + ", windows " + windows.size() + ", cpu samples " + cpu + ", sampled allocation " + (bytes >> 20) + " MiB");
        if (callee != null) {
            for (String kind : List.of("cpu", "alloc")) {
                Map<String, Long> part = new HashMap<>();
                chains.forEach((k, v) -> { if (k.startsWith(kind)) part.put(k.substring(6), v); });
                print(kind.equals("cpu") ? "CPU chains, samples" : "allocation chains, MiB", part, kind.equals("cpu") ? cpu : bytes >> 10, top, kind.equals("cpu") ? 1 : 1024);
            }
            return;
        }
        print("allocation sites, MiB", site, bytes, top, 1 << 20);
        print("allocation inclusive, MiB", allocIncl, bytes, top, 1 << 20);
        print("CPU self, samples", cpuSelf, cpu, top, 1);
        print("CPU inclusive, samples", cpuIncl, cpu, top, 1);
    }

    private static void print(String title, Map<String, Long> map, long total, int top, int unit) {
        System.out.println("-- " + title);
        map.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(top)
                .forEach(x -> System.out.printf(Locale.ROOT, "%8.1f %5.1f%%  %s%n", (double) x.getValue() / unit, 100.0 * x.getValue() / Math.max(1, total), x.getKey()));
    }
}
