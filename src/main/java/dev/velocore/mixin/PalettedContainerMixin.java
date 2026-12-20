package dev.velocore.mixin;

import dev.velocore.chunk.ChunkPackScratch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import net.minecraft.core.IdMap;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.HashMapPalette;
import net.minecraft.world.level.chunk.LinearPalette;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PaletteResize;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PalettedContainer.class)
abstract class PalettedContainerMixin<T> {
    @Shadow @Final private PaletteResize<T> dummyPaletteResize;
    @Shadow private volatile PalettedContainer.Data<T> data;
    @Shadow public abstract void acquire();
    @Shadow public abstract void release();

    @Inject(method = "pack", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$pack(IdMap<T> idMap, PalettedContainer.Strategy strategy,
                               CallbackInfoReturnable<PalettedContainerRO.PackedData<T>> cir) {
        this.acquire();
        try {
            PalettedContainer.Data<T> current = this.data;
            BitStorage storage = current.storage();
            Palette<T> palette = current.palette();
            int bits = storage.getBits();
            if (bits == 0 && strategy.calculateBitsForSerialization(idMap, 1) == 0) {
                // Vanilla returns HashMapPalette.getEntries(): a mutable ArrayList with the single value.
                List<T> entries = new ArrayList<>(1);
                entries.add(palette.valueFor(0));
                cir.setReturnValue(new PalettedContainerRO.PackedData<>(entries, Optional.empty()));
                return;
            }

            int size = strategy.size();
            ChunkPackScratch scratch = ChunkPackScratch.current();
            int[] values = scratch.dataBuffer(size);
            storage.unpack(values);

            HashMapPalette<T> packedPalette = new HashMapPalette<>(idMap, bits, this.dummyPaletteResize);
            int paletteSize = palette.getSize();
            if ((palette instanceof LinearPalette || palette instanceof HashMapPalette)
                    && paletteSize > 0 && paletteSize <= ChunkPackScratch.MAX_REMAP_PALETTE) {
                int[] remap = scratch.clearedRemap(paletteSize);
                for (int k = 0; k < size; k++) {
                    int oldId = values[k];
                    if (oldId >= 0 && oldId < paletteSize) {
                        int newId = remap[oldId];
                        if (newId < 0) {
                            newId = packedPalette.idFor(palette.valueFor(oldId));
                            remap[oldId] = newId;
                        }
                        values[k] = newId;
                    } else {
                        values[k] = packedPalette.idFor(palette.valueFor(oldId));
                    }
                }
            } else {
                int lastOld = -1;
                int lastNew = -1;
                for (int k = 0; k < size; k++) {
                    int oldId = values[k];
                    if (oldId != lastOld) {
                        lastOld = oldId;
                        lastNew = packedPalette.idFor(palette.valueFor(oldId));
                    }
                    values[k] = lastNew;
                }
            }

            int outBits = strategy.calculateBitsForSerialization(idMap, packedPalette.getSize());
            Optional<LongStream> outStorage = outBits != 0
                    ? Optional.of(Arrays.stream(new SimpleBitStorage(outBits, size, values).getRaw()))
                    : Optional.empty();
            cir.setReturnValue(new PalettedContainerRO.PackedData<>(packedPalette.getEntries(), outStorage));
        } finally {
            this.release();
        }
    }
}
