package dev.velocore.bench;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.storage.SectionStorage;

/**
 * Development probe: compares PalettedContainer.pack and PoiManager.getInChunk (optimized when their modules are
 * active) with the vanilla reference code (VanillaDataReference, copied from the local Minecraft sources by
 * gradle/vanilla-reference.gradle at build time) on live server data. Reflection is used only in this probe.
 */
final class DataProbe {
    private final ServerLevel level;
    private long containers, multiValuePalettes, globalPalettes, poiQueries, poiRecords, mismatches;
    private String firstMismatch;
    private final java.util.Map<String, Long> mismatchKinds = new java.util.HashMap<>();
    private final java.util.Map<String, String> firstByKind = new java.util.HashMap<>();

    DataProbe(ServerLevel level) {
        this.level = level;
    }

    Map<String, Object> run(int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
        try {
            Field dataField = PalettedContainer.class.getDeclaredField("data");
            dataField.setAccessible(true);
            Method getOrLoad = SectionStorage.class.getDeclaredMethod("getOrLoad", long.class);
            getOrLoad.setAccessible(true);
            IdMap<Holder<Biome>> biomes = level.registryAccess().registryOrThrow(Registries.BIOME).asHolderIdMap();
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    LevelChunk chunk = level.getChunk(cx, cz);
                    for (LevelChunkSection section : chunk.getSections()) {
                        comparePack(section.getStates(), Block.BLOCK_STATE_REGISTRY, PalettedContainer.Strategy.SECTION_STATES, dataField);
                        @SuppressWarnings("unchecked")
                        PalettedContainer<Holder<Biome>> biomeContainer = (PalettedContainer<Holder<Biome>>) section.getBiomes();
                        comparePack(biomeContainer, biomes, PalettedContainer.Strategy.SECTION_BIOMES, dataField);
                    }
                    for (PoiManager.Occupancy occupancy : PoiManager.Occupancy.values()) {
                        comparePoi(new ChunkPos(cx, cz), occupancy, getOrLoad);
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            mismatch("reflection failed: " + e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("containers", containers);
        result.put("multiValuePalettes", multiValuePalettes);
        result.put("globalPalettes", globalPalettes);
        result.put("poiQueries", poiQueries);
        result.put("poiRecords", poiRecords);
        result.put("mismatches", mismatches);
        result.put("firstMismatch", firstMismatch);
        result.put("mismatchKinds", new java.util.TreeMap<>(mismatchKinds));
        result.put("firstMismatchByKind", new java.util.TreeMap<>(firstByKind));
        return result;
    }

    private <T> void comparePack(PalettedContainer<T> container, IdMap<T> idMap, PalettedContainer.Strategy strategy,
                                 Field dataField) throws ReflectiveOperationException {
        containers++;
        @SuppressWarnings("unchecked")
        PalettedContainer.Data<T> data = (PalettedContainer.Data<T>) dataField.get(container);
        int paletteSize = data.palette().getSize();
        if (paletteSize > 1) multiValuePalettes++;
        if (data.storage().getBits() > 8) globalPalettes++;
        PalettedContainerRO.PackedData<T> expected = VanillaDataReference.pack(data, idMap, strategy);
        PalettedContainerRO.PackedData<T> actual = container.pack(idMap, strategy);
        long[] expectedRaw = expected.storage().map(LongStream::toArray).orElse(null);
        long[] actualRaw = actual.storage().map(LongStream::toArray).orElse(null);
        if (!expected.paletteEntries().equals(actual.paletteEntries()) || !Arrays.equals(expectedRaw, actualRaw)) {
            mismatch("pack differs (palette " + expected.paletteEntries().size() + " vs " + actual.paletteEntries().size()
                    + ", bits " + data.storage().getBits() + ")");
        }
        if (!(actual.paletteEntries() instanceof java.util.ArrayList)) {
            mismatch("pack palette list type " + actual.paletteEntries().getClass().getName() + " differs from vanilla ArrayList");
        }
    }

    @SuppressWarnings("unchecked")
    private void comparePoi(ChunkPos chunkPos, PoiManager.Occupancy occupancy, Method getOrLoad) {
        PoiManager poi = level.getPoiManager();
        poiQueries++;
        List<PoiRecord> expected;
        try (Stream<PoiRecord> stream = VanillaDataReference.getInChunk(level, sectionPos -> {
            try {
                return (Optional<PoiSection>) getOrLoad.invoke(poi, sectionPos);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }, (Holder<PoiType> type) -> true, chunkPos, occupancy)) {
            expected = stream.toList();
        }
        List<PoiRecord> actual;
        try (Stream<PoiRecord> stream = poi.getInChunk(type -> true, chunkPos, occupancy)) {
            actual = stream.toList();
        }
        poiRecords += expected.size();
        if (expected.size() != actual.size()) {
            mismatch("getInChunk(" + chunkPos + ", " + occupancy + ") size " + expected.size() + " vs " + actual.size());
            return;
        }
        for (int i = 0; i < expected.size(); i++) {
            if (expected.get(i) != actual.get(i)) {
                mismatch("getInChunk(" + chunkPos + ", " + occupancy + ") order differs at " + i);
                return;
            }
        }
    }

    private void mismatch(String detail) {
        mismatches++;
        if (firstMismatch == null) firstMismatch = detail;
        // Per query kind, so a compatibility run can tell which subsystem (and therefore which mod) differs.
        String kind = detail.indexOf('(') > 0 ? detail.substring(0, detail.indexOf('(')) : detail;
        if (kind.startsWith("pack")) kind = "pack";
        mismatchKinds.merge(kind, 1L, Long::sum);
        firstByKind.putIfAbsent(kind, detail);
    }
}
