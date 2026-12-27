package dev.velocore.bench;

import com.mojang.logging.LogUtils;
import com.sun.management.ThreadMXBean;
import dev.velocore.MemoryProbe;
import dev.velocore.Meter;
import dev.velocore.MixinAudit;
import dev.velocore.ModuleSelector;
import dev.velocore.Stats;
import dev.velocore.VeloCore;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Development benchmark only (excluded from JAR). Exercises dense mobs, AI, pathfinding, collisions, hoppers, furnaces, items, and redstone on a dedicated server. */
@Mod(value = VeloCore.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class ServerTickBenchmark {
    private static final int WARMUP_TICKS = 100;
    // 600 by default; long stress runs pass -Dvelocore.serverBenchTicks (heap is sampled every 20 ticks).
    private static final int MEASURE_TICKS = Integer.getInteger("velocore.serverBenchTicks", 600);

    private final String id = System.getProperty("velocore.serverBench");
    private final MemoryProbe memory = new MemoryProbe();
    private final ThreadMXBean threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private final long[] tickNs = new long[MEASURE_TICKS];
    private final List<MemoryProbe.Point> memPoints = new ArrayList<>(64);
    private final List<BlockPos> targetChests = new ArrayList<>();
    private final List<BlockPos> furnaces = new ArrayList<>();
    private final List<Mob> trackedMobs = new ArrayList<>();
    private final List<Vec3> initialMobPos = new ArrayList<>();
    private final List<BlockPos> pistons = new ArrayList<>();

    private int tickIndex;
    private long tickStart, firstTick, lastTick, windowStartNs, startEpochMs;
    private long startServerAlloc, startTotalAlloc;
    private MemoryProbe.Gc initialGc;
    private int pistonChanges;
    private boolean lastPistonExtended;
    private boolean clockSeen, clockExtended;
    private int firstClockChange = -1, lastClockChange = -1;
    private final java.util.TreeMap<Integer, Integer> clockIntervals = new java.util.TreeMap<>();
    private boolean setupDone, finished;
    private int baseY;

    public ServerTickBenchmark() {
        if (id == null) return;
        memory.sample(0);
        NeoForge.EVENT_BUS.addListener(this::onStarted);
        NeoForge.EVENT_BUS.addListener(this::beforeTick);
        NeoForge.EVENT_BUS.addListener(this::afterTick);
    }

    private void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (System.getProperty("velocore.biomeTie") != null) BiomeTieProbe.run(server);
        ServerLevel level = server.overworld();
        var rules = level.getGameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
        level.setDayTime(6000);
        level.setWeatherParameters(60000, 0, false, false);

        for (int cx = -2; cx <= 3; cx++) {
            for (int cz = -2; cz <= 2; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }

        baseY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        buildMobArenas(level, baseY);
        buildHopperAndFurnaceFarm(level, baseY);
        buildRedstoneClock(level, baseY);
        setupDone = true;
        LogUtils.getLogger().info("VeloCore server benchmark '{}' arena ready: mobs={}, chests={}, furnaces={}, pistons={}",
                id, trackedMobs.size(), targetChests.size(), furnaces.size(), pistons.size());
    }

    private void buildMobArenas(ServerLevel level, int y) {
        // Clear & pave 34x34 arena with stone floor and stone walls.
        for (int x = -17; x <= 17; x++) {
            for (int z = -17; z <= 17; z++) {
                level.setBlock(new BlockPos(x, y - 1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int dy = 0; dy <= 5; dy++) {
                    level.setBlock(new BlockPos(x, y + dy, z), Blocks.AIR.defaultBlockState(), 2);
                }
                boolean outer = Math.abs(x) == 17 || Math.abs(z) == 17;
                boolean divider = x == 0 || z == 0;
                if (outer || divider) {
                    for (int dy = 0; dy <= 2; dy++) {
                        level.setBlock(new BlockPos(x, y + dy, z),
                                (divider && dy == 1 ? Blocks.GLASS : Blocks.STONE_BRICKS).defaultBlockState(), 2);
                    }
                }
            }
        }
        // Roof over hostile pens (x < 0) so undead mobs do not burn.
        for (int x = -17; x <= 0; x++) {
            for (int z = -17; z <= 17; z++) {
                level.setBlock(new BlockPos(x, y + 4, z), Blocks.STONE_SLAB.defaultBlockState(), 2);
            }
        }
        // Place workstations + beds inside villager quadrant (x > 0, z > 0) to trigger Brain POI sensors & pathing.
        for (int i = 0; i < 6; i++) {
            level.setBlock(new BlockPos(3 + i * 2, y, 3), Blocks.COMPOSTER.defaultBlockState(), 2);
            level.setBlock(new BlockPos(3 + i * 2, y, 13), Blocks.BARREL.defaultBlockState(), 2);
        }

        // 48 Villagers (Brain, sensors, POI, pathfinding, entity pushing)
        spawnGrid(level, EntityType.VILLAGER, 48, 2, 15, 4, 12, y);
        // 24 Cows + 24 Sheep (GoalSelector, strolling, collisions)
        spawnGrid(level, EntityType.COW, 24, 2, 15, -15, -9, y);
        spawnGrid(level, EntityType.SHEEP, 24, 2, 15, -8, -2, y);
        // 32 Zombies + 32 Skeletons (hostile targeting across glass divider + pathfinding)
        spawnGrid(level, EntityType.ZOMBIE, 32, -15, -2, 2, 15, y);
        spawnGrid(level, EntityType.SKELETON, 32, -15, -2, -15, -2, y);
        // 4 Iron Golems in villager/animal quadrants to sustain hostile targeting without direct kills
        spawnGrid(level, EntityType.IRON_GOLEM, 2, 2, 4, 5, 11, y);
        spawnGrid(level, EntityType.IRON_GOLEM, 2, 2, 4, -11, -5, y);
    }

    private <T extends Mob> void spawnGrid(ServerLevel level, EntityType<T> type, int count,
                                           int minX, int maxX, int minZ, int maxZ, int y) {
        int spanX = Math.max(1, maxX - minX + 1);
        int spanZ = Math.max(1, maxZ - minZ + 1);
        for (int i = 0; i < count; i++) {
            T mob = type.create(level);
            if (mob == null) continue;
            double mx = minX + (i % spanX) + 0.5;
            double mz = minZ + ((i / spanX) % spanZ) + 0.5;
            mob.moveTo(mx, y, mz, (i * 37) % 360, 0);
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            trackedMobs.add(mob);
            initialMobPos.add(mob.position());
        }
    }

    private void buildHopperAndFurnaceFarm(ServerLevel level, int y) {
        // Pave farm platform x = 20..42, z = -17..14
        for (int x = 20; x <= 42; x++) {
            for (int z = -17; z <= 14; z++) {
                level.setBlock(new BlockPos(x, y - 1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(new BlockPos(x, y + dy, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        // 4 hopper chains x 16 hoppers = 64 hoppers feeding source chests -> target chests
        for (int line = 0; line < 4; line++) {
            int z = -12 + line * 3;
            BlockPos srcPos = new BlockPos(21, y + 1, z);
            level.setBlock(srcPos, Blocks.CHEST.defaultBlockState(), 2);
            if (level.getBlockEntity(srcPos) instanceof ChestBlockEntity chest) {
                for (int s = 0; s < 9; s++) chest.setItem(s, new ItemStack(Items.COBBLESTONE, 64));
            }
            for (int h = 0; h < 16; h++) {
                BlockPos hp = new BlockPos(21 + h, y, z);
                level.setBlock(hp, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST), 2);
            }
            BlockPos dstPos = new BlockPos(37, y, z);
            level.setBlock(dstPos, Blocks.CHEST.defaultBlockState(), 2);
            targetChests.add(dstPos);
        }

        // 32 active Furnaces smelting raw iron with coal
        for (int i = 0; i < 32; i++) {
            int x = 21 + (i % 16);
            int z = 2 + (i / 16) * 2;
            BlockPos fp = new BlockPos(x, y, z);
            level.setBlock(fp, Blocks.FURNACE.defaultBlockState(), 2);
            if (level.getBlockEntity(fp) instanceof AbstractFurnaceBlockEntity furnace) {
                furnace.setItem(0, new ItemStack(Items.RAW_IRON, 64));
                furnace.setItem(1, new ItemStack(Items.COAL, 64));
            }
            furnaces.add(fp);
        }

        // 120 Item Entities (distinct items so they exercise ItemEntity.tick, merge scanning, collisions & hopper suction)
        Item[] pool = {
            Items.STICK, Items.ARROW, Items.FLINT, Items.FEATHER, Items.STRING, Items.BONE,
            Items.COAL, Items.CHARCOAL, Items.WHEAT, Items.WHEAT_SEEDS, Items.APPLE, Items.BREAD,
            Items.BRICK, Items.CLAY_BALL, Items.PAPER, Items.SUGAR, Items.GUNPOWDER, Items.REDSTONE,
            Items.GLOWSTONE_DUST, Items.QUARTZ
        };
        for (int i = 0; i < 120; i++) {
            double ix = 22.5 + (i % 12) * 1.1;
            double iz = 7.5 + (i / 12) * 0.55;
            ItemEntity item = new ItemEntity(level, ix, y + 0.25, iz, new ItemStack(pool[i % pool.length], 1));
            item.setNoPickUpDelay();
            item.setUnlimitedLifetime();
            level.addFreshEntity(item);
        }
    }

    private void buildRedstoneClock(ServerLevel level, int y) {
        // Two facing observers at y+1, z=-15 (30 EAST <-> 31 WEST) feed redstone wire sitting on stone
        // blocks on both sides (21..29 and 32..39, length <= 9 so signal stays >= 7). Each powered stone
        // block directly activates its adjacent upward-facing piston at z = -16 (16 pistons total, clear of hoppers at z=-12).
        for (int x = 21; x <= 39; x++) {
            level.setBlock(new BlockPos(x, y, -15), Blocks.STONE.defaultBlockState(), 3);
        }
        for (int i = 0; i < 8; i++) {
            int xRight = 32 + i;
            level.setBlock(new BlockPos(xRight, y + 1, -15), Blocks.REDSTONE_WIRE.defaultBlockState(), 3);
            BlockPos pRight = new BlockPos(xRight, y, -16);
            level.setBlock(pRight, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.UP), 3);
            pistons.add(pRight);

            int xLeft = 21 + i;
            level.setBlock(new BlockPos(xLeft, y + 1, -15), Blocks.REDSTONE_WIRE.defaultBlockState(), 3);
            BlockPos pLeft = new BlockPos(xLeft, y, -16);
            level.setBlock(pLeft, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.UP), 3);
            pistons.add(pLeft);
        }
        level.setBlock(new BlockPos(29, y + 1, -15), Blocks.REDSTONE_WIRE.defaultBlockState(), 3);
        level.setBlock(new BlockPos(30, y + 1, -15), Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.EAST), 3);
        level.setBlock(new BlockPos(31, y + 1, -15), Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.WEST), 3);
    }

    private void beforeTick(ServerTickEvent.Pre event) {
        if (!setupDone || finished) return;
        long now = System.nanoTime();
        if (tickIndex == WARMUP_TICKS) {
            windowStartNs = now;
            startEpochMs = System.currentTimeMillis();
            initialGc = memory.gc();
            memPoints.clear();
            memPoints.add(memory.sample(0));
            if (allocEnabled()) {
                startServerAlloc = threads.getCurrentThreadAllocatedBytes();
                startTotalAlloc = threads.getTotalThreadAllocatedBytes();
            }
        }
        if (tickIndex >= WARMUP_TICKS) {
            tickStart = now;
        }
    }

    private void afterTick(ServerTickEvent.Post event) {
        if (!setupDone || finished) return;
        long now = System.nanoTime();
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();

        // Clock diagnostics from the first tick (warmup included): when the clock starts depends on when the forced
        // chunks become block-ticking, which the asynchronous chunk system decides; the period itself must not change.
        var clockState = level.getBlockState(pistons.getFirst());
        if (clockState.hasProperty(PistonBaseBlock.EXTENDED)) {
            boolean extended = clockState.getValue(PistonBaseBlock.EXTENDED);
            if (clockSeen && extended != clockExtended) {
                if (firstClockChange < 0) firstClockChange = tickIndex;
                if (lastClockChange >= 0) clockIntervals.merge(tickIndex - lastClockChange, 1, Integer::sum);
                lastClockChange = tickIndex;
            }
            clockSeen = true;
            clockExtended = extended;
        }

        if (tickIndex >= WARMUP_TICKS && tickStart != 0) {
            int idx = tickIndex - WARMUP_TICKS;
            if (idx == 0) firstTick = tickStart;
            lastTick = tickStart;
            tickNs[idx] = now - tickStart;
            tickStart = 0;

            var ps = level.getBlockState(pistons.getFirst());
            if (ps.hasProperty(PistonBaseBlock.EXTENDED)) {
                boolean extended = ps.getValue(PistonBaseBlock.EXTENDED);
                if (idx > 0 && extended != lastPistonExtended) pistonChanges++;
                lastPistonExtended = extended;
            }

            if ((idx + 1) % 20 == 0) {
                memPoints.add(memory.sample(now - windowStartNs));
            }
        }

        tickIndex++;
        if (tickIndex >= WARMUP_TICKS + MEASURE_TICKS) {
            finished = true;
            exportAndStop(server, level, now);
        }
    }

    private boolean allocEnabled() {
        return threads != null && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled();
    }

    private void exportAndStop(MinecraftServer server, ServerLevel level, long endNs) {
        var gc = memory.gc().since(initialGc);
        Long serverAlloc = allocEnabled() ? Math.max(0L, threads.getCurrentThreadAllocatedBytes() - startServerAlloc) : null;
        Long totalAlloc = allocEnabled() ? Math.max(0L, threads.getTotalThreadAllocatedBytes() - startTotalAlloc) : null;

        int chestItems = 0;
        for (BlockPos p : targetChests) {
            if (level.getBlockEntity(p) instanceof ChestBlockEntity c) {
                for (int s = 0; s < c.getContainerSize(); s++) chestItems += c.getItem(s).getCount();
            }
        }
        int furnaceIngots = 0;
        for (BlockPos p : furnaces) {
            if (level.getBlockEntity(p) instanceof AbstractFurnaceBlockEntity f) {
                furnaceIngots += f.getItem(2).getCount();
            }
        }
        int aliveMobs = 0;
        int movedMobs = 0;
        for (int i = 0; i < trackedMobs.size(); i++) {
            Mob m = trackedMobs.get(i);
            if (m.isAlive()) {
                aliveMobs++;
                if (m.position().distanceToSqr(initialMobPos.get(i)) > 0.04) movedMobs++;
            }
        }
        int totalEntities = 0;
        for (Entity ignored : level.getAllEntities()) totalEntities++;

        var modules = new LinkedHashMap<String, Boolean>();
        for (String name : List.of("sectionPositions", "chunkPacking", "surfaceContext", "aquiferScratch", "climateLookup",
                "materialRules", "surfaceSequence", "jigsawJoints", "noiseBuffers", "noiseWrap", "aquiferSearch", "beardifierBounds", "blockCounts",
                "brainTick", "poiScan", "blockCollision")) {
            modules.put(name, ModuleSelector.isModuleEnabled(name));
        }

        var report = new LinkedHashMap<String, Object>();
        report.put("profile", id);
        report.put("scenario", "dedicated-stress");
        report.put("warmupTicks", WARMUP_TICKS);
        report.put("measuredTicks", MEASURE_TICKS);
        report.put("elapsedNs", endNs - windowStartNs);
        report.put("ticks", Stats.times(tickNs));
        report.put("tps", Stats.tps(MEASURE_TICKS, firstTick, lastTick));
        report.put("gc", gc);
        report.put("memory", List.copyOf(memPoints));
        report.put("allocation", Map.of(
                "startEpochMs", startEpochMs,
                "endEpochMs", System.currentTimeMillis(),
                "serverAllocatedBytes", serverAlloc == null ? -1L : serverAlloc,
                "totalAllocatedBytes", totalAlloc == null ? -1L : totalAlloc));
        report.put("mechanics", Map.of(
                "totalEntities", totalEntities,
                "aliveMobs", aliveMobs,
                "movedMobs", movedMobs,
                "targetChestItems", chestItems,
                "furnaceIngots", furnaceIngots,
                "pistonTransitions", pistonChanges));
        report.put("redstoneClock", Map.of(
                "firstChangeTick", firstClockChange,
                "windowStartTick", WARMUP_TICKS,
                "intervalTicks", clockIntervals.toString()));
        report.put("modules", modules);
        report.put("tickDurationsNs", Arrays.copyOf(tickNs, MEASURE_TICKS));

        // After the measured window: verify mixin wiring and exact vanilla equivalence on this server.
        report.put("mixinAudit", MixinAudit.verify());
        report.put("config", ConfigProbe.report());
        List<Entity> contexts = new ArrayList<>();
        for (EntityType<?> type : List.of(EntityType.ZOMBIE, EntityType.VILLAGER, EntityType.IRON_GOLEM)) {
            for (Mob mob : trackedMobs) {
                if (mob.getType() == type && mob.isAlive()) {
                    contexts.add(mob);
                    break;
                }
            }
        }
        long probeStart = System.nanoTime();
        report.put("collisionProbe", new CollisionProbe(level, 96, baseY + 16, 96).run(contexts, 4000));
        report.put("dataProbe", new DataProbe(level).run(-2, -2, 10, 10));
        report.put("brainProbe", new BrainProbe(level).run(400));
        report.put("probeMs", (System.nanoTime() - probeStart) / 1e6);

        try {
            Path out = server.getServerDirectory().toAbsolutePath().normalize().resolve("server-tick.json");
            Meter.write(out, report);
            LogUtils.getLogger().info("VeloCore server benchmark saved to {} (MSPT={} ms, chestItems={}, ingots={}, movedMobs={}, pistons={})",
                    out, String.format("%.3f", Stats.times(tickNs).meanMs()), chestItems, furnaceIngots, movedMobs, pistonChanges);
        } catch (IOException ex) {
            LogUtils.getLogger().error("Failed to save server benchmark", ex);
        }
        server.halt(false);
    }
}
