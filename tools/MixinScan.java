import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Static mixin overlap scanner for compatibility analysis. Reads mod JARs (including jar-in-jar),
 * lists every mixin class, its targets, and every injector/overwrite/merged method as TSV.
 * Usage: java -cp asm.jar;asm-tree.jar tools/MixinScan.java out.tsv mod1.jar mod2.jar ...
 */
public final class MixinScan {
    private static final Pattern CONFIG_TOML = Pattern.compile("config\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern JSON_STRING_ARRAY = Pattern.compile("\"(mixins|client|server)\"\\s*:\\s*\\[([^\\]]*)\\]", Pattern.DOTALL);
    private static final Pattern JSON_PACKAGE = Pattern.compile("\"package\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");
    private static final Set<String> INJECTORS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;",
            "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;");

    public static void main(String[] args) throws IOException {
        try (PrintStream out = new PrintStream(Files.newOutputStream(Path.of(args[0])), true, StandardCharsets.UTF_8)) {
            out.println("jar\tconfig\tmixin\ttarget\tkind\tmethod\tat");
            for (int i = 1; i < args.length; i++) {
                Path jar = Path.of(args[i]);
                scan(jar.getFileName().toString(), Files.readAllBytes(jar), out);
            }
        }
    }

    private static void scan(String label, byte[] jarBytes, PrintStream out) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (!e.isDirectory()) entries.put(e.getName(), zip.readAllBytes());
            }
        }
        for (var nested : entries.entrySet()) {
            if (nested.getKey().endsWith(".jar")) scan(label + "!" + nested.getKey(), nested.getValue(), out);
        }
        Set<String> configs = new LinkedHashSet<>();
        byte[] toml = entries.get("META-INF/neoforge.mods.toml");
        if (toml != null) {
            Matcher m = CONFIG_TOML.matcher(new String(toml, StandardCharsets.UTF_8));
            while (m.find()) configs.add(m.group(1));
        }
        for (String name : entries.keySet()) {
            if (!name.contains("/") && name.endsWith(".json") && name.contains("mixins")) configs.add(name);
        }
        for (String config : configs) {
            byte[] json = entries.get(config);
            if (json == null) continue;
            String text = new String(json, StandardCharsets.UTF_8);
            Matcher pm = JSON_PACKAGE.matcher(text);
            if (!pm.find()) continue;
            String pkg = pm.group(1);
            Set<String> listed = new LinkedHashSet<>();
            Matcher am = JSON_STRING_ARRAY.matcher(text);
            while (am.find()) {
                Matcher q = QUOTED.matcher(am.group(2));
                while (q.find()) {
                    String cls = pkg + "." + q.group(1);
                    listed.add(cls);
                    byte[] bytes = entries.get(cls.replace('.', '/') + ".class");
                    if (bytes == null) {
                        out.println(String.join("\t", label, config, cls, "?", "missing-class", "", ""));
                        continue;
                    }
                    describe(label, config, cls, bytes, out);
                }
            }
            // Config plugins may supply mixins at runtime (getMixins); scan every @Mixin class in the package too.
            String prefix = pkg.replace('.', '/') + "/";
            for (var entry : entries.entrySet()) {
                String name = entry.getKey();
                if (!name.startsWith(prefix) || !name.endsWith(".class")) continue;
                String cls = name.substring(0, name.length() - 6).replace('/', '.');
                if (listed.contains(cls) || !hasMixinAnnotation(entry.getValue())) continue;
                describe(label, config + "(plugin)", cls, entry.getValue(), out);
            }
        }
    }

    private static void describe(String label, String config, String cls, byte[] bytes, PrintStream out) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE);
        List<String> targets = new ArrayList<>();
        for (AnnotationNode a : annotations(node.invisibleAnnotations, node.visibleAnnotations)) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;") || a.values == null) continue;
            for (int i = 0; i < a.values.size(); i += 2) {
                String key = (String) a.values.get(i);
                Object value = a.values.get(i + 1);
                if (key.equals("value") && value instanceof List<?> list) {
                    for (Object t : list) targets.add(((Type) t).getClassName());
                } else if (key.equals("targets") && value instanceof List<?> list) {
                    for (Object t : list) targets.add(t.toString().replace('/', '.'));
                }
            }
        }
        String target = String.join(",", targets);
        for (MethodNode method : node.methods) {
            boolean annotated = false;
            for (AnnotationNode a : annotations(method.invisibleAnnotations, method.visibleAnnotations)) {
                String kind = a.desc.substring(a.desc.lastIndexOf('/') + 1, a.desc.length() - 1);
                if (INJECTORS.contains(a.desc)) {
                    annotated = true;
                    out.println(String.join("\t", label, config, cls, target, kind,
                            String.join("|", strings(value(a, "method"))), atTargets(a)));
                } else if (a.desc.equals("Lorg/spongepowered/asm/mixin/Overwrite;")) {
                    annotated = true;
                    out.println(String.join("\t", label, config, cls, target, "Overwrite", method.name + method.desc, ""));
                } else if (a.desc.startsWith("Lorg/spongepowered/asm/mixin/")) {
                    annotated = true; // Shadow, Unique, Accessor, Invoker, Intrinsic...
                }
            }
            if (!annotated && !method.name.startsWith("<") && (method.access & 0x1000) == 0) {
                out.println(String.join("\t", label, config, cls, target, "merged", method.name + method.desc, ""));
            }
        }
    }

    private static boolean hasMixinAnnotation(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE);
        for (AnnotationNode a : annotations(node.invisibleAnnotations, node.visibleAnnotations)) {
            if (a.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) return true;
        }
        return false;
    }

    @SafeVarargs
    private static List<AnnotationNode> annotations(List<AnnotationNode>... lists) {
        List<AnnotationNode> all = new ArrayList<>();
        for (List<AnnotationNode> l : lists) if (l != null) all.addAll(l);
        return all;
    }

    private static Object value(AnnotationNode a, String key) {
        if (a.values == null) return null;
        for (int i = 0; i < a.values.size(); i += 2) {
            if (a.values.get(i).equals(key)) return a.values.get(i + 1);
        }
        return null;
    }

    private static List<String> strings(Object v) {
        List<String> result = new ArrayList<>();
        if (v instanceof List<?> list) for (Object o : list) result.add(String.valueOf(o));
        else if (v != null) result.add(String.valueOf(v));
        return result;
    }

    private static String atTargets(AnnotationNode a) {
        List<String> result = new ArrayList<>();
        Object at = value(a, "at");
        List<?> ats = at instanceof List<?> l ? l : at == null ? List.of() : List.of(at);
        for (Object o : ats) {
            if (o instanceof AnnotationNode an) {
                Object v = value(an, "value");
                Object t = value(an, "target");
                result.add(v + (t == null ? "" : ":" + t));
            }
        }
        Object constant = value(a, "constant");
        if (constant != null) result.add("constant");
        return String.join("|", result);
    }
}
