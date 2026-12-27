import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.*;

/** args: mod.jar label1 cp1 [label2 cp2]. Class path entries earlier in the list win (patched classes first). */
public class NeoCompat {
    static class Env {
        final String label; final Map<String, byte[]> classes = new HashMap<>(); final Map<String, ClassNode> nodes = new HashMap<>();
        Env(String label, String cp) throws IOException {
            this.label = label;
            for (String p : cp.split(File.pathSeparator)) {
                try (JarFile jar = new JarFile(p)) {
                    for (var e : Collections.list(jar.entries())) {
                        if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
                        String n = e.getName().substring(0, e.getName().length() - 6);
                        if (!classes.containsKey(n)) classes.put(n, jar.getInputStream(e).readAllBytes());
                    }
                }
            }
        }
        ClassNode node(String name) {
            return nodes.computeIfAbsent(name, k -> {
                byte[] b = classes.get(k);
                if (b == null) {
                    try (InputStream in = ClassLoader.getPlatformClassLoader().getResourceAsStream(k + ".class")) { if (in != null) b = in.readAllBytes(); }
                    catch (IOException e) { throw new UncheckedIOException(e); }
                }
                if (b == null) return null;
                ClassNode n = new ClassNode(); new ClassReader(b).accept(n, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG); return n;
            });
        }
        boolean member(String owner, String name, String desc, boolean field) {
            if (owner.startsWith("[")) return true;
            ClassNode n = node(owner); if (n == null) return false;
            if (field) { for (var f : n.fields) if (f.name.equals(name) && f.desc.equals(desc)) return true; }
            else for (var m : n.methods) if (m.name.equals(name) && (m.desc.equals(desc) || (n.name.equals("java/lang/invoke/MethodHandle") || n.name.equals("java/lang/invoke/VarHandle")))) return true;
            for (String i : n.interfaces) if (member(i, name, desc, field)) return true;
            return n.superName != null && member(n.superName, name, desc, field);
        }
    }
    static String body(MethodNode m) {
        Textifier t = new Textifier(); m.accept(new TraceMethodVisitor(t)); StringWriter w = new StringWriter(); t.print(new PrintWriter(w, true)); t.getText().clear();
        return m.access + w.toString();
    }
    static Map<String, String> bodies(ClassNode n) { Map<String, String> r = new TreeMap<>(); for (var m : n.methods) r.put(m.name + m.desc, body(m)); return r; }

