package dev.velocore;

import dev.velocore.config.EarlyConfig;
import dev.velocore.tick.CollisionFlags;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Selects individual optimization mixins before target classes are loaded, respecting the configuration file,
 * JVM overrides and mod conflicts, and records every decision and application for {@link MixinAudit}.
 */
public final class ModuleSelector implements IMixinConfigPlugin {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");
    private static final String PACKAGE = "dev.velocore.mixin.";

    /** Configuration sections in file and screen order. */
    public static final List<String> SECTIONS = List.of("chunks", "entities", "rendering");

    /** A module, its configuration section, the mixins that implement it, and the mods that already provide or conflict with it. */
    public record Module(String name, String section, boolean client, List<String> mixins, List<String> conflicts) {}

    /**
     * Conflicts come from a static scan of each mod's mixin configs (tools/MixinScan.java, results/audit):
     * a listed mod overwrites, redirects or replaces the same target, or already provides the same optimization.
     */
    public static final List<Module> MODULES = List.of(
            new Module("chunkPacking", "chunks", false, List.of("PalettedContainerMixin"), List.of("lithium")),
            // C2ME (opts-allocs and opts-worldgen-vanilla) overwrites SurfaceRules$Context.updateY and
            // Aquifer$NoiseBasedAquifer.computeSubstance with its own allocation-free versions.
            new Module("surfaceContext", "chunks", false, List.of("SurfaceRulesContextMixin"), List.of("modernfix", "c2me")),
            new Module("aquiferScratch", "chunks", false, List.of("NoiseBasedAquiferMixin"), List.of("c2me")),
            new Module("climateLookup", "chunks", false, List.of("ClimateRTreeMixin", "ClimateRTreeNodeMixin"), List.of("modernfix")),
            // The iterators of these two methods: ModernFix (perf.worldgen_allocation), Noisium and C2ME overwrite them too.
            new Module("materialRules", "chunks", false, List.of("MaterialRuleListMixin"), List.of("modernfix", "noisium", "c2me")),
            new Module("surfaceSequence", "chunks", false, List.of("SequenceRuleMixin"), List.of("modernfix", "c2me")),
            new Module("jigsawJoints", "chunks", false, List.of("JigsawJointTypeMixin"), List.of()),
            new Module("noiseBuffers", "chunks", false, List.of("DensityAp2Mixin"), List.of("c2me")),
            new Module("noiseWrap", "chunks", false, List.of("NoiseChunkWrapMixin"), List.of()),
            new Module("aquiferSearch", "chunks", false, List.of("AquiferSearchMixin"), List.of("c2me")),
            new Module("beardifierBounds", "chunks", false, List.of("BeardifierMixin"), List.of("c2me")),
            new Module("blockCounts", "chunks", false, List.of("PalettedContainerCountMixin"), List.of("lithium", "moonrise")),
            new Module("brainTick", "entities", false, List.of("BrainMixin", "GateBehaviorMixin", "ShufflingListAccessor"), List.of("lithium")),
            new Module("poiScan", "entities", false, List.of("PoiManagerMixin"), List.of("lithium")),
            // Moonrise (collisions.LevelMixin) gives Level its own noCollision, findSupportingBlock and
            // collidesWithSuffocatingBlock, so the CollisionGetter defaults this module speeds up are no longer reached.
            new Module("blockCollision", "entities", false, List.of("BlockCollisionsMixin", "CollisionGetterMixin"), List.of("lithium", "moonrise")),
            new Module("sectionPositions", "rendering", true, List.of("LevelRendererMixin"), List.of("sodium", "embeddium")),
            new Module("skyColor", "rendering", true, List.of("ClientLevelSkyMixin", "FogRendererMixin"), List.of("sodium", "embeddium")),
            new Module("shaderSamplers", "rendering", true, List.of("ShaderInstanceMixin"), List.of("embeddium", "iris", "oculus")),
            new Module("modelVariants", "rendering", true, List.of("WeightedBakedModelMixin"), List.of("sodium", "embeddium")));

