package dev.velocore.config;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.io.ParsingException;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.electronwill.nightconfig.toml.TomlParser;
import dev.velocore.ModuleSelector;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.neoforged.fml.loading.FMLConfig;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads {@code config/velocore-startup.toml} before any mixin is selected, i.e. before mod constructors run and
 * before NeoForge itself opens the file. The rules reproduce how NeoForge's ConfigTracker and ModConfigSpec load and
 * correct the same file, so the modules chosen here always match the values NeoForge keeps afterwards:
 * <ul>
 * <li>missing file: {@code defaultconfigs/velocore-startup.toml} if present, otherwise the recommended values;</li>
 * <li>unreadable or unparsable file: NeoForge backs it up and recreates it from the same source, so the same values;</li>
 * <li>missing key, missing section or invalid value: the recommended value of that key (ModConfigSpec#correct);</li>
 * <li>a boolean or the strings "true"/"false" in any case are valid, exactly like ModConfigSpec's boolean validator.</li>
 * </ul>
 * Only java.base, NightConfig and FML loader classes are used: no Minecraft or NeoForge game classes are loaded here.
 */
public final class EarlyConfig {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");
    public static final String FILE_NAME = "velocore-startup.toml";
    /** Recommended value of every module: all verified optimizations on. */
    public static final boolean RECOMMENDED = true;

    /** Where the value applied in this session came from. */
    public enum Source { RECOMMENDED, FILE, DEFAULT_CONFIGS, JVM }

    /** State of the configuration file as read before NeoForge loaded it. */
    public enum FileState { MISSING, OK, NEEDS_CORRECTION, UNREADABLE }

    /** One module's value for this session. */
    public record Setting(boolean enabled, Source source, boolean fileValue) {}

    /** Immutable result of the early read. */
    public record Snapshot(Path file, FileState fileState, Map<String, Setting> settings, List<String> issues) {
        public Setting setting(String module) {
            Setting setting = settings.get(module);
            return setting != null ? setting : new Setting(RECOMMENDED, Source.RECOMMENDED, RECOMMENDED);
        }

        /** Value from the file (after NeoForge's correction rules), ignoring JVM overrides. */
        public boolean fileValue(String module) {
            return setting(module).fileValue();
        }
    }

    private static volatile Snapshot snapshot;

    private EarlyConfig() {}

    /** The snapshot used for every mixin decision of this session; read once. */
    public static Snapshot get() {
        Snapshot result = snapshot;
        if (result == null) {
            synchronized (EarlyConfig.class) {
                result = snapshot;
                if (result == null) {
                    result = readSafely();
                    snapshot = result;
                    log(result);
                }
            }
        }
        return result;
    }

    private static Snapshot readSafely() {
        Path file = null;
        try {
            file = FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
            Path defaults = FMLPaths.GAMEDIR.get().resolve(FMLConfig.defaultConfigPath()).resolve(FILE_NAME);
            return read(file, defaults, System::getProperty);
        } catch (RuntimeException | LinkageError e) {
            // Never let configuration problems stop the game: fall back to the recommended values.
            Map<String, Setting> settings = new LinkedHashMap<>();
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                settings.put(module.name(), new Setting(RECOMMENDED, Source.RECOMMENDED, RECOMMENDED));
            }
            return new Snapshot(file, FileState.UNREADABLE, Map.copyOf(settings),
                    List.of("Configuration could not be read (" + e + "); recommended values are used"));
        }
    }

    /**
     * Pure function used by the game and by the offline tests.
     *
     * @param file        the configuration file
     * @param defaults    the modpack default file NeoForge copies when the configuration file is missing or broken
     * @param properties  system property lookup for {@code -Dvelocore.<module>} overrides
     */
    public static Snapshot read(Path file, Path defaults, Function<String, String> properties) {
        List<String> issues = new ArrayList<>();
        FileState state;
        UnmodifiableConfig values = null;
        boolean fromDefaults = false;
        if (!Files.exists(file)) {
            state = FileState.MISSING;
            values = parseDefaults(defaults, issues);
            fromDefaults = values != null;
        } else {
            try {
                values = parse(file);
                state = isComplete(values) ? FileState.OK : FileState.NEEDS_CORRECTION;
            } catch (IOException | ParsingException e) {
                state = FileState.UNREADABLE;
                issues.add("Cannot read " + file.getFileName() + " (" + describe(e) + "); NeoForge will back it up and recreate it, "
                        + "so recommended values are used");
                values = parseDefaults(defaults, issues);
                fromDefaults = values != null;
            }
        }
        if (values != null) {
            for (String section : ModuleSelector.SECTIONS) {
                Object table = values.getRaw(List.of(section));
                if (table != null && !(table instanceof UnmodifiableConfig)) {
                    issues.add("[" + section + "] is not a table (" + render(table) + "); recommended values are used for it");
                }
            }
        }
        Map<String, Setting> settings = new LinkedHashMap<>();
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            Object raw = values == null ? null : value(values, module.section(), module.name());
            Boolean parsed = interpret(raw);
            boolean fileValue;
            Source source;
            if (parsed != null) {
                fileValue = parsed;
                source = fromDefaults ? Source.DEFAULT_CONFIGS : Source.FILE;
            } else {
                fileValue = RECOMMENDED;
                source = Source.RECOMMENDED;
                if (raw != null) {
                    issues.add("Invalid value " + module.section() + "." + module.name() + " = " + render(raw)
                            + " (expected true or false); recommended value " + RECOMMENDED + " is used");
                }
            }
            boolean enabled = fileValue;
            String property = properties.apply("velocore." + module.name());
            if (property != null) {
                Boolean override = interpret(property);
                if (override != null) {
                    enabled = override;
                    source = Source.JVM;
                } else {
                    issues.add("Ignored -Dvelocore." + module.name() + "=" + property + " (expected true or false)");
                }
            }
            settings.put(module.name(), new Setting(enabled, source, fileValue));
        }
        return new Snapshot(file, state, Map.copyOf(settings), List.copyOf(issues));
    }

    /** ModConfigSpec's boolean validator accepts Boolean and the strings "true"/"false" ignoring case. */
    public static Boolean interpret(Object raw) {
        if (raw instanceof Boolean b) return b;
        if (raw instanceof String s) {
            if (s.equalsIgnoreCase("true")) return Boolean.TRUE;
            if (s.equalsIgnoreCase("false")) return Boolean.FALSE;
        }
        return null;
    }

    static Object value(UnmodifiableConfig config, String section, String key) {
        Object table = config.getRaw(List.of(section));
        return table instanceof UnmodifiableConfig inner ? inner.getRaw(List.of(key)) : null;
    }

    private static boolean isComplete(UnmodifiableConfig config) {
        for (ModuleSelector.Module module : ModuleSelector.MODULES) {
            if (interpret(value(config, module.section(), module.name())) == null) return false;
        }
        return true;
    }

    private static UnmodifiableConfig parseDefaults(Path defaults, List<String> issues) {
        if (defaults == null || !Files.exists(defaults)) return null;
        try {
            return parse(defaults);
        } catch (IOException | ParsingException e) {
            issues.add("Cannot read modpack defaults " + defaults + " (" + describe(e) + "); recommended values are used");
            return null;
        }
    }

    /** Same reader as NeoForge's ConfigTracker: UTF-8, TomlParser, ParsingMode.REPLACE. */
    public static UnmodifiableConfig parse(Path path) throws IOException {
        Config config = TomlFormat.newConfig();
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            new TomlParser().parse(reader, config, ParsingMode.REPLACE);
        }
        return config;
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null ? "" : ": " + escape(message));
    }

    private static String render(Object raw) {
        String text = escape(raw instanceof String s ? '"' + s + '"' : String.valueOf(raw));
        return text.length() > 40 ? text.substring(0, 40) + "..." : text;
    }

    /** One log line and one tooltip line per issue: control characters are shown escaped, long texts are cut. */
    static String escape(String text) {
        StringBuilder out = new StringBuilder(Math.min(text.length(), 200));
        for (int i = 0; i < text.length() && out.length() < 200; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (Character.isISOControl(c)) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.length() >= 200 ? out + "..." : out.toString();
    }

    private static void log(Snapshot snapshot) {
        LOG.info("[VeloCore] Configuration {} ({})", snapshot.file(), snapshot.fileState());
        for (String issue : snapshot.issues()) LOG.warn("[VeloCore] Configuration: {}", issue);
    }
}
