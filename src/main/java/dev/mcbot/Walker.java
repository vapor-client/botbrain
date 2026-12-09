package dev.mcbot;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Walks Carpet fake players along A* paths. Each server tick it points the bot at its next waypoint and keeps
 * Carpet's "move forward" action on, jumping for step-ups and re-planning when stuck.
 * goTo/follow/cancel/stop are what a player's command does (they also end any mission and queued AI actions);
 * walkTo/abort are for missions, which manage themselves.
 */
final class Walker {
    private enum Mode { GOTO, FOLLOW }

    private static final class Task {
        final String bot;
        final Mode mode;
        BlockPos goal;
        String followName;
        boolean stopShort;           // stop next to the goal instead of on it ("come here")
        boolean silent;              // missions walk quietly
        boolean urgent;              // running for its life: not paused by meals or danger
        boolean dig;                 // may tunnel through natural stone and dirt
        BlockPos digging;            // the block currently being dug out
        int digStart;
        int seenAte;
        List<BlockPos> path;
        int idx;
        boolean moving;
        int age;
        int lastPlan = -1000;
        int replans;
        int jumpCooldown;
        double lastX, lastZ;
        int stuck;
        boolean announcedNoPath;

        Task(String bot, Mode mode) {
            this.bot = bot;
            this.mode = mode;
            this.seenAte = Survival.ateCount(bot);
        }
    }

    private static final Map<String, Task> TASKS = new ConcurrentHashMap<>();
    private static final int MAX_NODES = 6000;
    private static final double MAX_DISTANCE = 120;

    private Walker() {}

    private static String key(String bot) {
        return bot.toLowerCase(Locale.ROOT);
    }

    // ---- player-level ----

    static void goTo(String bot, BlockPos goal, boolean stopShort) {
        Missions.cancel(bot);
        Actions.clearPending(bot);
        walkTo(bot, goal, stopShort, false);
    }

    static void follow(String bot, String playerName) {
        Missions.cancel(bot);
        Actions.clearPending(bot);
        Task t = new Task(bot, Mode.FOLLOW);
        t.followName = playerName;
        TASKS.put(key(bot), t);
    }

    /** Forget any walking, mission or queued action (used before a manual action takes over). */
    static void cancel(String bot) {
        Missions.cancel(bot);
        Actions.clearPending(bot);
        TASKS.remove(key(bot));
    }

    /** Cancel everything and make the bot stand still. */
    static void stop(MinecraftServer server, String bot) {
        cancel(bot);
        BotChat.act(server, bot, "stop");
    }

    // ---- internal (missions) ----

    static void walkTo(String bot, BlockPos goal, boolean stopShort, boolean silent) {
        walkTo(bot, goal, stopShort, silent, false);
    }

    /** With dig = true the route may tunnel through natural stone and dirt (never into liquid). */
    static void walkTo(String bot, BlockPos goal, boolean stopShort, boolean silent, boolean dig) {
        Task t = new Task(bot, Mode.GOTO);
        t.goal = goal;
        t.stopShort = stopShort;
        t.silent = silent;
        t.dig = dig;
        TASKS.put(key(bot), t);
    }

    /** An escape walk. Unlike other walks it keeps going while the bot's jobs are paused. */
    static void flee(String bot, BlockPos goal) {
        Task t = new Task(bot, Mode.GOTO);
        t.goal = goal;
        t.stopShort = true;
        t.silent = true;
        t.urgent = true;
        TASKS.put(key(bot), t);
    }

    /** Drop the walking task and stop moving, without touching missions. */
    static void abort(MinecraftServer server, String bot) {
        Task t = TASKS.remove(key(bot));
        if (t != null && t.moving) BotChat.act(server, bot, "stop");
    }

    static boolean isActive(String bot) {
        return TASKS.containsKey(key(bot));
    }

    static String describe(String bot) {
        Task t = TASKS.get(key(bot));
        if (t == null) return null;
        if (t.mode == Mode.FOLLOW) return "following " + t.followName;
        return t.goal == null ? "walking" : "walking to " + t.goal.getX() + " " + t.goal.getY() + " " + t.goal.getZ();
    }

