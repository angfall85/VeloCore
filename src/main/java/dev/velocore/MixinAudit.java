package dev.velocore;

import dev.velocore.tick.CollisionFlags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Verifies that every selected mixin was really applied and that every injector handler is actually called
 * from its target. Mixin injectors with require=0 fail silently; this audit makes such failures visible.
 * Works with any other mods installed, because it inspects the final transformed target bytecode.
 */
public final class MixinAudit {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");
    private static final Set<String> INJECTORS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;");
    private static final Set<String> ACCESSORS = Set.of(
            "Lorg/spongepowered/asm/mixin/gen/Accessor;",
            "Lorg/spongepowered/asm/mixin/gen/Invoker;");

    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";

    /** One mixin/target pair: the selector's decision and, once applied, call sites per handler. */
    public static final class Entry {
        public final String mixin;
        public final String target;
        public final String module;
        public final boolean selected;
        public final String reason;
        volatile boolean applied;
        volatile Map<String, Integer> handlers = Map.of();
        /** Handler name -> "injector", "accessor" or "overwrite". */
        volatile Map<String, String> handlerKinds = Map.of();
        /**
         * The target's ClassNode, kept only while auditing. MixinExtras applies WrapOperation/WrapMethod after the
         * plugin's postApply, in place on this same node, so the final call sites are counted once the class is loaded.
         */
        volatile ClassNode pendingNode;

        Entry(String mixin, String target, String module, boolean selected, String reason) {
            this.mixin = mixin;
            this.target = target;
            this.module = module;
            this.selected = selected;
            this.reason = reason;
        }
    }

    private static final Map<String, Entry> ENTRIES = new ConcurrentHashMap<>();

    private MixinAudit() {}

    private static String key(String mixin, String target) {
        return mixin + "->" + target;
    }

    static void decided(String mixin, String target, String module, boolean selected, String reason) {
        ENTRIES.put(key(mixin, target), new Entry(mixin, target, module, selected, reason));
    }

    private static volatile boolean verified;
    private static volatile Map<String, Object> lastReport;

    /**
     * Target nodes are kept only until the first {@link #verify()}, which runs once at FMLLoadCompleteEvent and loads
     * every selected target, so no node is retained afterwards. MixinExtras call sites can only be counted this way.
     */
    static boolean retainNodes() {
        return !verified;
    }

    static void applied(String mixin, String target, ClassNode targetClass, IMixinInfo info) {
        Entry entry = ENTRIES.get(key(mixin, target));
        if (entry == null) return;
        Map<String, String> kinds = new LinkedHashMap<>();
        try {
            ClassNode mixinNode = info.getClassNode(ClassReader.SKIP_CODE);
            for (MethodNode method : mixinNode.methods) {
                String kind = handlerKind(method);
                if (kind != null) kinds.put(method.name, kind);
            }
        } catch (RuntimeException e) {
            LOG.warn("[VeloCore] Could not inspect {} applied to {}", mixin, target, e);
            kinds.put("<inspection failed: " + e + ">", "injector");
        }
        entry.handlerKinds = Map.copyOf(kinds);
        // Counts at this point include regular injectors; MixinExtras handlers are recounted by verify().
        entry.handlers = count(targetClass, entry.handlerKinds, mixin);
        if (retainNodes()) entry.pendingNode = targetClass;
        entry.applied = true;
    }

    private static Map<String, Integer> count(ClassNode targetClass, Map<String, String> kinds, String mixin) {
        Map<String, Integer> handlers = new LinkedHashMap<>();
        for (var kind : kinds.entrySet()) {
            String name = kind.getKey();
            handlers.put(name, switch (kind.getValue()) {
                case "accessor" -> countMethods(targetClass, name);
                case "overwrite" -> countOverwritten(targetClass, name, mixin);
                default -> countCalls(targetClass, name);
            });
        }
        return Map.copyOf(handlers);
    }

    /** Call sites of a handler in the applied target, or 0 if the mixin was not applied. */
    static int calls(String mixin, String target, String handler) {
        Entry entry = ENTRIES.get(key(mixin, target));
        if (entry == null || !entry.applied) return 0;
        return entry.handlers.getOrDefault(handler, 0);
    }

