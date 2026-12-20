package dev.velocore;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.io.ParsingException;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.core.io.WritingMode;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.velocore.config.EarlyConfig;
import dev.velocore.config.ModuleStatus;
import dev.velocore.config.VeloCoreConfig;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Offline checks of the configuration: the early reader against NeoForge's own ModConfigSpec correction for broken,
 * incomplete and invalid files, JVM overrides, the state mapping, the spec metadata and the translations.
 */
public final class ConfigChecks {
    private static final List<String> MODULE_NAMES = ModuleSelector.MODULES.stream().map(ModuleSelector.Module::name).toList();
    private static int cases;

    public static void main(String[] args) throws Exception {
        Path project = Path.of(args[0]);
        Path work = Files.createDirectories(Path.of("config-check"));
        specMetadata();
        Path defaultFile = work.resolve("velocore-startup.default.toml");
        writeDefaultFile(defaultFile);

        // name, file content (null: no file), defaults content (null: none), expected false modules, expected state, issues
        check(work, "missing", null, null, Set.of(), EarlyConfig.FileState.MISSING, 0, Map.of());
        check(work, "missing-with-modpack-defaults", null, "[chunks]\nchunkPacking = false\n", Set.of("chunkPacking"),
                EarlyConfig.FileState.MISSING, 0, Map.of());
        check(work, "generated-default", Files.readString(defaultFile), null, Set.of(), EarlyConfig.FileState.OK, 0, Map.of());
        check(work, "user-disabled", replace(Files.readString(defaultFile), Map.of("brainTick", "false", "skyColor", "false")), null,
                Set.of("brainTick", "skyColor"), EarlyConfig.FileState.OK, 0, Map.of());
        check(work, "string-booleans", full(Map.of("chunkPacking", "\"FALSE\"", "poiScan", "\"True\"", "modelVariants", "\"false\"")), null,
                Set.of("chunkPacking", "modelVariants"), EarlyConfig.FileState.OK, 0, Map.of());
        check(work, "invalid-values", full(Map.of("chunkPacking", "\"maybe\"", "poiScan", "1", "skyColor", "[true]",
                        "climateLookup", "0", "modelVariants", "2026-12-19")), null,
                Set.of(), EarlyConfig.FileState.NEEDS_CORRECTION, 5, Map.of());
        check(work, "missing-keys", "[entities]\nbrainTick = false\n", null, Set.of("brainTick"),
                EarlyConfig.FileState.NEEDS_CORRECTION, 0, Map.of());
        check(work, "section-not-table", "chunks = 5\n[entities]\npoiScan = false\n", null, Set.of("poiScan"),
                EarlyConfig.FileState.NEEDS_CORRECTION, 1, Map.of());
        check(work, "unknown-keys", full(Map.of()) + "\n[extra]\nfoo = 1\n", null, Set.of(), EarlyConfig.FileState.OK, 0, Map.of());
        check(work, "syntax-error", "[chunks\nchunkPacking = \n", null, Set.of(), EarlyConfig.FileState.UNREADABLE, 1, Map.of());
        check(work, "syntax-error-modpack-defaults", "chunkPacking = = =\n", "[rendering]\nmodelVariants = false\n",
                Set.of("modelVariants"), EarlyConfig.FileState.UNREADABLE, 1, Map.of());
        check(work, "duplicate-key", "[chunks]\nchunkPacking = false\nchunkPacking = true\n", null, Set.of(),
                EarlyConfig.FileState.UNREADABLE, 1, Map.of());
        check(work, "empty", "", null, Set.of(), EarlyConfig.FileState.NEEDS_CORRECTION, 0, Map.of());
        checkBytes(work, "utf8-bom", concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                "[chunks]\nchunkPacking = false\n".getBytes(StandardCharsets.UTF_8)));
        checkBytes(work, "invalid-utf8", concat("[chunks]\nchunkPacking = false # ".getBytes(StandardCharsets.UTF_8),
                new byte[] {(byte) 0xFF, (byte) 0xFE, '\n'}));
        check(work, "dotted-keys", "chunks.chunkPacking = false\nrendering.skyColor = false\n", null,
                Set.of("chunkPacking", "skyColor"), EarlyConfig.FileState.NEEDS_CORRECTION, 0, Map.of());
        check(work, "inline-table", "chunks = { chunkPacking = false, surfaceContext = false }\n", null,
                Set.of("chunkPacking", "surfaceContext"), EarlyConfig.FileState.NEEDS_CORRECTION, 0, Map.of());
        check(work, "jvm-overrides", full(Map.of("brainTick", "false")), null, Set.of("blockCollision"),
                EarlyConfig.FileState.OK, 1, Map.of("velocore.brainTick", "true", "velocore.blockCollision", "FALSE",
                        "velocore.poiScan", "yes"));
        directoryInsteadOfFile(work);
        stateMapping();
        translations(project);
        System.out.println("VeloCore config checks passed (" + cases + " file cases, NeoForge correction equivalence, "
                + "state mapping, spec metadata, translations)");
    }

    /** Every module has a spec value with a comment, translation key, game restart and the recommended default. */
    private static void specMetadata() {
        ModConfigSpec spec = VeloCoreConfig.SPEC;
        if (!VeloCoreConfig.keys().equals(MODULE_NAMES)) throw new AssertionError("Spec keys " + VeloCoreConfig.keys());
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            List<String> path = List.of(module.section(), module.name());
            Object value = spec.getSpec().get(path);
            if (!(value instanceof ModConfigSpec.ValueSpec valueSpec)) throw new AssertionError("No spec for " + path);
            if (valueSpec.restartType() != ModConfigSpec.RestartType.GAME) throw new AssertionError(path + " must require a game restart");
            if (!("velocore.configuration." + module.name()).equals(valueSpec.getTranslationKey())) throw new AssertionError(path + " translation");
            if (valueSpec.getComment() == null || valueSpec.getComment().lines().count() < 4) throw new AssertionError(path + " comment");
            if (!Boolean.valueOf(EarlyConfig.RECOMMENDED).equals(valueSpec.getDefault())) throw new AssertionError(path + " default");
            if (!valueSpec.getComment().contains(module.conflicts().isEmpty() ? "Never skipped" : String.join(", ", module.conflicts()))) {
                throw new AssertionError(path + " comment must list the automatic skips");
            }
        }
        for (String section : ModuleSelector.SECTIONS) {
            if (spec.getLevelComment(List.of(section)) == null) throw new AssertionError("Section comment " + section);
        }
    }

    /** The file NeoForge writes for a fresh profile (ConfigTracker#createDefaultConfig = correct an empty config). */
    private static void writeDefaultFile(Path file) {
        CommentedConfig config = TomlFormat.newConfig();
        VeloCoreConfig.SPEC.correct(config);
        new TomlWriter().write(config, file, WritingMode.REPLACE);
    }

    private static void check(Path work, String name, String content, String defaults, Set<String> expectedOff,
                              EarlyConfig.FileState expectedState, int expectedIssues, Map<String, String> properties) throws IOException {
        Path dir = Files.createDirectories(work.resolve(name));
        Path file = dir.resolve(EarlyConfig.FILE_NAME);
        Path defaultFile = dir.resolve("defaultconfigs").resolve(EarlyConfig.FILE_NAME);
        Files.deleteIfExists(file);
        Files.deleteIfExists(defaultFile);
        if (content != null) Files.writeString(file, content, StandardCharsets.UTF_8);
        if (defaults != null) {
            Files.createDirectories(defaultFile.getParent());
            Files.writeString(defaultFile, defaults, StandardCharsets.UTF_8);
        }
        EarlyConfig.Snapshot snapshot = EarlyConfig.read(file, defaultFile, properties::get);
        verify(name, snapshot, file, defaultFile, expectedOff, expectedState, expectedIssues, properties);
    }

    private static void checkBytes(Path work, String name, byte[] content) throws IOException {
        Path dir = Files.createDirectories(work.resolve(name));
        Path file = dir.resolve(EarlyConfig.FILE_NAME);
        Files.write(file, content);
        Path defaultFile = dir.resolve("defaultconfigs").resolve(EarlyConfig.FILE_NAME);
        EarlyConfig.Snapshot snapshot = EarlyConfig.read(file, defaultFile, key -> null);
        // Whatever NightConfig decides for these bytes, the early reader must agree with NeoForge's handling of them.
        Map<String, Boolean> neo = neoForgeValues(file, defaultFile);
        for (String module : MODULE_NAMES) {
            if (snapshot.fileValue(module) != neo.get(module)) {
                throw new AssertionError(name + ": " + module + " early=" + snapshot.fileValue(module) + " neoforge=" + neo.get(module));
            }
        }
        cases++;
        System.out.println("  " + name + ": " + snapshot.fileState() + ", issues=" + snapshot.issues().size() + ", off="
                + offModules(snapshot));
    }

    private static void verify(String name, EarlyConfig.Snapshot snapshot, Path file, Path defaultFile, Set<String> expectedOff,
                               EarlyConfig.FileState expectedState, int expectedIssues, Map<String, String> properties) throws IOException {
        if (snapshot.fileState() != expectedState) throw new AssertionError(name + ": state " + snapshot.fileState());
        if (snapshot.issues().size() != expectedIssues) throw new AssertionError(name + ": issues " + snapshot.issues());
        Set<String> off = offModules(snapshot);
        if (!off.equals(new TreeSet<>(expectedOff))) throw new AssertionError(name + ": disabled " + off + " expected " + expectedOff);
        // Equivalence with NeoForge: the values NeoForge keeps after loading and correcting the same file.
        Map<String, Boolean> neo = neoForgeValues(file, defaultFile);
        for (String module : MODULE_NAMES) {
            if (snapshot.fileValue(module) != neo.get(module)) {
                throw new AssertionError(name + ": " + module + " early=" + snapshot.fileValue(module) + " neoforge=" + neo.get(module));
            }
            boolean jvm = properties.containsKey("velocore." + module) && EarlyConfig.interpret(properties.get("velocore." + module)) != null;
            if (jvm != (snapshot.setting(module).source() == EarlyConfig.Source.JVM)) throw new AssertionError(name + ": JVM source " + module);
        }
        // After NeoForge rewrote the file, the next launch reads the same values without any issue.
        if (snapshot.fileState() != EarlyConfig.FileState.OK || !Files.exists(file)) {
            Path corrected = file.resolveSibling("corrected-" + EarlyConfig.FILE_NAME);
            CommentedConfig config = neoForgeLoad(file, defaultFile);
            new TomlWriter().write(config, corrected, WritingMode.REPLACE);
            EarlyConfig.Snapshot next = EarlyConfig.read(corrected, null, key -> null);
            if (next.fileState() != EarlyConfig.FileState.OK || !next.issues().isEmpty()) {
                throw new AssertionError(name + ": corrected file still has issues " + next.issues());
            }
            for (String module : MODULE_NAMES) {
                if (next.fileValue(module) != snapshot.fileValue(module)) throw new AssertionError(name + ": corrected value " + module);
            }
            if (!VeloCoreConfig.SPEC.isCorrect(config)) throw new AssertionError(name + ": NeoForge still sees the file as incorrect");
        }
        cases++;
        System.out.println("  " + name + ": " + snapshot.fileState() + ", issues=" + snapshot.issues().size() + ", off=" + off);
    }

    private static Set<String> offModules(EarlyConfig.Snapshot snapshot) {
        Set<String> off = new TreeSet<>();
        for (String module : MODULE_NAMES) {
            if (!snapshot.setting(module).enabled()) off.add(module);
        }
        return off;
    }

    /**
     * ConfigTracker#loadConfig and ModConfigSpec#acceptConfig of NeoForge 21.1.268 (FML 4.0.45), step by step:
     * read with TomlParser (REPLACE); a missing file, I/O or parse error recreates the file from defaultconfigs or the
     * spec defaults; an incorrect config is corrected with the spec. Only the real ModConfigSpec decides correctness.
     */
    private static CommentedConfig neoForgeLoad(Path file, Path defaultFile) {
        CommentedConfig config;
        try {
            config = read(file);
        } catch (IOException | ParsingException e) {
            config = recreate(defaultFile);
        }
        if (!VeloCoreConfig.SPEC.isCorrect(config)) VeloCoreConfig.SPEC.correct(config);
        return config;
    }

    private static CommentedConfig recreate(Path defaultFile) {
        if (defaultFile != null && Files.exists(defaultFile)) {
            try {
                return read(defaultFile);
            } catch (IOException | ParsingException e) {
                // NeoForge throws here; VeloCore then runs without a loaded file and with the recommended values.
                return TomlFormat.newConfig();
            }
        }
        CommentedConfig config = TomlFormat.newConfig();
        VeloCoreConfig.SPEC.correct(config);
        return config;
    }

    private static CommentedConfig read(Path path) throws IOException {
        CommentedConfig config = TomlFormat.newConfig();
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            new TomlParser().parse(reader, config, ParsingMode.REPLACE);
        }
        return config;
    }

    private static Map<String, Boolean> neoForgeValues(Path file, Path defaultFile) {
        CommentedConfig config = neoForgeLoad(file, defaultFile);
        Map<String, Boolean> result = new HashMap<>();
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            Object raw = config.getRaw(List.of(module.section(), module.name()));
            Boolean value = EarlyConfig.interpret(raw);
            if (value == null) throw new AssertionError("NeoForge left an invalid value for " + module.name() + ": " + raw);
            result.put(module.name(), value);
        }
        return result;
    }

    /** A directory where the file should be: unreadable for both readers. */
    private static void directoryInsteadOfFile(Path work) throws IOException {
        Path dir = Files.createDirectories(work.resolve("directory").resolve(EarlyConfig.FILE_NAME));
        EarlyConfig.Snapshot snapshot = EarlyConfig.read(dir, null, key -> null);
        if (snapshot.fileState() != EarlyConfig.FileState.UNREADABLE || snapshot.issues().size() != 1 || !offModules(snapshot).isEmpty()) {
            throw new AssertionError("directory: " + snapshot);
        }
        cases++;
        System.out.println("  directory: " + snapshot.fileState() + ", issues=1, off=[]");
    }

    private static void stateMapping() {
        var enabled = new ModuleSelector.Decision(ModuleSelector.Reason.ENABLED, null);
        expect(ModuleStatus.stateOf(enabled, false, false, "active"), ModuleStatus.State.ACTIVE);
        expect(ModuleStatus.stateOf(enabled, false, false, "FAILED: handler x has no call site"), ModuleStatus.State.FAILED);
        expect(ModuleStatus.stateOf(enabled, false, false, null), ModuleStatus.State.UNVERIFIED);
        expect(ModuleStatus.stateOf(enabled, true, true, "active"), ModuleStatus.State.NOT_ON_THIS_SIDE);
        expect(ModuleStatus.stateOf(new ModuleSelector.Decision(ModuleSelector.Reason.DISABLED_BY_CONFIG, null), false, false, "disabled"),
                ModuleStatus.State.DISABLED_BY_USER);
        expect(ModuleStatus.stateOf(new ModuleSelector.Decision(ModuleSelector.Reason.DISABLED_BY_JVM, null), false, false, "disabled"),
                ModuleStatus.State.DISABLED_BY_JVM);
        expect(ModuleStatus.stateOf(new ModuleSelector.Decision(ModuleSelector.Reason.CONFLICT, "lithium"), false, false, "skipped"),
                ModuleStatus.State.AUTO_DISABLED);
        var module = ModuleSelector.module("brainTick");
        // Active now, switched off in the file: restart pending. Conflict: never pending, whatever the file says.
        if (!new ModuleStatus(module, ModuleStatus.State.ACTIVE, null, List.of(), true, false, false, false).restartPending()) {
            throw new AssertionError("restart pending when switching an active module off");
        }
        if (new ModuleStatus(module, ModuleStatus.State.AUTO_DISABLED, "lithium", List.of(), true, false, false, false).restartPending()) {
            throw new AssertionError("no restart for a module skipped by compatibility");
        }
        if (!new ModuleStatus(module, ModuleStatus.State.DISABLED_BY_USER, null, List.of(), false, true, false, true).restartPending()) {
            throw new AssertionError("restart pending when switching a disabled module on");
        }
    }

    private static void expect(ModuleStatus.State actual, ModuleStatus.State expected) {
        if (actual != expected) throw new AssertionError("state " + actual + " expected " + expected);
    }

    /** Every key the screen uses exists in both languages, and both files have the same keys. */
    private static void translations(Path project) throws IOException {
        Path lang = project.resolve("src/main/resources/assets/velocore/lang");
        JsonObject en = JsonParser.parseString(Files.readString(lang.resolve("en_us.json"))).getAsJsonObject();
        JsonObject uk = JsonParser.parseString(Files.readString(lang.resolve("uk_ua.json"))).getAsJsonObject();
        if (!en.keySet().equals(uk.keySet())) {
            Set<String> diff = new TreeSet<>(en.keySet());
            diff.removeAll(uk.keySet());
            Set<String> diff2 = new TreeSet<>(uk.keySet());
            diff2.removeAll(en.keySet());
            throw new AssertionError("Language files differ: only en " + diff + ", only uk " + diff2);
        }
        List<String> required = new ArrayList<>(List.of("velocore.screen.title", "velocore.screen.reset", "velocore.screen.reset.tooltip",
                "velocore.screen.notice.restart_info", "velocore.screen.notice.restart_needed", "velocore.screen.notice.config_issues",
                "velocore.screen.notice.jvm", "velocore.screen.notice.read_only", "velocore.screen.pending.on", "velocore.screen.pending.off",
                "velocore.screen.tooltip.now", "velocore.screen.tooltip.failure", "velocore.screen.tooltip.jvm",
                "velocore.screen.tooltip.conflicts", "velocore.screen.tooltip.no_conflicts", "velocore.screen.tooltip.mixins",
                "velocore.screen.tooltip.key", "velocore.screen.restart.title", "velocore.screen.restart.message",
                "velocore.screen.restart.message_in_world", "velocore.screen.restart.quit", "velocore.screen.restart.later",
                "velocore.screen.save_failed.title", "velocore.screen.save_failed.message"));
        for (String section : ModuleSelector.SECTIONS) required.add("velocore.configuration.section." + section);
        for (String module : MODULE_NAMES) {
            required.add("velocore.configuration." + module);
            required.add("velocore.configuration." + module + ".tooltip");
        }
        for (ModuleStatus.State state : ModuleStatus.State.values()) {
            String id = state.name().toLowerCase(java.util.Locale.ROOT);
            required.add("velocore.screen.state." + id);
            required.add("velocore.screen.tooltip.state." + id);
        }
        Map<String, String> missing = new LinkedHashMap<>();
        for (String key : required) {
            if (!en.has(key) || en.get(key).getAsString().isBlank()) missing.put(key, "en_us");
            if (!uk.has(key) || uk.get(key).getAsString().isBlank()) missing.put(key, "uk_ua");
        }
        if (!missing.isEmpty()) throw new AssertionError("Missing translations " + missing);
        Set<String> unused = new TreeSet<>(en.keySet());
        unused.removeAll(required);
        if (!unused.isEmpty()) throw new AssertionError("Unused translations " + unused);
    }

    /** A complete file with every key true except the given raw TOML values. */
    private static String full(Map<String, String> raw) {
        StringBuilder text = new StringBuilder();
        for (String section : ModuleSelector.SECTIONS) {
            text.append('[').append(section).append("]\n");
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                if (module.section().equals(section)) {
                    text.append(module.name()).append(" = ").append(raw.getOrDefault(module.name(), "true")).append('\n');
                }
            }
        }
        return text.toString();
    }

    private static String replace(String generated, Map<String, String> values) {
        String text = generated;
        for (var entry : values.entrySet()) {
            String before = text;
            text = text.replaceFirst("(?m)^(\\s*" + entry.getKey() + "\\s*=\\s*)true\\s*$", "$1" + entry.getValue());
            if (before.equals(text)) throw new AssertionError("Key not found in generated file: " + entry.getKey());
        }
        return text;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = new byte[a.length + b.length];
        System.arraycopy(a, 0, result, 0, a.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

}