    static void clear() {
        TASKS.clear();
    }

    static void tick(MinecraftServer server) {
        for (Task t : TASKS.values()) {
            try {
                step(server, t);
            } catch (RuntimeException e) {
                BotBrain.LOG.warn("Walker failed for {}: {}", t.bot, e.toString());
                TASKS.remove(key(t.bot));
            }
        }
    }

    private static double horizontal(double ax, double az, double bx, double bz) {
        return Math.hypot(ax - bx, az - bz);
    }

    private static void step(MinecraftServer server, Task t) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(t.bot);
        if (p == null) {
            TASKS.remove(key(t.bot));
            return;
        }
        if (!t.urgent && Survival.isPaused(t.bot)) return; // a meal or an escape comes first
        int ate = Survival.ateCount(t.bot);
        if (ate != t.seenAte) { // eating stopped the bot's actions: start moving and digging again
            t.seenAte = ate;
            t.moving = false;
            t.digging = null;
        }
        t.age++;
        if (t.jumpCooldown > 0) t.jumpCooldown--;
        BlockPos here = p.blockPosition();

        if (t.mode == Mode.FOLLOW) {
            ServerPlayer target = server.getPlayerList().getPlayerByName(t.followName);
            if (target == null) {
                finish(server, t, "I lost you", false);
                return;
            }
            if (horizontal(p.getX(), p.getZ(), target.getX(), target.getZ()) <= 3.0 && Math.abs(p.getY() - target.getY()) <= 3) {
                halt(server, t);
                t.path = null;
                return;
            }
            BlockPos tp = target.blockPosition();
            if (t.path == null || t.goal == null || tp.distSqr(t.goal) >= 9 || t.age - t.lastPlan > 60) {
                plan(server, p, t, tp);
            }
        } else if (t.path == null) {
            plan(server, p, t, t.goal);
        }
        if (t.path == null) return;

        // Skip waypoints we've reached.
        while (t.idx < t.path.size()) {
            BlockPos wp = t.path.get(t.idx);
            double dx = wp.getX() + 0.5 - p.getX();
            double dz = wp.getZ() + 0.5 - p.getZ();
            if (dx * dx + dz * dz < 0.12 && Math.abs(p.getY() - wp.getY()) < 1.6) t.idx++;
            else break;
        }
        if (t.idx >= t.path.size()) {
            t.path = null;
            if (t.mode == Mode.GOTO) finish(server, t, "I'm here", true);
            else halt(server, t);
            return;
        }

        BlockPos wp = t.path.get(t.idx);
        LevelGrid.openDoors(p, wp);
        if (t.dig) {
            BlockPos blocked = firstBlocking(p, here, wp);
            if (blocked != null) {
                dig(server, p, t, blocked);
                return;
            }
            if (t.digging != null) { // the last block came out: carry on walking
                BotChat.act(server, t.bot, "stop");
                t.digging = null;
            }
        }
        double dx = wp.getX() + 0.5 - p.getX();
        double dz = wp.getZ() + 0.5 - p.getZ();
        // Minecraft yaw: 0 faces +Z (south), 90 faces -X (west).
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(0.0F);

        if (!t.moving) {
            BotChat.act(server, t.bot, "move forward");
            t.moving = true;
        }
        if (wp.getY() > here.getY() && t.jumpCooldown == 0) {
            BotChat.act(server, t.bot, "jump");
            t.jumpCooldown = 12;
        }

