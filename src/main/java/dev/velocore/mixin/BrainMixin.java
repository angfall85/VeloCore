package dev.velocore.mixin;

import dev.velocore.tick.BehaviorScan;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.schedule.Activity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the iterators and lists of Brain's behaviour passes with reused arrays, without allocating. Order, live
 * activity checks and the RUNNING snapshot are exactly vanilla's; the behaviour map is read anew on every pass, so
 * changes other mods make directly in it take effect as in vanilla. See {@link BehaviorScan}.
 */
@Mixin(Brain.class)
abstract class BrainMixin<E extends LivingEntity> {
    @Shadow @Final private Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> availableBehaviorsByPriority;
    @Shadow @Final private Set<Activity> activeActivities;

    @Unique private BehaviorScan<E> velocore$scan;

    /** This brain's scan, or a temporary one for a pass started by a behaviour during another pass. */
    @Unique
    private BehaviorScan<E> velocore$scan() {
        BehaviorScan<E> scan = this.velocore$scan;
        if (scan == null) {
            this.velocore$scan = scan = new BehaviorScan<>();
        }
        return scan.busy() ? new BehaviorScan<>() : scan;
    }

    @Inject(method = "startEachNonRunningBehavior", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$startNonRunning(ServerLevel level, E entity, CallbackInfo ci) {
        this.velocore$scan().startNonRunning(this.availableBehaviorsByPriority, this.activeActivities, level, entity, level.getGameTime());
        ci.cancel();
    }

    @Inject(method = "tickEachRunningBehavior", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$tickRunning(ServerLevel level, E entity, CallbackInfo ci) {
        this.velocore$scan().forEachRunning(this.availableBehaviorsByPriority, level, entity, level.getGameTime(), false);
        ci.cancel();
    }

    @Inject(method = "stopAll", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$stopAll(ServerLevel level, E entity, CallbackInfo ci) {
        this.velocore$scan().forEachRunning(this.availableBehaviorsByPriority, level, entity, entity.level().getGameTime(), true);
        ci.cancel();
    }
}
