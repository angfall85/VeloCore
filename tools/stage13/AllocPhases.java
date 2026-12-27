import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * Splits a JFR recording into two-second slices, sorts them into slices with a low and a high allocation rate and shows
 * which allocation sites make the difference. Usage: java AllocPhases.java pregen.jfr [threshold MiB/s] [frames]
 */
public final class AllocPhases {
    private static final int SLICE_SECONDS = 2;

    public static void main(String[] args) throws Exception {
        double threshold = args.length > 1 ? Double.parseDouble(args[1]) : 1450;
        int depth = args.length > 2 ? Integer.parseInt(args[2]) : 2;
        TreeMap<Long, Map<String, Long>> slices = new TreeMap<>();
        TreeMap<Long, List<String>> deopts = new TreeMap<>();
        Instant start = null;
        try (RecordingFile file = new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                String type = event.getEventType().getName();
                boolean sample = type.equals("jdk.ObjectAllocationSample");
                if (!sample && !type.equals("jdk.Deoptimization")) continue;
                if (start == null) start = event.getStartTime();
                long slice = Math.floorDiv(event.getStartTime().getEpochSecond() - start.getEpochSecond(), (long) SLICE_SECONDS);
                if (sample) {
                    String site = event.getClass("objectClass").getName() + " @ " + frames(event, depth);
                    slices.computeIfAbsent(slice, k -> new HashMap<>()).merge(site, event.getLong("weight"), Long::sum);
                } else {
                    deopts.computeIfAbsent(slice, k -> new ArrayList<>()).add(event.getString("reason") + " " + frames(event, 1));
                }
            }
        }
        Map<String, Long> low = new HashMap<>();
        Map<String, Long> high = new HashMap<>();
        int lowCount = 0;
        int highCount = 0;
        StringBuilder line = new StringBuilder();
        for (Map.Entry<Long, Map<String, Long>> slice : slices.entrySet()) {
            double rate = slice.getValue().values().stream().mapToLong(Long::longValue).sum() / 1048576.0 / SLICE_SECONDS;
            boolean isHigh = rate > threshold;
            if (isHigh) highCount++; else lowCount++;
            slice.getValue().forEach((site, bytes) -> (isHigh ? high : low).merge(site, bytes, Long::sum));
            line.append(String.format("%d:%.0f%s ", slice.getKey() * SLICE_SECONDS, rate, isHigh ? "H" : ""));
        }
        System.out.println("MiB/s per slice (second:rate): " + line);
        System.out.println("low slices " + lowCount + ", high slices " + highCount);
        double lowSeconds = Math.max(1, lowCount * SLICE_SECONDS) * 1048576.0;
        double highSeconds = Math.max(1, highCount * SLICE_SECONDS) * 1048576.0;
        Map<String, Double> difference = new HashMap<>();
        high.forEach((site, bytes) -> difference.merge(site, bytes / highSeconds, Double::sum));
        low.forEach((site, bytes) -> difference.merge(site, -bytes / lowSeconds, Double::sum));
        System.out.println("difference high - low in MiB/s:");
        difference.entrySet().stream().sorted((a, b) -> Double.compare(Math.abs(b.getValue()), Math.abs(a.getValue()))).limit(16)
                .forEach(e -> System.out.printf("%8.1f  %s%n", e.getValue(), e.getKey()));
        System.out.println("deoptimizations per slice: " + deopts.entrySet().stream().map(e -> e.getKey() * SLICE_SECONDS + ":" + e.getValue().size()).toList());
    }

    private static String frames(RecordedEvent event, int depth) {
        if (event.getStackTrace() == null) return "?";
        StringBuilder text = new StringBuilder();
        List<RecordedFrame> frames = event.getStackTrace().getFrames();
        for (int i = 0; i < Math.min(depth, frames.size()); i++) {
            if (i > 0) text.append(" < ");
            RecordedFrame frame = frames.get(i);
            text.append(frame.getMethod().getType().getName().replaceAll(".*\\.", "")).append('.').append(frame.getMethod().getName());
        }
        return text.toString();
    }
}
