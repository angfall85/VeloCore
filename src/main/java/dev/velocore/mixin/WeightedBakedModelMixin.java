package dev.velocore.mixin;

import dev.velocore.client.RenderSupport;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.WeightedEntry;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Weighted (randomly rotated/varied) block models are queried 7 times per block during meshing. Vanilla selects the
 * variant through WeightedRandom.getWeightedItem, which allocates an iterator, two Optionals and a capturing lambda per
 * query. The same selection is done here with an indexed loop: one nextLong() call, the same index arithmetic and the
 * same variant, so the RandomSource state and the returned quads are identical to vanilla.
 */
@Mixin(WeightedBakedModel.class)
abstract class WeightedBakedModelMixin {
    @Shadow @Final private int totalWeight;
    @Shadow @Final private List<WeightedEntry.Wrapper<BakedModel>> list;

    @Unique
    private WeightedEntry.Wrapper<BakedModel> velocore$select(RandomSource random) {
        // identical to vanilla: one nextLong(), Math.abs((int) value) % totalWeight
        return RenderSupport.selectVariant(this.list, Math.abs((int) random.nextLong()) % this.totalWeight);
    }

    @Inject(method = "getQuads(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/util/RandomSource;Lnet/neoforged/neoforge/client/model/data/ModelData;Lnet/minecraft/client/renderer/RenderType;)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$getQuads(BlockState state, Direction direction, RandomSource random, ModelData data, RenderType renderType,
                                   CallbackInfoReturnable<List<BakedQuad>> cir) {
        WeightedEntry.Wrapper<BakedModel> entry = velocore$select(random);
        // vanilla: Optional.of(entry).map(e -> e.data().getQuads(...)): a null data() throws exactly as in vanilla
        List<BakedQuad> quads = entry == null ? null : entry.data().getQuads(state, direction, random, data, renderType);
        // Optional.map(...).orElse(...) in vanilla also turns a null result into the fallback.
        cir.setReturnValue(quads == null ? Collections.emptyList() : quads);
    }

    @Inject(method = "getRenderTypes", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$getRenderTypes(BlockState state, RandomSource random, ModelData data,
                                         CallbackInfoReturnable<ChunkRenderTypeSet> cir) {
        WeightedEntry.Wrapper<BakedModel> entry = velocore$select(random);
        ChunkRenderTypeSet types = entry == null ? null : entry.data().getRenderTypes(state, random, data);
        cir.setReturnValue(types == null ? ChunkRenderTypeSet.none() : types);
    }
}