    public static void main(String[] a) throws Exception {
        List<Env> envs = new ArrayList<>();
        for (int i = 1; i + 1 < a.length; i += 2) envs.add(new Env(a[i], Files.readString(Path.of(a[i + 1])).trim()));
        Map<String, ClassNode> mod = new TreeMap<>();
        try (JarFile jar = new JarFile(a[0])) {
            for (var e : Collections.list(jar.entries())) if (e.getName().endsWith(".class")) {
                ClassNode n = new ClassNode(); new ClassReader(jar.getInputStream(e).readAllBytes()).accept(n, 0); mod.put(n.name, n);
            }
        }
        Set<String> refs = new TreeSet<>(); Set<String> targets = new TreeSet<>(); List<String[]> ats = new ArrayList<>();
        Set<String> shadows = new TreeSet<>();
        for (ClassNode c : mod.values()) {
            List<String> t = mixinTargets(c); targets.addAll(t);
            Set<String> own = new HashSet<>(); // members of a mixin class are merged into the target
            if (!t.isEmpty()) own.add(c.name);
            for (MethodNode m : c.methods) {
                for (AbstractInsnNode i = m.instructions.getFirst(); i != null; i = i.getNext()) {
                    if (i instanceof MethodInsnNode x) refs.add("M " + x.owner + " " + x.name + " " + x.desc);
                    else if (i instanceof FieldInsnNode x) refs.add("F " + x.owner + " " + x.name + " " + x.desc);
                    else if (i instanceof TypeInsnNode x) refs.add("C " + x.desc);
                    else if (i instanceof LdcInsnNode x && x.cst instanceof Type y && y.getSort() == Type.OBJECT) refs.add("C " + y.getInternalName());
                    else if (i instanceof InvokeDynamicInsnNode x) for (Object o : x.bsmArgs) if (o instanceof Handle h) refs.add((h.getTag() <= 4 ? "F " : "M ") + h.getOwner() + " " + h.getName() + " " + h.getDesc());
                }
                if (!t.isEmpty()) for (AnnotationNode an : annos(m.visibleAnnotations, m.invisibleAnnotations)) {
                    if (an.desc.endsWith("/Shadow;")) for (String x : t) shadows.add("M " + x + " " + m.name + " " + m.desc);
                    else if (an.desc.contains("/injection/") || an.desc.contains("mixinextras/injector")) for (Object s : list(an, "method")) for (String x : t) ats.add(new String[]{c.name, x, s.toString(), at(an)});
                }
            }
            if (!t.isEmpty()) for (FieldNode f : c.fields) for (AnnotationNode an : annos(f.visibleAnnotations, f.invisibleAnnotations)) if (an.desc.endsWith("/Shadow;")) for (String x : t) shadows.add("F " + x + " " + f.name + " " + f.desc);
        }
        System.out.println("mod classes=" + mod.size() + " refs=" + refs.size() + " targets=" + targets.size() + " shadows=" + shadows.size() + " injections=" + ats.size());
        for (Env env : envs) {
            int checked = 0; List<String> bad = new ArrayList<>();
            Set<String> all = new TreeSet<>(refs); all.addAll(shadows);
            for (String r : all) {
                String[] p = r.split(" "); String owner = p[1].startsWith("[") ? p[1].replaceAll("^\\[+L?|;$", "") : p[1];
                if (owner.length() < 2 || mod.containsKey(owner)) continue;
                checked++;
                boolean ok = p[0].equals("C") ? env.node(owner) != null : env.member(p[1], p[2], p[3], p[0].equals("F"));
                if (!ok) bad.add(r);
            }
            for (String[] i : ats) {
                ClassNode t = env.node(i[1]); boolean ok = false;
                if (t != null) for (MethodNode m : t.methods) {
                    if (!(i[2].contains("(") ? (m.name + m.desc).equals(i[2]) : m.name.equals(i[2]))) continue;
                    if (i[3].isEmpty()) { ok = true; break; }
                    for (AbstractInsnNode n = m.instructions.getFirst(); n != null; n = n.getNext())
                        if (n instanceof MethodInsnNode x && (("L" + x.owner + ";" + x.name + x.desc).equals(i[3]) || (x.name.equals("<init>") && i[3].startsWith("(") && i[3].equals(x.desc.replace(")V", ")L" + x.owner + ";"))))) ok = true;
                }
                checked++; if (!ok) bad.add("INJECT " + String.join(" ", i));
            }
            System.out.println("[" + env.label + "] checked=" + checked + " missing=" + bad.size()); bad.forEach(b -> System.out.println("   MISSING " + b));
        }
        if (envs.size() == 2) {
            Env x = envs.get(0), y = envs.get(1);
            Set<String> full = new TreeSet<>(targets);
            for (String r : refs) { String o = r.split(" ")[1]; if (o.startsWith("net/minecraft/") || o.startsWith("com/mojang/blaze3d") || o.startsWith("net/neoforged/")) full.add(o); }
            for (String t : full) {
                ClassNode p = x.node(t), q = y.node(t);
                if (p == null || q == null) { System.out.println((targets.contains(t) ? "TARGET " : "used ") + t + " absent: " + (p == null ? x.label : y.label)); continue; }
                var b1 = bodies(p); var b2 = bodies(q); Set<String> diff = new TreeSet<>();
                for (String k : b1.keySet()) if (!b1.get(k).equals(b2.get(k))) diff.add((b2.containsKey(k) ? "~" : "-") + k);
                for (String k : b2.keySet()) if (!b1.containsKey(k)) diff.add("+" + k);
                if (targets.contains(t) || !diff.isEmpty()) System.out.println((targets.contains(t) ? "TARGET " : "used ") + t + ": " + (diff.isEmpty() ? "identical (" + b1.size() + " methods)" : diff));
            }
        }
    }
    static List<AnnotationNode> annos(List<AnnotationNode> v, List<AnnotationNode> i) { List<AnnotationNode> r = new ArrayList<>(); if (v != null) r.addAll(v); if (i != null) r.addAll(i); return r; }
    static List<?> list(AnnotationNode a, String key) { if (a.values != null) for (int i = 0; i < a.values.size(); i += 2) if (a.values.get(i).equals(key)) return a.values.get(i + 1) instanceof List<?> l ? l : List.of(a.values.get(i + 1)); return List.of(); }
    static String at(AnnotationNode a) { for (Object o : list(a, "at")) if (o instanceof AnnotationNode n) { var t = list(n, "target"); if (!t.isEmpty()) return t.get(0).toString(); } return ""; }
    static List<String> mixinTargets(ClassNode c) {
        List<String> r = new ArrayList<>();
        for (AnnotationNode a : annos(c.visibleAnnotations, c.invisibleAnnotations)) if (a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) {
            for (Object v : list(a, "value")) r.add(((Type) v).getInternalName());
            for (Object v : list(a, "targets")) r.add(v.toString().replace('.', '/'));
        }
        return r;
    }
}
