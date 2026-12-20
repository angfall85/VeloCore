import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds why objects are still reachable in an HPROF heap dump: the shortest reference chains from GC roots or static
 * fields to every instance of the given classes. Weak, soft and phantom references (Reference.referent) do not count.
 * Backward breadth-first search, one pass over the dump per level; nothing but the JDK is needed.
 * Usage: java tools/HeapPath.java dump.hprof class.Name[,other.Name] [maxPaths]
 */
public final class HeapPath {
    private record Field(String name, int type) {}
    private record ClassInfo(long superId, List<Field> fields) {}
    private record Link(long to, String via) {}

    private static int idSize;
    private static final Map<Long, String> strings = new HashMap<>();
    private static final Map<Long, String> classNames = new HashMap<>();
    private static final Map<Long, ClassInfo> classes = new HashMap<>();
    private static final Map<Long, int[]> refOffsets = new HashMap<>();
    private static final Map<Long, List<String>> staticHolders = new HashMap<>();
    private static final Map<Long, String> roots = new HashMap<>();
    private static final Map<Long, Long> objectClass = new HashMap<>();
    private static final Set<Long> referenceClasses = new HashSet<>();

    public static void main(String[] args) throws IOException {
        String dump = args[0];
        Set<String> wanted = Set.of(args[1].split(","));
        int maxPaths = args.length > 2 ? Integer.parseInt(args[2]) : 6;

        // Pass 0: names, class layouts, statics, roots, and the instances of the wanted classes.
        Set<Long> targets = new HashSet<>();
        scan(dump, new Visitor() {
            @Override void classDump(long id, long superId, List<Field> fields, List<Map.Entry<String, Long>> statics) {
                classes.put(id, new ClassInfo(superId, fields));
                for (var s : statics) staticHolders.computeIfAbsent(s.getValue(), k -> new ArrayList<>()).add(classNames.get(id) + "." + s.getKey());
            }
            @Override void root(long id, String kind) { roots.putIfAbsent(id, kind); }
            @Override void instance(long id, long classId, byte[] data) {
                if (wanted.contains(classNames.get(classId))) {
                    targets.add(id);
                    objectClass.put(id, classId);
                }
            }
        });
        for (long id : classes.keySet()) {
            for (long c = id; c != 0 && classes.containsKey(c); c = classes.get(c).superId()) {
                if ("java.lang.ref.Reference".equals(classNames.get(c))) referenceClasses.add(id);
            }
        }
        System.out.println("Instances of " + wanted + ": " + targets.size());
        if (targets.isEmpty()) return;

        // Backward BFS: parent[x] = the object x references on the way to a target.
        Map<Long, Link> parent = new HashMap<>();
        Set<Long> visited = new HashSet<>(targets);
        Set<Long> frontier = new HashSet<>(targets);
        List<String> paths = new ArrayList<>();
        Set<String> seenStarts = new HashSet<>();
        for (int depth = 0; depth < 60 && !frontier.isEmpty() && paths.size() < maxPaths; depth++) {
            for (long id : frontier) {
                String start = null;
                if (roots.containsKey(id)) start = "GC root (" + roots.get(id) + ")";
                else if (staticHolders.containsKey(id)) start = "static " + staticHolders.get(id).getFirst();
                if (start != null && seenStarts.add(start) && paths.size() < maxPaths) paths.add(start + "\n" + chain(id, parent));
            }
            if (paths.size() >= maxPaths) break;
            Set<Long> next = new HashSet<>();
            final Set<Long> current = frontier;
            scan(dump, new Visitor() {
                @Override void instance(long id, long classId, byte[] data) {
                    if (visited.contains(id)) return;
                    int[] offsets = offsets(classId);
                    for (int i = 0; i < offsets.length; i += 2) {
                        long ref = readId(data, offsets[i]);
                        if (ref != 0 && current.contains(ref)) {
                            visited.add(id);
                            objectClass.put(id, classId);
                            parent.put(id, new Link(ref, fieldName(classId, offsets[i + 1])));
                            next.add(id);
                            return;
                        }
                    }
                }
                @Override void objectArray(long id, long classId, long[] elements) {
                    if (visited.contains(id)) return;
                    for (int i = 0; i < elements.length; i++) {
                        if (elements[i] != 0 && current.contains(elements[i])) {
                            visited.add(id);
                            objectClass.put(id, classId);
                            parent.put(id, new Link(elements[i], "[" + i + "]"));
                            next.add(id);
                            return;
                        }
                    }
                }
            });
            System.out.println("level " + (depth + 1) + ": " + next.size() + " new referrers");
            frontier = next;
        }
        System.out.println();
        for (String p : paths) System.out.println(p + "\n");
        if (paths.isEmpty()) System.out.println("No root reached (the objects may be unreachable garbage in a non-live dump).");
    }