    /** Why a module's mixins were or were not selected for this session. */
    public enum Reason { ENABLED, DISABLED_BY_CONFIG, DISABLED_BY_JVM, CONFLICT }

    /** The selection of one module; {@code conflict} is the installed mod id for {@link Reason#CONFLICT}. */
    public record Decision(Reason reason, String conflict) {
        public boolean selected() {
            return reason == Reason.ENABLED;
        }

        public String describe(String module) {
            return switch (reason) {
                case ENABLED -> "enabled";
                case DISABLED_BY_CONFIG -> "disabled in " + EarlyConfig.FILE_NAME;
                case DISABLED_BY_JVM -> "disabled by -Dvelocore." + module + "=false";
                case CONFLICT -> "skipped: mod '" + conflict + "' is installed";
            };
        }
    }

    private static final Map<String, Module> BY_MIXIN = new LinkedHashMap<>();
    private static final Map<String, Module> BY_NAME = new LinkedHashMap<>();

    static {
        for (Module module : MODULES) {
            BY_NAME.put(module.name(), module);
            for (String mixin : module.mixins()) BY_MIXIN.put(PACKAGE + mixin, module);
        }
    }

    public static Module moduleOf(String mixinClassName) {
        return BY_MIXIN.get(mixinClassName);
    }

    public static Module module(String name) {
        return BY_NAME.get(name);
    }

    /** True if the module is switched on for this session (configuration file or JVM override), regardless of conflicts. */
    public static boolean isModuleEnabled(String module) {
        return EarlyConfig.get().setting(module).enabled();
    }

    /**
     * The decision for this session. Deterministic: the configuration snapshot is read once and the mod list is
     * fixed before mixins are selected, so the screen and the audit see the same decision as the mixin selection.
     */
    public static Decision decide(Module module) {
        EarlyConfig.Setting setting = EarlyConfig.get().setting(module.name());
        if (!setting.enabled()) {
            return new Decision(setting.source() == EarlyConfig.Source.JVM ? Reason.DISABLED_BY_JVM : Reason.DISABLED_BY_CONFIG, null);
        }
        String conflict = installedConflict(module);
        return conflict == null ? new Decision(Reason.ENABLED, null) : new Decision(Reason.CONFLICT, conflict);
    }

    /** Returns the first installed conflicting mod id, or null. */
    public static String installedConflict(Module module) {
        LoadingModList mods = LoadingModList.get();
        if (mods == null) return "<mod list unavailable>";
        for (String id : module.conflicts()) {
            if (mods.getModFileById(id) != null) return id;
        }
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        Module module = moduleOf(mixinClassName);
        String reason;
        boolean apply;
        if (module == null) {
            apply = false;
            reason = "unknown mixin";
        } else {
            Decision decision = decide(module);
            apply = decision.selected();
            reason = decision.describe(module.name());
        }
        MixinAudit.decided(mixinClassName, targetClassName, module == null ? "?" : module.name(), apply, reason);
        LOG.info("[VeloCore] {} -> {}: {}", mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1),
                targetClassName, reason);
        return apply;
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        MixinAudit.applied(mixinClassName, targetClassName, targetClass, mixinInfo);
        if (mixinClassName.equals(PACKAGE + "BlockCollisionsMixin")) {
            // entityShape may be left null by the constructor only if its sole reader was really replaced.
            boolean wired = MixinAudit.calls(mixinClassName, targetClassName, "velocore$computeNext") > 0;
            CollisionFlags.setDeferEntityShape(wired);
            if (!wired) LOG.error("[VeloCore] BlockCollisions.computeNext replacement is not wired; entityShape stays vanilla");
        }
    }

    @Override
    public void onLoad(String mixinPackage) {
        // Read and log the configuration once, before the first decision.
        EarlyConfig.get();
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> targets, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String name, IMixinInfo info) {}
}
