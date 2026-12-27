package dev.velocore.tick;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.schedule.Activity;

/**
 * The behaviour passes of Brain in vanilla order, reading the live behaviour map on every pass without allocating.
 *
 * <p>Nothing about the map's content is remembered between passes: other mods add and remove behaviours directly in
 * Brain's map, and no vanilla method runs then that could announce it. Only the arrays are reused.
 * TreeMap.forEach and HashMap.forEach walk the entries in iterator order without creating an iterator, and
 * LinkedHashSet.toArray fills an array of the right length in iteration order. Any other Map or Set gives the same
 * result through the interface defaults, at worst with an allocation.
 *
 * <p>Like vanilla, a pass reads every map and set only when it gets there, so a behaviour that changes a later part of
 * the map affects the rest of the same pass. One instance serves one pass at a time; see {@link #busy()}.
 */
public final class BehaviorScan<E extends LivingEntity> {
    private static final BehaviorControl<?>[] EMPTY = {};

    private final BiConsumer<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> mapCollector = (priority, map) -> this.addMap(map);
    private final BiConsumer<Activity, Set<BehaviorControl<? super E>>> groupCollector = this::addGroup;

    @SuppressWarnings("unchecked")
    private Map<Activity, Set<BehaviorControl<? super E>>>[] maps = new Map[8];
    private int mapCount;
    // The groups of the priority being visited.
    private Activity[] activities = new Activity[4];
    @SuppressWarnings("unchecked")
    private Set<BehaviorControl<? super E>>[] sets = new Set[4];
    private int groupCount;
    // One array per (priority, activity) group, in visiting order; its length is the group's size at the last visit.
    private BehaviorControl<? super E>[][] copies = newArrays(16);
    private int copiesUsed;
    private BehaviorControl<? super E>[] running = newArray(8);
    private boolean busy;

    /** True while a pass of this instance runs, for example when a behaviour calls stopAll of its own brain. */
    public boolean busy() {
        return busy;
    }

    /** Brain.startEachNonRunningBehavior: the activity set is asked live for every group. */
    public void startNonRunning(Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> behaviors, Set<Activity> activeActivities,
                                ServerLevel level, E entity, long gameTime) {
        busy = true;
        try {
            collectMaps(behaviors);
            int group = 0;
            for (int m = 0; m < mapCount; m++) {
                collectGroups(maps[m]);
                for (int g = 0; g < groupCount; g++, group++) {
                    if (!activeActivities.contains(activities[g])) continue;
                    for (BehaviorControl<? super E> behavior : copy(group, sets[g])) {
                        if (behavior.getStatus() == Behavior.Status.STOPPED) {
                            behavior.tryStart(level, entity, gameTime);
                        }
                    }
                }
            }
        } finally {
            busy = false;
        }
    }

    /**
     * Brain.tickEachRunningBehavior or Brain.stopAll: first the list of all RUNNING behaviours (vanilla
     * getRunningBehaviors), then the calls on exactly that list, even if statuses change meanwhile.
     */
    public void forEachRunning(Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> behaviors,
                               ServerLevel level, E entity, long gameTime, boolean stop) {
        busy = true;
        int count = 0;
        try {
            collectMaps(behaviors);
            int group = 0;
            for (int m = 0; m < mapCount; m++) {
                collectGroups(maps[m]);
                for (int g = 0; g < groupCount; g++, group++) {
                    for (BehaviorControl<? super E> behavior : copy(group, sets[g])) {
                        if (behavior.getStatus() == Behavior.Status.RUNNING) {
                            if (count == running.length) running = Arrays.copyOf(running, count * 2);
                            running[count++] = behavior;
                        }
                    }
                }
            }
            // This pass visits every group: arrays beyond the last one belong to removed groups.
            if (group < copiesUsed) {
                Arrays.fill(copies, group, copiesUsed, null);
                copiesUsed = group;
            }
            for (int i = 0; i < count; i++) {
                if (stop) {
                    running[i].doStop(level, entity, gameTime);
                } else {
                    running[i].tickOrStop(level, entity, gameTime);
                }
            }
        } finally {
            Arrays.fill(running, 0, count, null);
            busy = false;
        }
    }

    private void collectMaps(Map<Integer, Map<Activity, Set<BehaviorControl<? super E>>>> behaviors) {
        int previous = mapCount;
        mapCount = 0;
        behaviors.forEach(mapCollector);
        if (mapCount < previous) Arrays.fill(maps, mapCount, previous, null);
    }

    private void addMap(Map<Activity, Set<BehaviorControl<? super E>>> map) {
        if (mapCount == maps.length) maps = Arrays.copyOf(maps, mapCount * 2);
        maps[mapCount++] = map;
    }

    private void collectGroups(Map<Activity, Set<BehaviorControl<? super E>>> map) {
        int previous = groupCount;
        groupCount = 0;
        map.forEach(groupCollector);
        if (groupCount < previous) Arrays.fill(sets, groupCount, previous, null);
    }

    private void addGroup(Activity activity, Set<BehaviorControl<? super E>> set) {
        if (groupCount == sets.length) {
            activities = Arrays.copyOf(activities, groupCount * 2);
            sets = Arrays.copyOf(sets, groupCount * 2);
        }
        activities[groupCount] = activity;
        sets[groupCount++] = set;
    }

    /** The current content of the set, in the group's reused array when its size has not changed. */
    private BehaviorControl<? super E>[] copy(int group, Set<BehaviorControl<? super E>> set) {
        if (group >= copies.length) copies = Arrays.copyOf(copies, group * 2);
        BehaviorControl<? super E>[] array = copies[group];
        int size = set.size();
        if (array == null || array.length != size) {
            array = newArray(size);
            copies[group] = array;
            if (group >= copiesUsed) copiesUsed = group + 1;
        }
        return size == 0 ? array : set.toArray(array);
    }

    @SuppressWarnings("unchecked")
    private static <E extends LivingEntity> BehaviorControl<? super E>[] newArray(int size) {
        return (BehaviorControl<? super E>[]) (size == 0 ? EMPTY : new BehaviorControl[size]);
    }

    @SuppressWarnings("unchecked")
    private static <E extends LivingEntity> BehaviorControl<? super E>[][] newArrays(int size) {
        return new BehaviorControl[size][];
    }
}