    private static String chain(long id, Map<Long, Link> parent) {
        StringBuilder sb = new StringBuilder();
        long cur = id;
        int guard = 0;
        while (guard++ < 80) {
            sb.append("  ").append(name(cur));
            Link link = parent.get(cur);
            if (link == null) break;
            sb.append("  --").append(link.via()).append("-->\n");
            cur = link.to();
        }
        return sb.toString();
    }

    private static String name(long id) {
        Long c = objectClass.get(id);
        String n = c == null ? (classNames.containsKey(id) ? "class " + classNames.get(id) : "?") : classNames.getOrDefault(c, "?");
        return n + "@" + Long.toHexString(id);
    }

    /** Pairs (byte offset of a reference field, field index) over the class and its superclasses, referent excluded. */
    private static int[] offsets(long classId) {
        int[] cached = refOffsets.get(classId);
        if (cached != null) return cached;
        List<Integer> list = new ArrayList<>();
        int offset = 0;
        int index = 0;
        boolean reference = referenceClasses.contains(classId);
        for (long c = classId; c != 0 && classes.containsKey(c); c = classes.get(c).superId()) {
            for (Field f : classes.get(c).fields()) {
                if (f.type() == 2 && !(reference && f.name().equals("referent"))) {
                    list.add(offset);
                    list.add(index);
                }
                offset += size(f.type());
                index++;
            }
        }
        int[] result = list.stream().mapToInt(Integer::intValue).toArray();
        refOffsets.put(classId, result);
        return result;
    }

    private static String fieldName(long classId, int index) {
        int i = 0;
        for (long c = classId; c != 0 && classes.containsKey(c); c = classes.get(c).superId()) {
            for (Field f : classes.get(c).fields()) {
                if (i++ == index) return "." + f.name();
            }
        }
        return ".?";
    }

    private static long readId(byte[] data, int offset) {
        long v = 0;
        for (int i = 0; i < idSize; i++) v = (v << 8) | (data[offset + i] & 0xFF);
        return v;
    }

    private static int size(int type) {
        return switch (type) {
            case 2 -> idSize;
            case 4, 8 -> 1;
            case 5, 9 -> 2;
            case 6, 10 -> 4;
            case 7, 11 -> 8;
            default -> throw new IllegalStateException("type " + type);
        };
    }

    private abstract static class Visitor {
        void classDump(long id, long superId, List<Field> fields, List<Map.Entry<String, Long>> statics) {}
        void root(long id, String kind) {}
        void instance(long id, long classId, byte[] data) {}
        void objectArray(long id, long classId, long[] elements) {}
    }

    private static long id(DataInputStream in) throws IOException {
        return idSize == 4 ? in.readInt() & 0xFFFFFFFFL : in.readLong();
    }

