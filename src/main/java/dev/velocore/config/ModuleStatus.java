package dev.velocore.config;

import dev.velocore.MixinAudit;
import dev.velocore.ModuleSelector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The actual state of one module in this session, combining the selection decision with the mixin self-check.
 * {@code savedEnabled} is the value currently stored in the configuration file; it takes effect after a restart.
 */
public record ModuleStatus(ModuleSelector.Module module, State state, String conflict, List<String> failures,
                           boolean appliedEnabled, boolean savedEnabled, boolean jvmOverride, boolean selectedAfterRestart) {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");

    public enum State {
        /** Selected, applied and every handler wired. */
        ACTIVE,
        /** Switched off in the configuration file. */
        DISABLED_BY_USER,
        /** Switched off by -Dvelocore.&lt;module&gt;=false. */
        DISABLED_BY_JVM,
        /** Skipped because another installed mod already changes the same code. */
        AUTO_DISABLED,
        /** Selected but the self-check found a mixin that is not applied or not wired. */
        FAILED,
        /** Client rendering module on a dedicated server. */
        NOT_ON_THIS_SIDE,
        /** Selected; the self-check has not run yet. */
        UNVERIFIED
    }

    public boolean restartPending() {
        return selectedAfterRestart != (state == State.ACTIVE || state == State.FAILED || state == State.UNVERIFIED);
    }

    /** Maps a decision and the self-check result of a module to its state. */
    public static State stateOf(ModuleSelector.Decision decision, boolean clientModule, boolean dedicatedServer, String auditState) {
        if (clientModule && dedicatedServer) return State.NOT_ON_THIS_SIDE;
        return switch (decision.reason()) {
            case DISABLED_BY_CONFIG -> State.DISABLED_BY_USER;
            case DISABLED_BY_JVM -> State.DISABLED_BY_JVM;
            case CONFLICT -> State.AUTO_DISABLED;
            case ENABLED -> auditState == null ? State.UNVERIFIED : "active".equals(auditState) ? State.ACTIVE : State.FAILED;
        };
    }

    /** Status of every module. {@code saved} gives the file value per module (null: same as applied). */
    public static List<ModuleStatus> all(Map<String, Boolean> saved) {
        boolean server = FMLEnvironment.dist == Dist.DEDICATED_SERVER;
        EarlyConfig.Snapshot snapshot = EarlyConfig.get();
        Map<String, String> audit = MixinAudit.lastModuleStates();
        List<ModuleStatus> result = new ArrayList<>();
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            ModuleSelector.Decision decision = ModuleSelector.decide(module);
            State state = stateOf(decision, module.client(), server, audit == null ? null : audit.get(module.name()));
            EarlyConfig.Setting setting = snapshot.setting(module.name());
            boolean jvm = setting.source() == EarlyConfig.Source.JVM;
            Boolean file = saved == null ? null : saved.get(module.name());
            boolean savedEnabled = file != null ? file : setting.fileValue();
            boolean after = (jvm ? setting.enabled() : savedEnabled) && decision.reason() != ModuleSelector.Reason.CONFLICT;
            List<String> failures = state == State.FAILED ? MixinAudit.lastFailures(module.name()) : List.of();
            result.add(new ModuleStatus(module, state, decision.conflict(), failures, setting.enabled(), savedEnabled, jvm,
                    state == State.NOT_ON_THIS_SIDE ? false : after));
        }
        return result;
    }

    /** Machine-readable form for logs and benchmark reports. */
    public static Map<String, Object> report(List<ModuleStatus> statuses) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (ModuleStatus status : statuses) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("state", status.state().name());
            if (status.conflict() != null) row.put("conflict", status.conflict());
            if (!status.failures().isEmpty()) row.put("failures", status.failures());
            row.put("applied", status.appliedEnabled());
            row.put("saved", status.savedEnabled());
            row.put("jvmOverride", status.jvmOverride());
            row.put("restartPending", status.restartPending());
            result.put(status.module().name(), row);
        }
        return result;
    }

    /**
     * Runs the mixin self-check once all mods are loaded and logs one line per module. Loading the selected targets
     * here does not initialize them; it only finishes their transformation earlier than gameplay would.
     */
    public static void selfCheck() {
        try {
            runSelfCheck();
        } catch (RuntimeException | LinkageError e) {
            // A diagnostic must never stop the game; modules then show as unverified.
            LOG.error("[VeloCore] Self-check could not run", e);
        }
    }

    private static void runSelfCheck() {
        long start = System.nanoTime();
        Map<String, Object> report = MixinAudit.verify();
        double ms = (System.nanoTime() - start) / 1e6;
        List<ModuleStatus> statuses = all(VeloCoreConfig.savedValues());
        int active = 0;
        for (ModuleStatus status : statuses) {
            if (status.state() == State.ACTIVE) active++;
            String extra = status.conflict() != null ? " (" + status.conflict() + ")"
                    : status.failures().isEmpty() ? "" : " " + status.failures();
            if (status.state() == State.FAILED) {
                LOG.error("[VeloCore] module {}: {}{}", status.module().name(), status.state(), extra);
            } else {
                LOG.info("[VeloCore] module {}: {}{}", status.module().name(), status.state(), extra);
            }
        }
        for (Object failure : (List<?>) report.get("failures")) LOG.error("[VeloCore] mixin audit failure: {}", failure);
        long onThisSide = statuses.stream().filter(s -> s.state() != State.NOT_ON_THIS_SIDE).count();
        LOG.info("[VeloCore] Self-check finished in {} ms: {} of {} modules active{}", String.format(java.util.Locale.ROOT, "%.1f", ms),
                active, onThisSide, onThisSide < statuses.size() ? " (client rendering modules are not used on a dedicated server)" : "");
    }
}
