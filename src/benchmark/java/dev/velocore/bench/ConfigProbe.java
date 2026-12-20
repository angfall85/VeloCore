package dev.velocore.bench;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import dev.velocore.ModuleSelector;
import dev.velocore.config.EarlyConfig;
import dev.velocore.config.ModuleStatus;
import dev.velocore.config.VeloCoreConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Runtime check of the configuration in a real game: the values the mixins were selected with must equal the values
 * NeoForge loaded (and possibly repaired), and the file on disk must now be complete and correct for NeoForge.
 */
final class ConfigProbe {
    private ConfigProbe() {}

    static Map<String, Object> report() {
        EarlyConfig.Snapshot early = EarlyConfig.get();
        Map<String, Boolean> saved = VeloCoreConfig.savedValues();
        List<String> failures = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("file", String.valueOf(early.file()));
        result.put("earlyFileState", early.fileState().name());
        result.put("earlyIssues", early.issues());
        Map<String, Object> earlyValues = new LinkedHashMap<>();
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            EarlyConfig.Setting setting = early.setting(module.name());
            earlyValues.put(module.name(), Map.of("enabled", setting.enabled(), "source", setting.source().name(), "file", setting.fileValue()));
        }
        result.put("early", earlyValues);
        result.put("neoForgeLoaded", saved != null);
        result.put("loadError", VeloCoreConfig.loadError());
        result.put("saved", saved);
        if (saved == null) {
            failures.add("NeoForge did not load " + EarlyConfig.FILE_NAME);
        } else {
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                if (saved.get(module.name()) != early.fileValue(module.name())) {
                    failures.add(module.name() + ": early " + early.fileValue(module.name()) + ", NeoForge " + saved.get(module.name()));
                }
            }
        }
        Path file = early.file();
        try {
            UnmodifiableConfig disk = EarlyConfig.parse(file);
            boolean correct = disk instanceof CommentedConfig commented && VeloCoreConfig.SPEC.isCorrect(commented);
            result.put("diskCorrect", correct);
            if (!correct) failures.add("file on disk is not correct for NeoForge");
            EarlyConfig.Snapshot next = EarlyConfig.read(file, null, key -> null);
            result.put("nextLaunchState", next.fileState().name());
            if (next.fileState() != EarlyConfig.FileState.OK || !next.issues().isEmpty()) failures.add("next launch would see " + next.issues());
            if (saved != null) {
                for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                    if (next.fileValue(module.name()) != saved.get(module.name())) failures.add(module.name() + ": disk differs from NeoForge");
                }
            }
            result.put("diskSize", Files.size(file));
        } catch (IOException | RuntimeException e) {
            failures.add("cannot read file on disk: " + e);
        }
        result.put("backups", backups(file));
        result.put("moduleStatus", ModuleStatus.report(ModuleStatus.all(saved)));
        result.put("failures", failures);
        result.put("ok", failures.isEmpty());
        return result;
    }

    /** NeoForge's backups: velocore-startup-N.toml.bak next to the file. */
    static List<String> backups(Path file) {
        Path dir = file.getParent();
        if (dir == null || !Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith("velocore-startup") && name.endsWith(".bak")).sorted().toList();
        } catch (IOException e) {
            return List.of("<" + e + ">");
        }
    }
}
