package dev.velocore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Finds the mixins of other mods that take part in given methods of a transformed class. Mixin marks every method it
 * merges with the name of the mixin it comes from: an overwritten method carries the mark itself, and every injector
 * (MixinExtras included) calls a marked handler. Lambdas and other methods of the same class that the given methods use
 * are followed.
 */
final class ForeignCode {
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String OWN_PACKAGE = "dev.velocore.";

    private ForeignCode() {}

    /** Names of the other mods' mixins whose code the selected methods contain or call, in alphabetical order. */
    static Set<String> mixinsIn(ClassNode target, Predicate<MethodNode> selected) {
        Map<String, MethodNode> methods = new HashMap<>();
        ArrayDeque<MethodNode> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        for (MethodNode method : target.methods) {
            methods.put(method.name + method.desc, method);
            if (selected.test(method) && seen.add(method.name + method.desc)) queue.add(method);
        }
        Set<String> found = new TreeSet<>();
        while (!queue.isEmpty()) {
            MethodNode method = queue.remove();
            String origin = origin(method);
            if (origin != null) {
                // What VeloCore's own handlers call is known; what another mod's code calls does not matter any more.
                if (!origin.startsWith(OWN_PACKAGE)) found.add(origin);
                continue;
            }
            if (method.instructions == null) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                for (String key : references(insn, target.name)) {
                    MethodNode next = methods.get(key);
                    if (next != null && seen.add(key)) queue.add(next);
                }
            }
        }
        return found;
    }

    private static List<String> references(AbstractInsnNode insn, String owner) {
        if (insn instanceof MethodInsnNode call) {
            return call.owner.equals(owner) ? List.of(call.name + call.desc) : List.of();
        }
        if (insn instanceof InvokeDynamicInsnNode dynamic) {
            List<String> result = new ArrayList<>();
            for (Object argument : dynamic.bsmArgs) {
                if (argument instanceof Handle handle && handle.getOwner().equals(owner)) result.add(handle.getName() + handle.getDesc());
            }
            return result;
        }
        return List.of();
    }

    /** The mixin a method was merged from, or null for a method of the original class. */
    static String origin(MethodNode method) {
        for (List<AnnotationNode> annotations : new List[] {method.visibleAnnotations, method.invisibleAnnotations}) {
            if (annotations == null) continue;
            for (AnnotationNode annotation : annotations) {
                if (!annotation.desc.equals(MERGED) || annotation.values == null) continue;
                for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                    if (annotation.values.get(i).equals("mixin")) return (String) annotation.values.get(i + 1);
                }
            }
        }
        return null;
    }
}
