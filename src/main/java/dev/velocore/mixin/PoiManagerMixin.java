package dev.velocore.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Avoids 5-stage Stream pipelines, boxed Integer, and SectionPos allocations per chunk during villager POI scans. */
@Mixin(PoiManager.class)
abstract class PoiManagerMixin extends SectionStorage<PoiSection> {
    private PoiManagerMixin() {
        super(null, null, null, null, null, null);
    }

    @Inject(method = "getInChunk", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$getInChunk(Predicate<Holder<PoiType>> typePredicate, ChunkPos chunkPos,
                                     PoiManager.Occupancy occupancy, CallbackInfoReturnable<Stream<PoiRecord>> cir) {
        LevelHeightAccessor height = this.levelHeightAccessor;
        int minSection = height.getMinSection();
        int maxSection = height.getMaxSection();
        int cx = chunkPos.x;
        int cz = chunkPos.z;

        PoiSection first = null;
        List<PoiSection> multiple = null;

        for (int sy = minSection; sy < maxSection; sy++) {
            Optional<PoiSection> opt = this.getOrLoad(SectionPos.asLong(cx, sy, cz));
            if (opt.isPresent()) {
                PoiSection section = opt.get();
                if (first == null) {
                    first = section;
                } else {
                    if (multiple == null) {
                        multiple = new ArrayList<>(4);
                        multiple.add(first);
                    }
                    multiple.add(section);
                }
            }
        }

        if (first == null) {
            cir.setReturnValue(Stream.empty());
        } else if (multiple == null) {
            cir.setReturnValue(first.getRecords(typePredicate, occupancy));
        } else {
            cir.setReturnValue(multiple.stream().flatMap(s -> s.getRecords(typePredicate, occupancy)));
        }
    }
}
