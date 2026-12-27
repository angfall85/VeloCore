package dev.velocore.mixin;

import java.util.List;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.material.MaterialRuleList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/** Called for every generated block. Holds no state of its own, so it is as thread-safe as the vanilla method. */
// Below the default priority: other mods' injectors may still target an overwritten method then.
@Mixin(value = MaterialRuleList.class, priority = 500)
abstract class MaterialRuleListMixin {
    @Shadow @Final private List<NoiseChunk.BlockStateFiller> materialRuleList;

    /**
     * @author Angfall
     * @reason The same rules in the same order, read by index instead of through a new iterator for every block.
     */
    @Overwrite
    public BlockState calculate(DensityFunction.FunctionContext context) {
        List<NoiseChunk.BlockStateFiller> rules = this.materialRuleList;
        for (int i = 0, size = rules.size(); i < size; i++) {
            BlockState state = rules.get(i).calculate(context);
            if (state != null) return state;
        }
        return null;
    }
}
