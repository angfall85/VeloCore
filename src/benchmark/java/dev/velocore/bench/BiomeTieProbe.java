package dev.velocore.bench;

import com.mojang.datafixers.util.Pair;
import com.mojang.logging.LogUtils;
import dev.velocore.Meter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Checks whether the overworld biome at given quart positions is an exact tie in vanilla's climate search
 * (-Dvelocore.biomeTie=qx,qy,qz;qx,qy,qz, seed from -Dvelocore.biomeTieSeed). Vanilla Climate.RTree.search keeps the
 * thread's previous result when another biome has the same distance, so such positions may resolve differently
 * depending on generation order. Uses only vanilla code: the noise sampler of the overworld settings and the fitness
 * of every parameter point (sum of squared Climate.Parameter distances, offset included). Writes biome-tie.json.
 */
final class BiomeTieProbe {
    private BiomeTieProbe() {}

    static void run(MinecraftServer server) {
        String spec = System.getProperty("velocore.biomeTie");
        long seed = Long.getLong("velocore.biomeTieSeed", 2101202601L);
        var access = server.registryAccess();
        NoiseGeneratorSettings settings = access.registryOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        RandomState state = RandomState.create(settings, access.lookupOrThrow(Registries.NOISE), seed);
        Climate.ParameterList<Holder<Biome>> list = access.registryOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD).parameters();
        List<Map<String, Object>> results = new ArrayList<>();
        for (String position : spec.split(";")) {
            String[] p = position.trim().split(",");
            int qx = Integer.parseInt(p[0].trim()), qy = Integer.parseInt(p[1].trim()), qz = Integer.parseInt(p[2].trim());
            Climate.TargetPoint target = state.sampler().sample(qx, qy, qz);
            TreeMap<Long, List<String>> byFitness = new TreeMap<>();
            for (Pair<Climate.ParameterPoint, Holder<Biome>> pair : list.values()) {
                Climate.ParameterPoint point = pair.getFirst();
                long fitness = square(point.temperature().distance(target.temperature()))
                        + square(point.humidity().distance(target.humidity()))
                        + square(point.continentalness().distance(target.continentalness()))
                        + square(point.erosion().distance(target.erosion()))
                        + square(point.depth().distance(target.depth()))
                        + square(point.weirdness().distance(target.weirdness()))
                        + square(point.offset());
                byFitness.computeIfAbsent(fitness, k -> new ArrayList<>()).add(pair.getSecond().unwrapKey().map(k -> k.location().toString()).orElse("?"));
            }
            var best = byFitness.firstEntry();
            var entry = new LinkedHashMap<String, Object>();
            entry.put("quart", List.of(qx, qy, qz));
            entry.put("target", List.of(target.temperature(), target.humidity(), target.continentalness(), target.erosion(), target.depth(), target.weirdness()));
            entry.put("bestFitness", best.getKey());
            entry.put("bestBiomes", best.getValue().stream().distinct().toList());
            entry.put("tie", best.getValue().stream().distinct().count() > 1);
            var second = byFitness.higherEntry(best.getKey());
            if (second != null) {
                entry.put("nextFitness", second.getKey());
                entry.put("nextBiomes", second.getValue().stream().distinct().toList());
            }
            entry.put("rtreeSearchFreshThread", list.findValue(target).unwrapKey().map(k -> k.location().toString()).orElse("?"));
            results.add(entry);
            LogUtils.getLogger().info("VeloCore biome tie probe {}: {}", position, entry);
        }
        try {
            Meter.write(server.getServerDirectory().toAbsolutePath().normalize().resolve("biome-tie.json"), Map.of("seed", seed, "positions", results));
        } catch (IOException e) {
            LogUtils.getLogger().error("VeloCore biome tie probe could not write its report", e);
        }
    }

    private static long square(long v) {
        return v * v;
    }
}
