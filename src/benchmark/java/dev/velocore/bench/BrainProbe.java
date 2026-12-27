package dev.velocore.bench;

import com.google.common.collect.ImmutableList;
import com.mojang.datafixers.util.Pair;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;

/**
 * Development probe: drives a real Brain and the vanilla reference (VanillaBrainReference, copied from the local
 * Minecraft sources by gradle/vanilla-reference.gradle) through the same random history and compares every call the
 * behaviours receive. The history changes the behaviour map through Brain's own methods and directly, as other mods
 * do, between ticks and from inside a behaviour. Only changes for which vanilla is defined are made: a behaviour never
 * changes the map or set vanilla is iterating at that moment (ConcurrentModificationException). Reflection is used
 * only in this probe.
 */
final class BrainProbe {
    private static final Activity[] ACTIVITIES = {Activity.CORE, Activity.IDLE, Activity.WORK, Activity.PANIC, Activity.REST};
    private static final int PRIORITIES = 6;

    private final ServerLevel level;
    private final Villager villager;
    private long histories, ticks, calls, directChanges, nestedChanges, nestedStops, mismatches;
    private String firstMismatch;

    BrainProbe(ServerLevel level) {
        this.level = level;
        this.villager = EntityType.VILLAGER.create(level);
    }

    Map<String, Object> run(int count) {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            for (int i = 0; i < count; i++) history(0x5EED_B4A1L + i);
            result.put("histories", histories);
            result.put("ticks", ticks);
            result.put("behaviorCalls", calls);
            result.put("directChanges", directChanges);
            result.put("changesInsideBehaviors", nestedChanges);
            result.put("nestedStopAll", nestedStops);
            result.put("allocation", allocation());
        } catch (ReflectiveOperationException e) {
            mismatch("probe error: " + e);
        }
        result.put("mismatches", mismatches);
        result.put("firstMismatch", firstMismatch);
        return result;
    }

    /** One of the two brains with its own behaviour instances and its own log. */
    private final class Side {
        final Brain<Villager> brain;
        final VanillaBrainReference<Villager> reference;
        final Map<Integer, Map<Activity, Set<BehaviorControl<? super Villager>>>> map;
        final Set<Activity> active;
        final List<String> log = new ArrayList<>();
        final Map<Integer, Step> steps = new HashMap<>();
        final long seed;
        int depth;

        @SuppressWarnings("unchecked")
        Side(boolean real, long seed) throws ReflectiveOperationException {
            this.seed = seed;
            if (real) {
                brain = new Brain<>(List.of(), List.of(), ImmutableList.of(), () -> null);
                reference = null;
                Field field = Brain.class.getDeclaredField("availableBehaviorsByPriority");
                field.setAccessible(true);
                map = (Map<Integer, Map<Activity, Set<BehaviorControl<? super Villager>>>>) field.get(brain);
                active = brain.getActiveActivities();
            } else {
                brain = null;
                map = new TreeMap<>();
                active = new HashSet<>();
                reference = new VanillaBrainReference<>(map, active);
            }
        }

        Step step(int id) {
            return steps.computeIfAbsent(id, i -> new Step(this, i));
        }

        void tick() {
            if (brain != null) {
                brain.tick(level, villager);
            } else {
                reference.startEachNonRunningBehavior(level, villager);
                reference.tickEachRunningBehavior(level, villager);
            }
        }

        void stopAll() {
            if (brain != null) brain.stopAll(level, villager);
            else reference.stopAll(level, villager);
        }

        void add(int priority, Activity activity, int id) {
            map.computeIfAbsent(priority, p -> new HashMap<>()).computeIfAbsent(activity, a -> new LinkedHashSet<>()).add(step(id));
        }

        /** Applies one change between ticks; the same random numbers give the same change on both sides. */
        void change(Random random) {
            int priority = random.nextInt(PRIORITIES);
            Activity activity = ACTIVITIES[random.nextInt(ACTIVITIES.length)];
            int id = random.nextInt(40);
            int pick = random.nextInt(8);
            int kind = random.nextInt(100);
            Map<Activity, Set<BehaviorControl<? super Villager>>> byActivity = map.get(priority);
            Set<BehaviorControl<? super Villager>> set = byActivity == null ? null : byActivity.get(activity);
            if (kind < 15) {
                if (brain != null) brain.addActivity(activity, ImmutableList.of(Pair.of(priority, step(id))));
                else add(priority, activity, id);
            } else if (kind < 45) {
                add(priority, activity, id);
            } else if (kind < 65) {
                if (set != null) removeNth(set, pick);
            } else if (kind < 80) {
                // Same number of behaviours before and after: a size comparison alone would miss it.
                if (set != null && !set.isEmpty() && !set.contains(step(id))) {
                    removeNth(set, pick);
                    set.add(step(id));
                }
            } else if (kind < 86) {
                if (byActivity != null) byActivity.remove(activity);
            } else if (kind < 90) {
                map.remove(priority);
            } else if (kind < 91) {
                if (brain != null) brain.removeAllBehaviors();
                else map.clear();
            } else {
                if (!active.remove(activity)) active.add(activity);
            }
        }

        private void removeNth(Set<BehaviorControl<? super Villager>> set, int n) {
            if (set.isEmpty()) return;
            var iterator = set.iterator();
            for (int i = n % set.size(); i > 0; i--) iterator.next();
            iterator.next();
            iterator.remove();
        }

        /** A change made by a running behaviour, limited to priorities other than the one being iterated. */
        void nested(Step step, Random random) {
            int kind = random.nextInt(100);
            if (kind < 70) return;
            int priority = random.nextInt(PRIORITIES);
            Activity activity = ACTIVITIES[random.nextInt(ACTIVITIES.length)];
            int id = random.nextInt(40);
            boolean count = brain != null;
            if (kind < 80) {
                Map<Activity, Set<BehaviorControl<? super Villager>>> byActivity = map.get(priority);
                if (byActivity == null || holds(byActivity, step)) return;
                byActivity.computeIfAbsent(activity, a -> new LinkedHashSet<>()).add(step(id));
                if (count) nestedChanges++;
            } else if (kind < 88) {
                Map<Activity, Set<BehaviorControl<? super Villager>>> byActivity = map.get(priority);
                if (byActivity == null || holds(byActivity, step) || !byActivity.containsKey(activity)) return;
                removeNth(byActivity.get(activity), id);
                if (count) nestedChanges++;
            } else if (kind < 96) {
                if (!active.remove(activity)) active.add(activity);
            } else if (depth == 0) {
                depth++;
                stopAll();
                depth--;
                if (count) nestedStops++;
            }
        }

        private boolean holds(Map<Activity, Set<BehaviorControl<? super Villager>>> byActivity, Step step) {
            for (var set : byActivity.values()) {
                if (set.contains(step)) return true;
            }
            return false;
        }
    }

    /** A behaviour whose reactions depend only on its id and its number of calls. */
    private static final class Step implements BehaviorControl<LivingEntity> {
        private final Side side;
        private final int id;
        private final Random random;
        private Behavior.Status status = Behavior.Status.STOPPED;

        Step(Side side, int id) {
            this.side = side;
            this.id = id;
            this.random = new Random(side.seed * 31 + id);
        }

        @Override public Behavior.Status getStatus() { return status; }

        @Override
        public boolean tryStart(ServerLevel level, LivingEntity entity, long time) {
            boolean starts = random.nextInt(3) > 0;
            side.log.add("start" + id + starts);
            if (starts) status = Behavior.Status.RUNNING;
            side.nested(this, random);
            return starts;
        }

        @Override
        public void tickOrStop(ServerLevel level, LivingEntity entity, long time) {
            side.log.add("tick" + id);
            if (random.nextInt(4) == 0) doStop(level, entity, time);
            else side.nested(this, random);
        }

        @Override
        public void doStop(ServerLevel level, LivingEntity entity, long time) {
            side.log.add("stop" + id);
            status = Behavior.Status.STOPPED;
        }

        @Override public String debugString() { return "step" + id; }
    }

    private void history(long seed) throws ReflectiveOperationException {
        Side real = new Side(true, seed);
        Side vanilla = new Side(false, seed);
        Random realRandom = new Random(seed);
        Random vanillaRandom = new Random(seed);
        histories++;
        for (int i = 0; i < 12; i++) {
            real.change(realRandom);
            vanilla.change(vanillaRandom);
        }
        for (Activity activity : ACTIVITIES) {
            real.active.add(activity);
            vanilla.active.add(activity);
        }
        for (int tick = 0; tick < 60; tick++) {
            for (int i = realRandom.nextInt(3), n = vanillaRandom.nextInt(3); i > 0; i--) {
                real.change(realRandom);
                vanilla.change(vanillaRandom);
                directChanges++;
            }
            real.tick();
            vanilla.tick();
            if (tick % 20 == 19) {
                real.stopAll();
                vanilla.stopAll();
            }
            ticks++;
            calls += vanilla.log.size();
            if (!real.log.equals(vanilla.log)) {
                mismatch("seed " + seed + " tick " + tick + ": expected " + vanilla.log + ", got " + real.log);
                return;
            }
            real.log.clear();
            vanilla.log.clear();
        }
    }

    /** A behaviour that is always running and does nothing. */
    private static final class Idle implements BehaviorControl<LivingEntity> {
        @Override public Behavior.Status getStatus() { return Behavior.Status.RUNNING; }
        @Override public boolean tryStart(ServerLevel level, LivingEntity entity, long time) { return true; }
        @Override public void tickOrStop(ServerLevel level, LivingEntity entity, long time) {}
        @Override public void doStop(ServerLevel level, LivingEntity entity, long time) {}
        @Override public String debugString() { return "idle"; }
    }

    /** Bytes and nanoseconds per stopAll with 60 behaviours: the pass alone, without memories and sensors. */
    private Map<String, Object> allocation() throws ReflectiveOperationException {
        ThreadMXBean threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        Side real = new Side(true, 1);
        Side vanilla = new Side(false, 1);
        for (int i = 0; i < 60; i++) {
            for (Side side : List.of(real, vanilla)) {
                side.map.computeIfAbsent(i % 12, p -> new HashMap<>())
                        .computeIfAbsent(ACTIVITIES[i % ACTIVITIES.length], a -> new LinkedHashSet<>()).add(new Idle());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        int rounds = 20_000;
        for (int pass = 0; pass < 3; pass++) {
            for (Side side : List.of(real, vanilla)) {
                long bytes = threads.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                for (int i = 0; i < rounds; i++) side.stopAll();
                long ns = System.nanoTime() - start;
                bytes = threads.getCurrentThreadAllocatedBytes() - bytes;
                String name = side.brain != null ? "brain" : "vanilla";
                result.put(name + "BytesPerPass", bytes / (double) rounds);
                result.put(name + "NsPerPass", ns / (double) rounds);
            }
        }
        return result;
    }

    private void mismatch(String detail) {
        mismatches++;
        if (firstMismatch == null) firstMismatch = detail;
    }
}