    private static void scan(String file, Visitor v) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 1 << 20))) {
            while (in.readByte() != 0) { }
            idSize = in.readInt();
            in.readLong();
            while (true) {
                int tag;
                try {
                    tag = in.readUnsignedByte();
                } catch (EOFException e) {
                    return;
                }
                in.readInt();
                long length = in.readInt() & 0xFFFFFFFFL;
                switch (tag) {
                    case 0x01 -> {
                        long sid = id(in);
                        byte[] b = new byte[(int) (length - idSize)];
                        in.readFully(b);
                        strings.putIfAbsent(sid, new String(b, StandardCharsets.UTF_8));
                    }
                    case 0x02 -> {
                        in.readInt();
                        long cid = id(in);
                        in.readInt();
                        long nid = id(in);
                        classNames.putIfAbsent(cid, strings.getOrDefault(nid, "?").replace('/', '.'));
                    }
                    case 0x0C, 0x1C -> heap(in, length, v);
                    default -> in.skipNBytes(length);
                }
            }
        }
    }

    private static void heap(DataInputStream in, long length, Visitor v) throws IOException {
        long end = length;
        long read = 0;
        while (read < end) {
            int sub = in.readUnsignedByte();
            read += 1;
            switch (sub) {
                case 0xFF -> { v.root(id(in), "unknown"); read += idSize; }
                case 0x01 -> { v.root(id(in), "JNI global"); id(in); read += 2L * idSize; }
                case 0x02 -> { v.root(id(in), "JNI local"); in.readInt(); in.readInt(); read += idSize + 8; }
                case 0x03 -> { v.root(id(in), "Java frame"); in.readInt(); in.readInt(); read += idSize + 8; }
                case 0x04 -> { v.root(id(in), "native stack"); in.readInt(); read += idSize + 4; }
                case 0x05 -> { v.root(id(in), "system class"); read += idSize; }
                case 0x06 -> { v.root(id(in), "thread block"); in.readInt(); read += idSize + 4; }
                case 0x07 -> { v.root(id(in), "monitor"); read += idSize; }
                case 0x08 -> { v.root(id(in), "thread object"); in.readInt(); in.readInt(); read += idSize + 8; }
                case 0x20 -> {
                    long cid = id(in);
                    in.readInt();
                    long superId = id(in);
                    for (int i = 0; i < 5; i++) id(in);
                    in.readInt();
                    read += 7L * idSize + 8;
                    int cp = in.readUnsignedShort();
                    read += 2;
                    for (int i = 0; i < cp; i++) {
                        in.readUnsignedShort();
                        int t = in.readUnsignedByte();
                        in.skipNBytes(size(t));
                        read += 3 + size(t);
                    }
                    int sc = in.readUnsignedShort();
                    read += 2;
                    List<Map.Entry<String, Long>> statics = new ArrayList<>();
                    for (int i = 0; i < sc; i++) {
                        long nid = id(in);
                        int t = in.readUnsignedByte();
                        read += idSize + 1 + size(t);
                        if (t == 2) {
                            long ref = id(in);
                            if (ref != 0) statics.add(Map.entry(strings.getOrDefault(nid, "?"), ref));
                        } else {
                            in.skipNBytes(size(t));
                        }
                    }
                    int fc = in.readUnsignedShort();
                    read += 2;
                    List<Field> fields = new ArrayList<>();
                    for (int i = 0; i < fc; i++) {
                        long nid = id(in);
                        int t = in.readUnsignedByte();
                        fields.add(new Field(strings.getOrDefault(nid, "?"), t));
                        read += idSize + 1;
                    }
                    v.classDump(cid, superId, fields, statics);
                }
                case 0x21 -> {
                    long oid = id(in);
                    in.readInt();
                    long cid = id(in);
                    int n = in.readInt();
                    byte[] data = new byte[n];
                    in.readFully(data);
                    read += 2L * idSize + 8 + n;
                    v.instance(oid, cid, data);
                }
                case 0x22 -> {
                    long oid = id(in);
                    in.readInt();
                    int n = in.readInt();
                    long cid = id(in);
                    long[] elements = new long[n];
                    for (int i = 0; i < n; i++) elements[i] = id(in);
                    read += 2L * idSize + 8 + (long) n * idSize;
                    v.objectArray(oid, cid, elements);
                }
                case 0x23 -> {
                    id(in);
                    in.readInt();
                    int n = in.readInt();
                    int t = in.readUnsignedByte();
                    long bytes = (long) n * size(t);
                    in.skipNBytes(bytes);
                    read += idSize + 9 + bytes;
                }
                default -> throw new IllegalStateException("heap sub-record 0x" + Integer.toHexString(sub));
            }
        }
    }
}
