package dev.mcbot;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.AABB;

/**
 * Keeps bots alive. Every quarter second it looks for monsters around each bot and asks {@link DangerPolicy} what to do:
 * run (towards its owner, else home, else away from the monsters), rest until recovered, then carry on. While it is running or
 * resting, the bot's jobs are paused; they pick up again afterwards.
 */
final class Danger {
    private static final Map<String, DangerPolicy.Memory> MEMORY = new ConcurrentHashMap<>();
    private static final Map<String, Integer> SPOKE = new ConcurrentHashMap<>();
    private static int tick;

    private Danger() {}

    private static String key(String bot) {
        return bot.toLowerCase(Locale.ROOT);
    }

    private static DangerPolicy.State state(String bot) {
        return MEMORY.getOrDefault(key(bot), DangerPolicy.Memory.start()).state();
    }

    /** Running or resting: the bot's normal jobs wait. */
    static boolean isActive(String bot) {
        return state(bot) != DangerPolicy.State.NORMAL;
    }

    static boolean isFleeing(String bot) {
        return state(bot) == DangerPolicy.State.FLEEING;
    }

    static String describe(String bot) {
        return switch (state(bot)) {
            case FLEEING -> "retreating from danger";
            case RESTING -> "resting to recover";
            default -> null;
        };
    }

    static void clear() {
        MEMORY.clear();
        SPOKE.clear();
    }

    static void tick(MinecraftServer server) {
        tick++;
        if (tick % 5 != 0) return;
        for (BotBrain.Bot bot : BotBrain.BOTS.values()) {
            try {
                step(server, bot);
            } catch (RuntimeException e) {
                BotBrain.LOG.warn("Danger check failed for {}: {}", bot.name(), e.toString());
            }
        }
    }

    private static void say(MinecraftServer server, String bot, String text) {
        Integer last = SPOKE.get(key(bot));
        if (last != null && tick - last < 600) return; // at most one cry for help every 30 seconds
        SPOKE.put(key(bot), tick);
        BotChat.speak(server, bot, text);
    }

    private static void step(MinecraftServer server, BotBrain.Bot bot) {
        String name = bot.name();
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p == null) {
            MEMORY.remove(key(name));
            return;
        }

        BlockPos c = p.blockPosition();
        AABB box = new AABB(c.getX() - 16, c.getY() - 8, c.getZ() - 16, c.getX() + 17, c.getY() + 9, c.getZ() + 17);
        List<Entity> threats = p.level().getEntitiesOfClass(Entity.class, box,
            e -> e.isAlive() && e.getType().getCategory() == MobCategory.MONSTER);

        double nearest = 1000;
        double nearestCreeper = 1000;
        int near = 0;
        for (Entity e : threats) {
            double d = Math.sqrt(p.distanceToSqr(e));
            nearest = Math.min(nearest, d);
            if (d <= 10) near++;
            if (e.getType() == EntityType.CREEPER) nearestCreeper = Math.min(nearestCreeper, d);
        }

        DangerPolicy.Memory before = MEMORY.getOrDefault(key(name), DangerPolicy.Memory.start());
        DangerPolicy.Decision decision = DangerPolicy.decide(before, new DangerPolicy.Facts(p.getHealth(), nearest, nearestCreeper, near), 5);
        MEMORY.put(key(name), decision.next());

        switch (decision.action()) {
            case START_FLEE -> {
                Survival.cancelMeal(name);
                BotChat.act(server, name, "stop"); // drops any attack or dig in progress
                run(server, p, bot, threats);
                say(server, name, nearestCreeper <= DangerPolicy.CREEPER_PANIC ? "creeper! backing off" : "I'm in trouble, retreating!");
            }
            case KEEP_FLEEING -> run(server, p, bot, threats);
            case STOP_FLEE_REST -> {
                Walker.abort(server, name);
                BotChat.act(server, name, "stop");
                say(server, name, "safe for now, resting until I feel better");
            }
            case STOP_FLEE_RESUME, END_REST -> {
                Walker.abort(server, name);
                Survival.interrupted(name); // jobs restart whatever action they were in the middle of
                if (Missions.describe(name) != null) say(server, name, "feeling better, back to it");
            }
            default -> { }
        }
    }

    /** Start (or redo) the escape walk and sprint. */
    private static void run(MinecraftServer server, ServerPlayer p, BotBrain.Bot bot, List<Entity> threats) {
        BlockPos target = fleeTarget(server, p, bot, threats);
        if (target == null) return; // nowhere to go: the guard job (if any) will fight it out
        Walker.flee(bot.name(), target);
        BotChat.act(server, bot.name(), "sprint");
    }

    /** The owner if they're reachable and safe, else home, else a spot away from the monsters. */
    private static BlockPos fleeTarget(MinecraftServer server, ServerPlayer p, BotBrain.Bot bot, List<Entity> threats) {
        ServerPlayer owner = bot.owner().isEmpty() ? null : server.getPlayerList().getPlayerByName(bot.owner());
        if (owner != null && p.distanceToSqr(owner) < 80.0 * 80.0) {
            boolean safe = true;
            for (Entity t : threats) {
                if (t.distanceToSqr(owner) < 64) { // a monster is standing next to them too
                    safe = false;
                    break;
                }
            }
            if (safe) return owner.blockPosition();
        }
        BlockPos home = Places.get(bot.owner(), "home");
        if (home != null && p.distanceToSqr(home.getX() + 0.5, home.getY(), home.getZ() + 0.5) < 100.0 * 100.0) return home;

        // Away from the monsters: opposite their average position, trying a few angles for walkable ground.
        double cx = 0, cz = 0;
        for (Entity t : threats) {
            cx += t.getX();
            cz += t.getZ();
        }
        if (!threats.isEmpty()) {
            cx /= threats.size();
            cz /= threats.size();
        }
        double dx = p.getX() - cx, dz = p.getZ() - cz;
        double len = Math.hypot(dx, dz);
        if (len < 0.01) {
            dx = 1;
            dz = 0;
            len = 1;
        }
        dx /= len;
        dz /= len;
        PathGrid grid = new LevelGrid(p.level());
        for (double turn : new double[] {0, 0.5, -0.5, 1.0, -1.0}) {
            double rx = dx * Math.cos(turn) - dz * Math.sin(turn);
            double rz = dx * Math.sin(turn) + dz * Math.cos(turn);
            int tx = (int) Math.floor(p.getX() + rx * 25);
            int tz = (int) Math.floor(p.getZ() + rz * 25);
            Integer y = Pathfinder.groundY(grid, tx, tz, p.blockPosition().getY());
            if (y != null) return new BlockPos(tx, y, tz);
        }
        return null;
    }
}
