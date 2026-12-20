package dev.velocore.mixin;

import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.GateBehavior;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Eliminates two Stream pipelines and four lambda allocations per tick in GateBehavior.tickOrStop and doStop. */
@Mixin(GateBehavior.class)
abstract class GateBehaviorMixin<E extends LivingEntity> {
    @Shadow @Final private ShufflingList<BehaviorControl<? super E>> behaviors;
    @Shadow @Final private Set<MemoryModuleType<?>> exitErasedMemories;
    @Shadow private Behavior.Status status;
    @Shadow public abstract void doStop(ServerLevel level, E entity, long gameTime);

    @Inject(method = "tickOrStop", at = @At("HEAD"), cancellable = true, require = 0)
    @SuppressWarnings("unchecked")
    private void velocore$tickOrStop(ServerLevel level, E entity, long gameTime, CallbackInfo ci) {
        List<ShufflingList.WeightedEntry<BehaviorControl<? super E>>> entries =
                ((ShufflingListAccessor<BehaviorControl<? super E>>) this.behaviors).velocore$entries();
        for (int i = 0; i < entries.size(); i++) {
            BehaviorControl<? super E> behavior = entries.get(i).getData();
            if (behavior.getStatus() == Behavior.Status.RUNNING) {
                behavior.tickOrStop(level, entity, gameTime);
            }
        }
        // Vanilla evaluates noneMatch(RUNNING) after all ticks, so statuses changed by later children count.
        boolean anyRunning = false;
        for (int i = 0; i < entries.size() && !anyRunning; i++) {
            anyRunning = entries.get(i).getData().getStatus() == Behavior.Status.RUNNING;
        }
        if (!anyRunning) {
            this.doStop(level, entity, gameTime);
        }
        ci.cancel();
    }

    @Inject(method = "doStop", at = @At("HEAD"), cancellable = true, require = 0)
    @SuppressWarnings("unchecked")
    private void velocore$doStop(ServerLevel level, E entity, long gameTime, CallbackInfo ci) {
        this.status = Behavior.Status.STOPPED;
        List<ShufflingList.WeightedEntry<BehaviorControl<? super E>>> entries =
                ((ShufflingListAccessor<BehaviorControl<? super E>>) this.behaviors).velocore$entries();
        for (int i = 0, n = entries.size(); i < n; i++) {
            BehaviorControl<? super E> behavior = entries.get(i).getData();
            if (behavior.getStatus() == Behavior.Status.RUNNING) {
                behavior.doStop(level, entity, gameTime);
            }
        }
        var brain = entity.getBrain();
        for (MemoryModuleType<?> memory : this.exitErasedMemories) {
            brain.eraseMemory(memory);
        }
        ci.cancel();
    }
}
