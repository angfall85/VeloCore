package dev.velocore.mixin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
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
 * Replaces the per-tick nested map iteration of Brain with cached arrays in exact vanilla order, without allocating.
 *
 * <p>Vanilla semantics are kept exactly:
 * <ul>
 * <li>startEachNonRunningBehavior checks {@code activeActivities.contains} live for every (priority, activity)
 * group, so an activity switch made by a behavior's tryStart affects the remaining groups as in vanilla;</li>
 * <li>tickEachRunningBehavior and stopAll first snapshot the RUNNING behaviors (vanilla getRunningBehaviors) and
 * then act on exactly that snapshot, even if statuses change meanwhile.</li>
 * </ul>
 * The cache depends only on availableBehaviorsByPriority, which vanilla changes only in
 * addActivityAndRemoveMemoriesWhenStopped and removeAllBehaviors; both invalidate it before mutating.
 */
@Mixin(Brain.class)
abstract class BrainMixin<E extends LivingEntity> {
    @Shadow @Final private Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> availableBehaviorsByPriority;
    @Shadow @Final private Set<Activity> activeActivities;

    @Unique private Activity[] velocore$groupActivities;
    @Unique private BehaviorControl<? super E>[][] velocore$groupBehaviors;
    @Unique private BehaviorControl<? super E>[] velocore$allBehaviors;
    @Unique private BehaviorControl<? super E>[] velocore$snapshot;
    @Unique private boolean velocore$snapshotInUse;

    @Unique
    @SuppressWarnings("unchecked")
    private void velocore$build() {
        List<Activity> activities = new ArrayList<>();
        List<BehaviorControl<? super E>[]> groups = new ArrayList<>();
        List<BehaviorControl<? super E>> all = new ArrayList<>();
        for (Map<Activity, Set<BehaviorControl<? super E>>> byActivity : this.availableBehaviorsByPriority.values()) {
            for (Map.Entry<Activity, Set<BehaviorControl<? super E>>> entry : byActivity.entrySet()) {
                BehaviorControl<? super E>[] group = entry.getValue().toArray(new BehaviorControl[0]);
                activities.add(entry.getKey());
                groups.add(group);
                all.addAll(Arrays.asList(group));
            }
        }
        this.velocore$groupActivities = activities.toArray(new Activity[0]);
        this.velocore$groupBehaviors = groups.toArray(new BehaviorControl[0][]);
        this.velocore$allBehaviors = all.toArray(new BehaviorControl[0]);
    }

    @Unique
    private void velocore$invalidate() {
        this.velocore$groupActivities = null;
        this.velocore$groupBehaviors = null;
        this.velocore$allBehaviors = null;
    }

    @Inject(method = "addActivityAndRemoveMemoriesWhenStopped", at = @At("HEAD"), require = 0)
    private void velocore$onAddActivity(CallbackInfo ci) {
        this.velocore$invalidate();
    }

    @Inject(method = "removeAllBehaviors", at = @At("HEAD"), require = 0)
    private void velocore$onRemoveAll(CallbackInfo ci) {
        this.velocore$invalidate();
    }

    @Inject(method = "startEachNonRunningBehavior", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$startNonRunning(ServerLevel level, E entity, CallbackInfo ci) {
        long gameTime = level.getGameTime();
        if (this.velocore$groupBehaviors == null) this.velocore$build();
        Activity[] activities = this.velocore$groupActivities;
        BehaviorControl<? super E>[][] groups = this.velocore$groupBehaviors;
        for (int g = 0; g < groups.length; g++) {
            if (this.activeActivities.contains(activities[g])) {
                for (BehaviorControl<? super E> behavior : groups[g]) {
                    if (behavior.getStatus() == Behavior.Status.STOPPED) {
                        behavior.tryStart(level, entity, gameTime);
                    }
                }
            }
        }
        ci.cancel();
    }

    @Inject(method = "tickEachRunningBehavior", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$tickRunning(ServerLevel level, E entity, CallbackInfo ci) {
        long gameTime = level.getGameTime();
        this.velocore$forEachRunning(level, entity, gameTime, false);
        ci.cancel();
    }

    @Inject(method = "stopAll", at = @At("HEAD"), cancellable = true, require = 0)
    private void velocore$stopAll(ServerLevel level, E entity, CallbackInfo ci) {
        long gameTime = entity.level().getGameTime();
        this.velocore$forEachRunning(level, entity, gameTime, true);
        ci.cancel();
    }

    /** Vanilla getRunningBehaviors() snapshot followed by tickOrStop/doStop on each, using a reusable array. */
    @Unique
    @SuppressWarnings("unchecked")
    private void velocore$forEachRunning(ServerLevel level, E entity, long gameTime, boolean stop) {
        if (this.velocore$allBehaviors == null) this.velocore$build();
        BehaviorControl<? super E>[] all = this.velocore$allBehaviors;
        boolean reuse = !this.velocore$snapshotInUse;
        BehaviorControl<? super E>[] running = reuse ? this.velocore$snapshot : null;
        if (running == null || running.length < all.length) {
            running = new BehaviorControl[all.length];
            if (reuse) this.velocore$snapshot = running;
        }
        int count = 0;
        for (BehaviorControl<? super E> behavior : all) {
            if (behavior.getStatus() == Behavior.Status.RUNNING) running[count++] = behavior;
        }
        if (reuse) this.velocore$snapshotInUse = true;
        try {
            for (int i = 0; i < count; i++) {
                if (stop) {
                    running[i].doStop(level, entity, gameTime);
                } else {
                    running[i].tickOrStop(level, entity, gameTime);
                }
            }
        } finally {
            Arrays.fill(running, 0, count, null);
            if (reuse) this.velocore$snapshotInUse = false;
        }
    }
}
