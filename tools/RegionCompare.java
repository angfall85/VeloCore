import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Compares the saved chunks of two worlds block by block (Anvil region files, no Minecraft classes needed).
 * Every section is decoded to its 4096 block states and 64 biomes, so palette order does not matter.
 * Usage: java tools/RegionCompare.java worldA/region worldB/region [statusFilter [sameNeighbours]]
 * sameNeighbours: only chunks whose 8 neighbours are decorated (features or later) at the same places in both worlds,
 * because the decoration of a chunk also writes into its neighbours.
 * Prints chunk counts, equal and different chunks, differing blocks and the most frequent block differences.
 * Exit code 0 always; the caller judges the numbers.
 */
public final class RegionCompare {
    private record Chunk(String status, Map<Integer, String[]> blocks, Map<Integer, String[]> biomes, List<String> blockEntities) {}

    public static void main(String[] args) throws IOException {
        Path a = Path.of(args[0]);
        Path b = Path.of(args[1]);
        String statusFilter = args.length > 2 ? args[2] : null;
        boolean sameNeighbours = args.length > 3 && args[3].equals("sameNeighbours");
        java.util.Set<Long> decoratedA = sameNeighbours ? decorated(a) : java.util.Set.of();
        java.util.Set<Long> decoratedB = sameNeighbours ? decorated(b) : java.util.Set.of();
        Map<Long, Chunk> chunksA = new HashMap<>();
        Map<Long, Chunk> chunksB = new HashMap<>();
        long totalA = 0;
        long totalB = 0;
        long both = 0;
        long equal = 0;
        long blockDiffChunks = 0;
        long biomeDiffChunks = 0;
        long statusDiff = 0;
        long beDiffChunks = 0;
        long differingBlocks = 0;
        long comparedBlocks = 0;
        Map<String, Long> pairs = new HashMap<>();
        Map<String, Long> statuses = new TreeMap<>();
        List<String> examples = new ArrayList<>();
        try (var files = Files.list(a)) {
            for (Path fa : files.filter(p -> p.toString().endsWith(".mca")).sorted().toList()) {
                Path fb = b.resolve(fa.getFileName());
                chunksA.clear();
                chunksB.clear();
                read(fa, chunksA);
                if (Files.isRegularFile(fb)) read(fb, chunksB);
                totalA += chunksA.size();
                totalB += chunksB.size();
                for (var e : chunksA.entrySet()) {
                    Chunk ca = e.getValue();
                    Chunk cb = chunksB.get(e.getKey());
                    statuses.merge(ca.status(), 1L, Long::sum);
                    if (cb == null) continue;
                    if (statusFilter != null && !(statusFilter.equals(ca.status()) && statusFilter.equals(cb.status()))) continue;
                    if (sameNeighbours && !sameNeighbours(e.getKey(), decoratedA, decoratedB)) continue;
                    both++;
                    boolean same = true;
                    if (!ca.status().equals(cb.status())) { statusDiff++; same = false; }
                    long diff = 0;
                    for (var s : ca.blocks().entrySet()) {
                        String[] x = s.getValue();
                        String[] y = cb.blocks().get(s.getKey());
                        for (int i = 0; i < 4096; i++) {
                            String yi = y == null ? "minecraft:air" : y[i];
                            comparedBlocks++;
                            if (!x[i].equals(yi)) {
                                diff++;
                                pairs.merge(x[i] + " -> " + yi, 1L, Long::sum);
                            }
                        }
                    }
                    for (var s : cb.blocks().entrySet()) {
                        if (ca.blocks().containsKey(s.getKey())) continue;
                        for (String yi : s.getValue()) {
                            comparedBlocks++;
                            if (!yi.equals("minecraft:air")) { diff++; pairs.merge("minecraft:air -> " + yi, 1L, Long::sum); }
                        }
                    }
                    if (diff > 0) {
                        blockDiffChunks++;
                        differingBlocks += diff;
                        same = false;
                        if (examples.size() < 20) examples.add("chunk " + (int) (e.getKey() >> 32) + "," + (int) (long) e.getKey() + ": " + diff + " blocks");
                    }
                    if (!sameArrays(ca.biomes(), cb.biomes())) {
                        biomeDiffChunks++;
                        same = false;
                        int cx = (int) (e.getKey() >> 32);
                        int cz = (int) (long) e.getKey();
                        for (var s : ca.biomes().entrySet()) {
                            String[] x = s.getValue();
                            String[] y = cb.biomes().get(s.getKey());
                            for (int i = 0; y != null && i < 64; i++) {
                                if (!x[i].equals(y[i])) {
                                    // Biome index i = (y * 4 + z) * 4 + x in quart coordinates of the section.
                                    int qx = cx * 4 + (i & 3), qz = cz * 4 + ((i >> 2) & 3), qy = s.getKey() * 4 + (i >> 4);
                                    examples.add("biome at block " + qx * 4 + "," + qy * 4 + "," + qz * 4 + " (quart " + qx + "," + qy + "," + qz
                                            + "): " + x[i] + " vs " + y[i]);
                                }
                            }
                        }
                    }
                    if (!ca.blockEntities().equals(cb.blockEntities())) { beDiffChunks++; same = false; }
                    if (same) equal++;
                }
            }
        }
        System.out.println("chunksA=" + totalA + " chunksB=" + totalB + " compared=" + both + " equal=" + equal);
        System.out.println("statusDiff=" + statusDiff + " blockDiffChunks=" + blockDiffChunks + " biomeDiffChunks=" + biomeDiffChunks
                + " blockEntityDiffChunks=" + beDiffChunks);
        System.out.println("differingBlocks=" + differingBlocks + " of " + comparedBlocks
                + String.format(java.util.Locale.ROOT, " (%.6f%%)", comparedBlocks == 0 ? 0.0 : 100.0 * differingBlocks / comparedBlocks));
        System.out.println("statusesA=" + statuses);
        pairs.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(15)
                .forEach(p -> System.out.println("  " + p.getValue() + "  " + p.getKey()));
        examples.forEach(x -> System.out.println("  " + x));
    }