    private static String handlerKind(MethodNode method) {
        List<AnnotationNode> all = new ArrayList<>();
        if (method.invisibleAnnotations != null) all.addAll(method.invisibleAnnotations);
        if (method.visibleAnnotations != null) all.addAll(method.visibleAnnotations);
        for (AnnotationNode a : all) {
            if (INJECTORS.contains(a.desc)) return "injector";
            if (ACCESSORS.contains(a.desc)) return "accessor";
            if (OVERWRITE.equals(a.desc)) return "overwrite";
        }
        return null;
    }

    /** Counts invocations of a merged handler. Mixin renames handlers to prefix$id$name, so match on the suffix. */
    private static int countCalls(ClassNode target, String handler) {
        String suffix = "$" + handler;
        int count = 0;
        for (MethodNode method : target.methods) {
            if (method.instructions == null) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(target.name)
                        && (call.name.equals(handler) || call.name.endsWith(suffix))) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Methods that still carry this mixin's code: another mod's mixin could have overwritten the same method later. */
    private static int countOverwritten(ClassNode target, String name, String mixin) {
        int count = 0;
        for (MethodNode method : target.methods) {
            if (method.name.equals(name) && mixin.equals(ForeignCode.origin(method))) count++;
        }
        return count;
    }

    private static int countMethods(ClassNode target, String name) {
        int count = 0;
        for (MethodNode method : target.methods) {
            if (method.name.equals(name)) count++;
        }
        return count;
    }

    /**
     * Loads (without initializing) every selected target class so that pending mixins are applied, then reports.
     * Must run only on the side that owns the targets; client-only mixins are never selected on a dedicated server.
     */
    public static synchronized Map<String, Object> verify() {
        boolean counted = !verified;
        ClassLoader loader = MixinAudit.class.getClassLoader();
        ClassNode iterator = null;
        ClassNode queries = null;
        for (Entry entry : List.copyOf(ENTRIES.values())) {
            if (!entry.selected) continue;
            try {
                // Returns only once the class is defined, i.e. after every transformer (MixinExtras included) finished.
                Class.forName(entry.target, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                LOG.warn("[VeloCore] Audit could not load {}", entry.target, e);
                continue;
            }
            ClassNode node = entry.pendingNode;
            if (node != null) {
                if (entry.mixin.endsWith(".BlockCollisionsMixin")) iterator = node;
                if (entry.mixin.endsWith(".CollisionGetterMixin")) queries = node;
                entry.handlers = count(node, entry.handlerKinds, entry.mixin);
                entry.pendingNode = null;
            }
        }
        if (counted) checkCollisionCode(iterator, queries);
        verified = true;
        Map<String, Object> report = report();
        // True when this call or an earlier one counted the final bytecode of every target loaded before it.
        report.put("finalBytecodeCounted", counted || lastReport != null);
        lastReport = Map.copyOf(report);
        return report;
    }

    /** The CollisionGetter methods whose vanilla code the fast paths replace, and what that code calls. */
    private static final Set<String> COLLISION_QUERIES = Set.of("noCollision", "noBlockCollision", "findSupportingBlock",
            "getBlockCollisions", "borderCollision");
    private static volatile List<String> foreignCollisionMixins = List.of();

    /** Turns the blockCollision fast paths on, unless another mod's mixin changes the vanilla code they replace. */
    private static void checkCollisionCode(ClassNode iterator, ClassNode queries) {
        Set<String> inIterator = iterator == null ? Set.of() : ForeignCode.mixinsIn(iterator, method -> true);
        Set<String> inQueries = queries == null ? Set.of()
                : ForeignCode.mixinsIn(queries, method -> COLLISION_QUERIES.contains(method.name));
        // Without the bytecode of both classes (module off or a target that failed to load) nothing is proven.
        boolean inspected = iterator != null && queries != null;
        CollisionFlags.verified(!inIterator.isEmpty(), !inQueries.isEmpty() || !inspected);
        List<String> foreign = new ArrayList<>(inIterator);
        foreign.addAll(inQueries);
        foreignCollisionMixins = List.copyOf(foreign);
        if (!foreign.isEmpty()) {
            LOG.info("[VeloCore] blockCollision: other mods change block collisions ({}), so {} run vanilla code", foreign,
                    inIterator.isEmpty() ? "the collision queries" : "the collision iterator and queries");
        }
    }

    /** The module states of the last {@link #verify()}, or null if it has not run yet. Never loads classes. */
    @SuppressWarnings("unchecked")
    public static Map<String, String> lastModuleStates() {
        Map<String, Object> report = lastReport;
        return report == null ? null : (Map<String, String>) report.get("modules");
    }

    /** Failures of the last {@link #verify()} that belong to one module. */
    public static List<String> lastFailures(String module) {
        Map<String, Object> report = lastReport;
        if (report == null) return List.of();
        List<String> failures = new ArrayList<>();
        for (Object row : (List<?>) report.get("mixins")) {
            Map<?, ?> map = (Map<?, ?>) row;
            if (!module.equals(map.get("module")) || !Boolean.TRUE.equals(map.get("selected"))) continue;
            if (!Boolean.TRUE.equals(map.get("applied"))) failures.add(map.get("mixin") + " not applied to " + map.get("target"));
            ((Map<?, ?>) map.get("handlers")).forEach((handler, calls) -> {
                if (((Number) calls).intValue() < 1) failures.add(map.get("mixin") + "." + handler + " has no call site");
            });
        }
        return failures;
    }

    /** Current state without loading or recounting anything. */
    private static Map<String, Object> report() {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        Map<String, String> modules = new LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>(ENTRIES.values());
        entries.sort((a, b) -> a.mixin.equals(b.mixin) ? a.target.compareTo(b.target) : a.mixin.compareTo(b.mixin));
        for (Entry e : entries) {
            Map<String, Object> row = new LinkedHashMap<>();
            String shortName = e.mixin.substring(e.mixin.lastIndexOf('.') + 1);
            row.put("mixin", shortName);
            row.put("target", e.target);
            row.put("module", e.module);
            row.put("selected", e.selected);
            row.put("reason", e.reason);
            row.put("applied", e.applied);
            row.put("handlers", new LinkedHashMap<>(e.handlers));
            rows.add(row);
            String state;
            if (!e.selected) {
                state = e.reason;
            } else if (!e.applied) {
                state = "FAILED: selected but not applied";
                failures.add(shortName + " not applied to " + e.target);
            } else {
                state = "active";
                for (var h : e.handlers.entrySet()) {
                    if (h.getValue() < 1) {
                        state = "FAILED: handler " + h.getKey() + " has no call site";
                        failures.add(shortName + "." + h.getKey() + " has no call site in " + e.target);
                    }
                }
            }
            // A module is only as good as its worst mixin: a failure wins over everything, any inactive state over active.
            String previous = modules.get(e.module);
            if (previous == null || (!previous.startsWith("FAILED") && (state.startsWith("FAILED") || previous.equals("active")))) {
                modules.put(e.module, state);
            }
        }
        // An empty or partial registry would otherwise pass silently (e.g. plugin state in another class loader).
        boolean client = FMLEnvironment.dist == Dist.CLIENT;
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            if (module.client() && !client) continue;
            for (String mixin : module.mixins()) {
                boolean seen = false;
                for (Entry e : entries) seen |= e.mixin.endsWith("." + mixin);
                if (!seen) {
                    failures.add(mixin + " has no selector decision");
                    modules.put(module.name(), "FAILED: no selector decision");
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", failures.isEmpty());
        result.put("failures", failures);
        result.put("modules", modules);
        result.put("mixins", rows);
        result.put("foreignCollisionMixins", foreignCollisionMixins);
        result.put("directCollisionQueries", CollisionFlags.directQueries());
        return result;
    }

    /** True if every mixin of the module was selected, applied and has all handlers wired. */
    public static boolean isModuleActive(String module) {
        Object state = ((Map<?, ?>) verify().get("modules")).get(module);
        return "active".equals(state);
    }

    /** Logs a one-line summary per module and every failure. */
    public static void log(Map<String, Object> report) {
        ((Map<?, ?>) report.get("modules")).forEach((module, state) -> LOG.info("[VeloCore] module {}: {}", module, state));
        for (Object failure : (List<?>) report.get("failures")) LOG.error("[VeloCore] mixin audit failure: {}", failure);
    }
}
