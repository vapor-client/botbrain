package dev.mcbot;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;

/**
 * Looking after itself: bots eat when hungry, warn when starving or badly hurt, and put torches down when they work in the dark.
 * Eating pauses whatever the bot was doing (walking, digging, fighting), then the job picks up again.
 */
final class Survival {
    private static final class Eating {
        int age;
        int foodBefore;
        int itemsBefore;
    }

    private static final Map<String, Eating> EATING = new ConcurrentHashMap<>();
    private static final Map<String, Integer> ATE = new ConcurrentHashMap<>();       // bot -> times it has finished eating
    private static final Map<String, BlockPos> LAST_TORCH = new ConcurrentHashMap<>();
    private static final Map<String, Integer> WARNED = new ConcurrentHashMap<>();    // bot -> tick of the last warning
    private static int tick;

    private Survival() {}

    private static String key(String bot) {
        return bot.toLowerCase(Locale.ROOT);
    }

    static boolean isEating(String bot) {
        return EATING.containsKey(key(bot));
    }

    /** Eating, or running from or recovering from danger: the bot's normal jobs wait. */
    static boolean isPaused(String bot) {
        return isEating(bot) || Danger.isActive(bot);
    }

    /** Something interrupted the bot's actions (a meal, an escape): jobs must restart what they were doing. */
    static void interrupted(String bot) {
        ATE.merge(key(bot), 1, Integer::sum);
    }

    static void cancelMeal(String bot) {
        EATING.remove(key(bot));
    }

    /** Goes up each time the bot finishes a meal, so jobs can tell they were interrupted and must restart their action. */
    static int ateCount(String bot) {
        return ATE.getOrDefault(key(bot), 0);
    }

    static void clear() {
        EATING.clear();
        LAST_TORCH.clear();
        WARNED.clear();
    }

    static void tick(MinecraftServer server) {
        tick++;
        for (BotBrain.Bot bot : BotBrain.BOTS.values()) {
            try {
                step(server, bot.name());
            } catch (RuntimeException e) {
                BotBrain.LOG.warn("Survival failed for {}: {}", bot.name(), e.toString());
            }
        }
    }

    private static boolean due(String key, int everyTicks) {
        Integer last = WARNED.get(key);
        if (last != null && tick - last < everyTicks) return false;
        WARNED.put(key, tick);
        return true;
    }

    private static void step(MinecraftServer server, String name) {
        String key = key(name);
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p == null) {
            EATING.remove(key);
            return;
        }

        Eating meal = EATING.get(key);
        if (meal != null) {
            meal.age++;
            boolean fuller = p.getFoodData().getFoodLevel() > meal.foodBefore;
            boolean swallowed = Gear.foodCount(p) < meal.itemsBefore;
            if (fuller || swallowed || meal.age > 80) { // done, or gave up after 4 seconds
                BotChat.act(server, name, "stop");
                EATING.remove(key);
                ATE.merge(key, 1, Integer::sum);
            }
            return;
        }
        if (tick % 20 != 0) return;

        int food = p.getFoodData().getFoodLevel();
        if (food <= 14 && !Danger.isFleeing(name)) { // no stopping for lunch while being chased
            String reservedName = Missions.reservedItem(name);
            Item reserved = reservedName == null ? null : Gear.item(reservedName);
            int slot = Gear.bestFoodSlot(p, reserved);
            if (slot >= 0) {
                Gear.equipSlot(server, p, name, slot);
                Eating started = new Eating();
                started.foodBefore = food;
                started.itemsBefore = Gear.foodCount(p);
                EATING.put(key, started);
                BotChat.act(server, name, "use continuous");
                return;
            }
            if (food <= 6 && due(key, 2400)) BotChat.speak(server, name, "I'm starving and have nothing to eat");
        }
        if (p.getHealth() <= 6 && due(key + "!", 1200)) BotChat.speak(server, name, "I'm badly hurt");

        lightUp(server, p, name);
    }

    /** While working (a mission is active) in the dark, drop a torch about every 7 blocks. Mobs spawn in the dark. */
    private static void lightUp(MinecraftServer server, ServerPlayer p, String name) {
        if (Missions.describe(name) == null) return;
        Level level = p.level();
        BlockPos pos = p.blockPosition();
        if (level.getBrightness(LightLayer.BLOCK, pos) > 3 || level.getBrightness(LightLayer.SKY, pos) > 3) return;
        BlockPos last = LAST_TORCH.get(key(name));
        if (last != null && last.distSqr(pos) < 49) return;
        if (Gear.count(p, "torch") <= 0) return;

        PathGrid g = new LevelGrid(level);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int x = pos.getX() + dx, y = pos.getY(), z = pos.getZ() + dz;
                BlockPos cell = new BlockPos(x, y, z);
                if (g.passable(x, y, z) && level.getBlockState(cell).isAir() && g.solid(x, y - 1, z)) {
                    level.setBlock(cell, Blocks.TORCH.defaultBlockState(), 3);
                    Gear.remove(p, "torch", 1);
                    LAST_TORCH.put(key(name), pos);
                    return;
                }
            }
        }
    }
}