    private static java.util.Set<Long> decorated(Path dir) throws IOException {
        java.util.Set<String> before = java.util.Set.of("minecraft:empty", "minecraft:structure_starts", "minecraft:structure_references",
                "minecraft:biomes", "minecraft:noise", "minecraft:surface", "minecraft:carvers");
        java.util.Set<Long> out = new java.util.HashSet<>();
        try (var files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".mca")).toList()) {
                Map<Long, Chunk> chunks = new HashMap<>();
                read(f, chunks);
                chunks.forEach((k, c) -> { if (!before.contains(c.status())) out.add(k); });
            }
        }
        return out;
    }

    private static boolean sameNeighbours(long key, java.util.Set<Long> a, java.util.Set<Long> b) {
        int x = (int) (key >> 32);
        int z = (int) key;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long k = ((long) (x + dx) << 32) | ((z + dz) & 0xFFFFFFFFL);
                if (a.contains(k) != b.contains(k)) return false;
            }
        }
        return true;
    }

    private static boolean sameArrays(Map<Integer, String[]> x, Map<Integer, String[]> y) {
        if (!x.keySet().equals(y.keySet())) return false;
        for (var e : x.entrySet()) {
            if (!java.util.Arrays.equals(e.getValue(), y.get(e.getKey()))) return false;
        }
        return true;
    }

    private static void read(Path file, Map<Long, Chunk> out) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
            if (raf.length() < 8192) return;
            byte[] header = new byte[4096];
            raf.readFully(header);
            for (int i = 0; i < 1024; i++) {
                int offset = ((header[i * 4] & 0xFF) << 16) | ((header[i * 4 + 1] & 0xFF) << 8) | (header[i * 4 + 2] & 0xFF);
                if (offset == 0) continue;
                raf.seek(offset * 4096L);
                int length = raf.readInt();
                int compression = raf.readUnsignedByte();
                if ((compression & 0x80) != 0) throw new IOException("external chunk (.mcc) not supported in " + file);
                byte[] data = new byte[length - 1];
                raf.readFully(data);
                InputStream in = switch (compression) {
                    case 1 -> new GZIPInputStream(new ByteArrayInputStream(data));
                    case 2 -> new InflaterInputStream(new ByteArrayInputStream(data));
                    case 3 -> new ByteArrayInputStream(data);
                    default -> throw new IOException("compression " + compression + " in " + file);
                };
                @SuppressWarnings("unchecked")
                Map<String, Object> root = (Map<String, Object>) readNamed(new DataInputStream(in));
                int x = ((Number) root.get("xPos")).intValue();
                int z = ((Number) root.get("zPos")).intValue();
                out.put(((long) x << 32) | (z & 0xFFFFFFFFL), decode(root));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Chunk decode(Map<String, Object> root) {
        Map<Integer, String[]> blocks = new TreeMap<>();
        Map<Integer, String[]> biomes = new TreeMap<>();
        for (Object o : (List<Object>) root.getOrDefault("sections", List.of())) {
            Map<String, Object> section = (Map<String, Object>) o;
            int y = ((Number) section.get("Y")).intValue();
            Map<String, Object> states = (Map<String, Object>) section.get("block_states");
            if (states != null) {
                List<Object> palette = (List<Object>) states.get("palette");
                String[] names = new String[palette.size()];
                for (int i = 0; i < names.length; i++) names[i] = stateName((Map<String, Object>) palette.get(i));
                String[] arr = unpack(names, (long[]) states.get("data"), 4096, 4);
                boolean allAir = true;
                for (String s : arr) if (!s.equals("minecraft:air")) { allAir = false; break; }
                if (!allAir) blocks.put(y, arr);
            }
            Map<String, Object> bio = (Map<String, Object>) section.get("biomes");
            if (bio != null) {
                List<Object> palette = (List<Object>) bio.get("palette");
                String[] names = palette.stream().map(Object::toString).toArray(String[]::new);
                biomes.put(y, unpack(names, (long[]) bio.get("data"), 64, 0));
            }
        }
        List<String> blockEntities = new ArrayList<>();
        for (Object o : (List<Object>) root.getOrDefault("block_entities", List.of())) {
            Map<String, Object> be = (Map<String, Object>) o;
            blockEntities.add(be.get("id") + "@" + be.get("x") + "," + be.get("y") + "," + be.get("z"));
        }
        blockEntities.sort(null);
        return new Chunk(String.valueOf(root.get("Status")), blocks, biomes, blockEntities);
    }

    private static String stateName(Map<String, Object> state) {
        Object props = state.get("Properties");
        if (props == null) return state.get("Name").toString();
        return state.get("Name") + new TreeMap<>((Map<?, ?>) props).toString();
    }

    /** Values do not span longs (format since 1.16). */
    private static String[] unpack(String[] palette, long[] data, int count, int minBits) {
        String[] out = new String[count];
        if (palette.length == 1 || data == null) {
            java.util.Arrays.fill(out, palette[0]);
            return out;
        }
        int bits = Math.max(minBits, 32 - Integer.numberOfLeadingZeros(palette.length - 1));
        int perLong = 64 / bits;
        long mask = (1L << bits) - 1;
        for (int i = 0; i < count; i++) {
            long word = data[i / perLong];
            int index = (int) ((word >>> ((i % perLong) * bits)) & mask);
            out[i] = palette[index];
        }
        return out;
    }

    private static Object readNamed(DataInputStream in) throws IOException {
        int type = in.readUnsignedByte();
        in.readUTF();
        return payload(in, type);
    }

    private static Object payload(DataInputStream in, int type) throws IOException {
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> { byte[] b = new byte[in.readInt()]; in.readFully(b); yield b; }
            case 8 -> in.readUTF();
            case 9 -> {
                int t = in.readUnsignedByte();
                int n = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, n));
                for (int i = 0; i < n; i++) list.add(payload(in, t));
                yield list;
            }
            case 10 -> {
                Map<String, Object> map = new LinkedHashMap<>();
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) break;
                    String name = in.readUTF();
                    map.put(name, payload(in, t));
                }
                yield map;
            }
            case 11 -> { int[] a = new int[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readInt(); yield a; }
            case 12 -> { long[] a = new long[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readLong(); yield a; }
            default -> throw new IOException("NBT tag " + type);
        };
    }
}