        // Stuck check once a second: no progress means jump, then re-plan, then give up.
        if (t.age % 20 == 0 && t.digging == null) {
            double moved = horizontal(p.getX(), p.getZ(), t.lastX, t.lastZ);
            t.lastX = p.getX();
            t.lastZ = p.getZ();
            if (moved < 0.05) {
                t.stuck++;
                if (t.jumpCooldown == 0) {
                    BotChat.act(server, t.bot, "jump");
                    t.jumpCooldown = 12;
                }
                if (t.stuck >= 3) {
                    t.stuck = 0;
                    t.replans++;
                    t.path = null;
                    if (t.replans > 4) finish(server, t, "I'm stuck, sorry", false);
                }
            } else {
                t.stuck = 0;
            }
        }
    }

    /** The first solid cell the next move needs cleared: new feet and head cells, plus headroom for a stair step. */
    private static BlockPos firstBlocking(ServerPlayer p, BlockPos here, BlockPos wp) {
        Level level = p.level();
        BlockPos[] cells = {
            wp,
            wp.above(),
            wp.getY() > here.getY() ? here.above(2) : null,
            wp.getY() < here.getY() ? wp.above(2) : null,
        };
        for (BlockPos c : cells) {
            if (c != null && LevelGrid.blocks(level, c)) return c;
        }
        return null;
    }

    private static void dig(MinecraftServer server, ServerPlayer p, Task t, BlockPos block) {
        Level level = p.level();
        BlockState state = level.getBlockState(block);
        if (!new LevelGrid(level, p).diggable(block.getX(), block.getY(), block.getZ())) {
            finish(server, t, "I can't dig through that", false);
            return;
        }
        if (t.moving) {
            BotChat.act(server, t.bot, "stop");
            t.moving = false;
        }
        String look = String.format(Locale.ROOT, "look at %.2f %.2f %.2f", block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
        if (!block.equals(t.digging)) {
            if (!Gear.equipBestTool(server, p, t.bot, state)) {
                finish(server, t, "I need a better tool to dig that", false);
                return;
            }
            BotChat.act(server, t.bot, look);
            BotChat.act(server, t.bot, "attack continuous");
            t.digging = block;
            t.digStart = t.age;
        } else if (t.age - t.digStart > 300) {
            BotChat.act(server, t.bot, "stop");
            t.digging = null;
            finish(server, t, "digging is taking too long", false);
        } else if ((t.age - t.digStart) % 40 == 0) {
            BotChat.act(server, t.bot, look);
        }
    }

    private static void plan(MinecraftServer server, ServerPlayer p, Task t, BlockPos goal) {
        t.lastPlan = t.age;
        t.goal = goal;
        if (horizontal(p.getX(), p.getZ(), goal.getX(), goal.getZ()) > MAX_DISTANCE) {
            finish(server, t, "that's too far for me to path", false);
            return;
        }
        PathGrid grid = new LevelGrid(p.level(), t.dig ? p : null);
        BlockPos from = p.blockPosition();
        List<Pathfinder.Pos> cells = Pathfinder.find(
            grid,
            new Pathfinder.Pos(from.getX(), from.getY(), from.getZ()),
            new Pathfinder.Pos(goal.getX(), goal.getY(), goal.getZ()),
            MAX_NODES);
        if (cells == null) {
            t.path = null;
            if (t.mode == Mode.GOTO) {
                finish(server, t, "I can't find a way there", false);
            } else if (!t.announcedNoPath) {
                t.announcedNoPath = true;
                BotChat.speak(server, t.bot, "I can't find a way to you");
            }
            return;
        }
        t.announcedNoPath = false;
        int end = cells.size();
        if (t.stopShort && end > 2) end--; // stand next to the target, not on it
        t.path = cells.subList(0, end).stream().map(c -> new BlockPos(c.x(), c.y(), c.z())).toList();
        t.idx = Math.min(1, t.path.size());
    }

    private static void halt(MinecraftServer server, Task t) {
        if (t.moving) {
            BotChat.act(server, t.bot, "stop");
            t.moving = false;
        }
    }

    private static void finish(MinecraftServer server, Task t, String message, boolean ok) {
        halt(server, t);
        TASKS.remove(key(t.bot), t);
        if (!t.silent) BotChat.speak(server, t.bot, message);
        if (!t.silent) Actions.onWalkDone(server, t.bot, ok);
    }
}
