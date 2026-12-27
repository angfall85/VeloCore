package dev.velocore.config;

import dev.velocore.ModuleSelector;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The NeoForge STARTUP configuration {@code config/velocore-startup.toml}. NeoForge creates it with comments, backs up
 * and corrects broken or incomplete files, watches it for edits and saves changes from the settings screen. Mixins are
 * chosen earlier from the same file by {@link EarlyConfig}, so every value requires a game restart.
 */
public final class VeloCoreConfig {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");
    public static final ModConfigSpec SPEC;
    private static final Map<String, ModConfigSpec.BooleanValue> VALUES = new LinkedHashMap<>();
    private static volatile String loadError;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        for (String section : ModuleSelector.SECTIONS) {
            builder.comment(Descriptions.section(section)).translation("velocore.configuration.section." + section).push(section);
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                if (!module.section().equals(section)) continue;
                ModConfigSpec.BooleanValue value = builder.comment(Descriptions.comment(module))
                        .translation("velocore.configuration." + module.name())
                        .gameRestart()
                        .define(module.name(), EarlyConfig.RECOMMENDED);
                VALUES.put(module.name(), value);
            }
            builder.pop();
        }
        SPEC = builder.build();
    }

    private VeloCoreConfig() {}

    /** Registers the file with NeoForge. A file NeoForge cannot read or recreate must not stop the game. */
    public static void register(ModContainer container) {
        try {
            container.registerConfig(ModConfig.Type.STARTUP, SPEC, EarlyConfig.FILE_NAME);
        } catch (RuntimeException e) {
            loadError = e.getMessage() == null ? e.toString() : e.getMessage();
            LOG.error("[VeloCore] NeoForge could not load {}; the settings screen is read-only this session",
                    EarlyConfig.FILE_NAME, e);
            return;
        }
        compareWithEarlyRead();
    }

    public static boolean isLoaded() {
        return SPEC.isLoaded();
    }

    public static String loadError() {
        return loadError;
    }

    /** Values stored in the file now (NeoForge's corrected view), or null if the file is not loaded. */
    public static Map<String, Boolean> savedValues() {
        if (!SPEC.isLoaded()) return null;
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (var entry : VALUES.entrySet()) {
            // Read through a wildcard: NeoForge keeps "TRUE"/"false" strings as valid booleans, so no cast to Boolean.
            ModConfigSpec.ConfigValue<?> value = entry.getValue();
            Object raw = value.getRaw();
            Boolean parsed = EarlyConfig.interpret(raw);
            result.put(entry.getKey(), parsed != null ? parsed : EarlyConfig.RECOMMENDED);
        }
        return result;
    }

    /** Writes the given values and saves the file. Throws if the file is not loaded or cannot be written. */
    public static void save(Map<String, Boolean> values) {
        if (!SPEC.isLoaded()) throw new IllegalStateException(EarlyConfig.FILE_NAME + " is not loaded");
        for (var entry : values.entrySet()) {
            ModConfigSpec.BooleanValue value = VALUES.get(entry.getKey());
            if (value != null) value.set(entry.getValue());
        }
        SPEC.save();
    }

    /** Recommended value of every module. */
    public static Map<String, Boolean> recommended() {
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (ModuleSelector.Module module : ModuleSelector.MODULES) result.put(module.name(), EarlyConfig.RECOMMENDED);
        return result;
    }

    public static List<String> keys() {
        return List.copyOf(VALUES.keySet());
    }

    /**
     * Both readers follow the same correction rules, so after NeoForge loaded (and possibly repaired) the file, its
     * values equal the ones the mixins were selected with. A difference means the file changed in between.
     */
    private static void compareWithEarlyRead() {
        Map<String, Boolean> saved = savedValues();
        if (saved == null) return;
        EarlyConfig.Snapshot early = EarlyConfig.get();
        saved.forEach((module, value) -> {
            if (value != early.fileValue(module)) {
                LOG.warn("[VeloCore] {} changed while the game was starting: {} = {} takes effect after a restart",
                        EarlyConfig.FILE_NAME, module, value);
            }
        });
    }

    /** Comments written into the TOML file. English first, Ukrainian second. */
    public static final class Descriptions {
        private Descriptions() {}

        static String[] section(String section) {
            return switch (section) {
                case "chunks" -> new String[] {
                        " Chunk saving and world generation (server side: dedicated server and singleplayer).",
                        " Збереження чанків і генерація світу (серверна частина: виділений сервер і одиночна гра)." };
                case "entities" -> new String[] {
                        " Entity AI, points of interest and block collisions (server side).",
                        " ШІ сутностей, точки інтересу та колізії з блоками (серверна частина)." };
                case "rendering" -> new String[] {
                        " Client rendering. Ignored on a dedicated server.",
                        " Рендеринг клієнта. На виділеному сервері не використовується." };
                default -> throw new IllegalArgumentException(section);
            };
        }

        static String[] comment(ModuleSelector.Module module) {
            String[] text = switch (module.name()) {
                case "chunkPacking" -> new String[] {
                        " Packs block and biome palettes of saved chunk sections without temporary arrays. Saved data is bit-identical.",
                        " Пакує палітри блоків і біомів під час збереження чанків без тимчасових масивів. Збережені дані побітово ідентичні." };
                case "surfaceContext" -> new String[] {
                        " Reuses one lazy biome supplier per surface-rule context instead of a new one for every block column height.",
                        " Повторно використовує одне ліниве джерело біому в контексті правил поверхні замість нового на кожну висоту." };
                case "aquiferScratch" -> new String[] {
                        " Reuses one scratch value per aquifer while generating caves and water levels.",
                        " Повторно використовує одне проміжне значення водоносного шару під час генерації печер і рівнів води." };
                case "climateLookup" -> new String[] {
                        " Biome lookup in the climate tree without boxing and with a flat parameter array. Results are identical.",
                        " Пошук біому в кліматичному дереві без автобоксингу, з плоским масивом параметрів. Результати ідентичні." };
                case "materialRules" -> new String[] {
                        " Chooses the material of every generated block without a temporary iterator. Generated worlds are identical.",
                        " Вибирає матеріал кожного згенерованого блока без тимчасового ітератора. Згенеровані світи ідентичні." };
                case "surfaceSequence" -> new String[] {
                        " Checks surface rules (grass, sand, snow and others) without a temporary iterator for every sequence.",
                        " Перевіряє правила поверхні (трава, пісок, сніг та інші) без тимчасового ітератора для кожної послідовності." };
                case "jigsawJoints" -> new String[] {
                        " Assembles villages, trial chambers and other jigsaw structures without a stream for every pair of joints.",
                        " Складає села, камери випробувань та інші модульні структури без потоку даних для кожної пари з'єднань." };
                case "noiseBuffers" -> new String[] {
                        " Reuses the temporary arrays of terrain noise sums, one set per generation thread.",
                        " Повторно використовує тимчасові масиви сум шуму рельєфу, окремий набір на кожен потік генерації." };
                case "noiseWrap" -> new String[] {
                        " Prepares the noise functions of a chunk with one helper object instead of one per function.",
                        " Готує функції шуму чанка з одним допоміжним об'єктом замість окремого на кожну функцію." };
                case "aquiferSearch" -> new String[] {
                        " Finds the nearest aquifer centres of a block from a small table per aquifer cell. Water and lava are identical.",
                        " Шукає найближчі центри водоносних шарів у невеликій таблиці комірки. Вода й лава ідентичні." };
                case "beardifierBounds" -> new String[] {
                        " Skips the terrain adjustment around structures for blocks that no structure can reach.",
                        " Пропускає підгонку рельєфу під структури для блоків, до яких жодна структура не дістає." };
                case "blockCounts" -> new String[] {
                        " Counts the blocks of a loaded chunk section in an array instead of a hash map.",
                        " Рахує блоки завантаженої секції чанка в масиві замість хеш-таблиці." };
                case "brainTick" -> new String[] {
                        " Mob AI (villagers, piglins, axolotls and others) without stream allocations; vanilla behaviour order is kept.",
                        " ШІ мобів (жителі, пігліни, аксолотлі та інші) без алокацій потоків; ванільний порядок поведінок збережено." };
                case "poiScan" -> new String[] {
                        " Point-of-interest search (beds, job sites, bells) without boxing of section positions.",
                        " Пошук точок інтересу (ліжка, робочі місця, дзвони) без автобоксингу позицій секцій." };
                case "blockCollision" -> new String[] {
                        " Block collision checks of entities skip shapes that provably cannot touch the entity. Results are identical.",
                        " Перевірка колізій сутностей із блоками пропускає форми, які гарантовано не торкаються сутності. Результати ідентичні." };
                case "sectionPositions" -> new String[] {
                        " Caches render section positions instead of recomputing them for every frame.",
                        " Кешує позиції секцій рендерингу замість обчислення для кожного кадру." };
                case "skyColor" -> new String[] {
                        " Sky and fog colour blending without temporary objects. Colours are identical.",
                        " Змішування кольорів неба й туману без тимчасових об'єктів. Кольори ідентичні." };
                case "shaderSamplers" -> new String[] {
                        " Binds shader texture samplers without building sampler names for every draw call.",
                        " Прив'язує текстурні семплери шейдерів без побудови їхніх імен для кожного виклику малювання." };
                case "modelVariants" -> new String[] {
                        " Chooses weighted block model variants without iterators; the same variant as vanilla is chosen.",
                        " Вибирає зважені варіанти моделей блоків без ітераторів; вибирається той самий варіант, що й у ванілі." };
                default -> throw new IllegalArgumentException(module.name());
            };
            String skipped = module.conflicts().isEmpty() ? " Never skipped automatically. / Автоматично не пропускається."
                    : " Skipped automatically when installed / Автоматично пропускається за наявності: " + String.join(", ", module.conflicts());
            return new String[] { text[0], text[1], skipped, " Requires a game restart. / Потрібен перезапуск гри." };
        }
    }
}
