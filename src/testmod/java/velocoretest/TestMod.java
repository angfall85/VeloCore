package velocoretest;

import com.google.common.collect.ImmutableList;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import velocoretest.mixin.BrainAccessor;

/**
 * Development only. Changes a brain's behaviour map and the block collisions the way other mods do and checks that
 * Minecraft reacts as without VeloCore. The expected values are vanilla behaviour: the checks must also pass with all
 * VeloCore modules switched off (control run). Writes testmod.json into the game directory.
 */
@Mod("velocoretest")
public final class TestMod {
    private final List<String> failures = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private int checks;

    public TestMod() {
        NeoForge.EVENT_BUS.addListener(this::onStarted);
    }

    private void onStarted(ServerStartedEvent event) {
        ServerLevel level = event.getServer().overworld();
        boolean smartBrainLib = ModList.get().isLoaded("smartbrainlib");
        try {
            checkBrain(level, false);
            if (smartBrainLib) checkBrain(level, true);
            checkCollisions(level);
        } catch (Exception | LinkageError e) {
            LogUtils.getLogger().error("VeloCore test mod failed to run", e);
            failures.add("exception: " + e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", ModeSelector.MODE);
        result.put("smartBrainLib", smartBrainLib);
        result.put("checks", checks);
        result.put("ok", failures.isEmpty());
        result.put("failures", failures);
        try {
            Files.writeString(event.getServer().getServerDirectory().toAbsolutePath().normalize().resolve("testmod.json"),
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(result));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        LogUtils.getLogger().info("VeloCore test mod: {} checks, failures {}", checks, failures);
    }

    private void expect(String what, Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) failures.add(what + ": expected " + expected + ", got " + actual);
    }

    /** Runs until stopped from outside; every call is logged. */
    private final class Step implements BehaviorControl<LivingEntity> {
        private final String name;
        private Behavior.Status status = Behavior.Status.STOPPED;

        Step(String name) {
            this.name = name;
        }

        @Override public Behavior.Status getStatus() { return status; }

        @Override
        public boolean tryStart(ServerLevel level, LivingEntity entity, long time) {
            log.add("start " + name);
            status = Behavior.Status.RUNNING;
            return true;
        }

        @Override public void tickOrStop(ServerLevel level, LivingEntity entity, long time) { log.add("tick " + name); }

        @Override
        public void doStop(ServerLevel level, LivingEntity entity, long time) {
            log.add("stop " + name);
            status = Behavior.Status.STOPPED;
        }

        @Override public String debugString() { return name; }
    }

    private List<String> tick(Brain<Villager> brain, ServerLevel level, Villager villager) {
        log.clear();
        brain.tick(level, villager);
        return List.copyOf(log);
    }

    private static void add(Brain<Villager> brain, int priority, Activity activity, BehaviorControl<?> step, boolean viaLibrary) throws Exception {
        if (viaLibrary) {
            Class.forName("net.tslat.smartbrainlib.util.BrainUtils")
                    .getMethod("addBehaviour", Brain.class, int.class, Activity.class, BehaviorControl.class)
                    .invoke(null, brain, priority, activity, step);
        } else {
            ((BrainAccessor) brain).velocoretest$behaviors().computeIfAbsent(priority, p -> new HashMap<>())
                    .computeIfAbsent(activity, a -> new LinkedHashSet<>()).add(step);
        }
    }

    private static void remove(Villager villager, Brain<Villager> brain, int priority, Activity activity, BehaviorControl<?> step, boolean viaLibrary) throws Exception {
        if (viaLibrary) {
            Class<?> predicate = Class.forName("net.tslat.smartbrainlib.object.BrainBehaviourPredicate");
            Object same = java.lang.reflect.Proxy.newProxyInstance(predicate.getClassLoader(), new Class<?>[] {predicate},
                    (proxy, method, args) -> args[2] == step);
            Class.forName("net.tslat.smartbrainlib.util.BrainUtils").getMethod("removeBehaviour", LivingEntity.class, predicate)
                    .invoke(null, villager, same);
        } else {
            ((BrainAccessor) brain).velocoretest$behaviors().get(priority).get(activity).remove(step);
        }
    }

    private void checkBrain(ServerLevel level, boolean viaLibrary) throws Exception {
        String prefix = viaLibrary ? "SmartBrainLib " : "brain ";
        Villager villager = EntityType.VILLAGER.create(level);
        Brain<Villager> brain = new Brain<>(List.of(), List.of(), ImmutableList.of(), () -> null);
        // SmartBrainLib takes the brain from the entity.
        var field = LivingEntity.class.getDeclaredField("brain");
        field.setAccessible(true);
        field.set(villager, brain);
        brain.setCoreActivities(Set.of(Activity.CORE));
        Step a = new Step("a"), b = new Step("b"), c = new Step("c"), d = new Step("d");
        brain.addActivity(Activity.IDLE, 0, ImmutableList.of(a));
        brain.useDefaultActivity();
        expect(prefix + "vanilla start", List.of("start a", "tick a"), tick(brain, level, villager));
        add(brain, 0, Activity.IDLE, b, viaLibrary);
        expect(prefix + "added to an existing set", List.of("start b", "tick a", "tick b"), tick(brain, level, villager));
        remove(villager, brain, 0, Activity.IDLE, a, viaLibrary);
        expect(prefix + "removed while running", List.of("tick b"), tick(brain, level, villager));
        remove(villager, brain, 0, Activity.IDLE, b, viaLibrary);
        add(brain, 0, Activity.IDLE, c, viaLibrary);
        expect(prefix + "replaced, same size", List.of("start c", "tick c"), tick(brain, level, villager));
        add(brain, 5, Activity.CORE, d, viaLibrary);
        expect(prefix + "new priority and activity", List.of("start d", "tick c", "tick d"), tick(brain, level, villager));
        remove(villager, brain, 0, Activity.IDLE, c, viaLibrary);
        log.clear();
        brain.stopAll(level, villager);
        expect(prefix + "stopAll after removal", List.of("stop d"), List.copyOf(log));
        ((BrainAccessor) brain).velocoretest$behaviors().clear();
        expect(prefix + "cleared map", List.of(), tick(brain, level, villager));
    }

    private void checkCollisions(ServerLevel level) {
        level.getChunk(Ghost.POS);
        Villager villager = EntityType.VILLAGER.create(level);
        AABB ghost = new AABB(Ghost.POS).deflate(0.25);
        AABB free = ghost.move(0.0, 20.0, 0.0);
        villager.setPos(ghost.getCenter());
        boolean iterator = ModeSelector.MODE.equals("iterator");
        String prefix = "collisions(" + ModeSelector.MODE + ") ";
        expect(prefix + "getBlockCollisions", true, level.getBlockCollisions(villager, ghost).iterator().hasNext());
        for (Villager entity : new Villager[] {null, villager}) {
            String who = entity == null ? " without entity" : " with entity";
            expect(prefix + "noBlockCollision" + who, false, level.noBlockCollision(entity, ghost));
            expect(prefix + "noCollision" + who, false, level.noCollision(entity, ghost));
            expect(prefix + "noBlockCollision in free space" + who, true, level.noBlockCollision(entity, free));
            expect(prefix + "noCollision in free space" + who, true, level.noCollision(entity, free));
        }
        // Vanilla findSupportingBlock creates its own iterator and does not call getBlockCollisions.
        expect(prefix + "findSupportingBlock", iterator ? Optional.of(Ghost.POS) : Optional.<BlockPos>empty(),
                level.findSupportingBlock(villager, ghost));
    }
}
