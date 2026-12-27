package velocoretest.mixin;

import java.util.Map;
import java.util.Set;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.schedule.Activity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Direct access to the behaviour map, as SmartBrainLib's BrainUtils uses it. */
@Mixin(Brain.class)
public interface BrainAccessor {
    @Accessor("availableBehaviorsByPriority")
    Map<Integer, Map<Activity, Set<BehaviorControl<?>>>> velocoretest$behaviors();
}
