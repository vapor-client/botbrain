package dev.mcbot;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Carries out the AI's plan. Only the actions listed here exist: anything else is ignored, numbers are clamped,
 * and at most three actions run per request. Walking actions wait for arrival before the next one starts.
 */
final class Actions {
    private enum Result { DONE, WAIT, TERMINAL, FAILED }

    private record Pending(Deque<JsonObject> rest, String speaker) {}

    private static final Map<String, Pending> PENDING = new ConcurrentHashMap<>();

    private Actions() {}

    private static String key(String bot) {
        return bot.toLowerCase(Locale.ROOT);
    }

    static void clearPending(String bot) {
        PENDING.remove(key(bot));
    }

    static void apply(MinecraftServer server, BotBrain.Bot bot, String speaker, JsonObject plan) {
        String reply = str(plan, "reply");
        if (!reply.isEmpty()) BotChat.speak(server, bot.name(), reply);

        Deque<JsonObject> queue = new ArrayDeque<>();
        if (plan.has("actions") && plan.get("actions").isJsonArray()) {
            for (JsonElement e : plan.getAsJsonArray("actions")) {
                if (e.isJsonObject() && queue.size() < 3) queue.add(e.getAsJsonObject());
            }
        }
        PENDING.remove(key(bot.name()));
        run(server, bot, speaker, queue);
    }

    /** A walking action finished: start the next queued one (only if the walk succeeded). */
    static void onWalkDone(MinecraftServer server, String botName, boolean ok) {
        Pending pending = PENDING.remove(key(botName));
        if (pending == null || !ok) return;
        BotBrain.Bot bot = BotBrain.BOTS.get(key(botName));
        if (bot != null) run(server, bot, pending.speaker(), pending.rest());
    }

    private static void run(MinecraftServer server, BotBrain.Bot bot, String speaker, Deque<JsonObject> queue) {
        while (!queue.isEmpty()) {
            Result r = exec(server, bot, speaker, queue.poll());
            if (r == Result.WAIT) {
                if (!queue.isEmpty()) PENDING.put(key(bot.name()), new Pending(queue, speaker));
                return;
            }
            if (r == Result.TERMINAL || r == Result.FAILED) return;
        }
    }

    private static Result exec(MinecraftServer server, BotBrain.Bot bot, String speaker, JsonObject a) {
        String name = bot.name();
        ServerPlayer who = server.getPlayerList().getPlayerByName(speaker);
        ServerPlayer self = server.getPlayerList().getPlayerByName(name);
        String ownerKey = bot.owner().isEmpty() ? speaker : bot.owner();

        switch (str(a, "do")) {
            case "come": {
                if (who == null) return Result.FAILED;
                Walker.goTo(name, who.blockPosition(), true);
                return Result.WAIT;
            }
            case "follow": {
                if (who == null) return Result.FAILED;
                Walker.follow(name, speaker);
                return Result.TERMINAL;
            }
            case "stop": {
                Walker.stop(server, name);
                return Result.DONE;
            }
            case "goto": {
                Walker.goTo(name, new BlockPos(clamp(a, "x", -30000000, 30000000, 0), clamp(a, "y", -64, 320, 64), clamp(a, "z", -30000000, 30000000, 0)), false);
                return Result.WAIT;
            }
            case "go_place": {
                BlockPos pos = Places.get(ownerKey, str(a, "name"));
                if (pos == null) {
                    BotChat.speak(server, name, "I don't know a place called " + str(a, "name"));
                    return Result.FAILED;
                }
                Walker.goTo(name, pos, false);
                return Result.WAIT;
            }
            case "set_place": {
                ServerPlayer at = "owner".equals(str(a, "where")) ? who : self;
                if (at == null || Places.clean(str(a, "name")).isEmpty()) return Result.FAILED;
                Places.set(ownerKey, str(a, "name"), at.blockPosition());
                return Result.DONE;
            }
            case "guard_area": {
                ServerPlayer center = "here".equals(str(a, "center")) ? self : who;
                if (center == null) return Result.FAILED;
                Walker.cancel(name);
                Missions.guard(name, center.blockPosition(), clamp(a, "radius", 4, 32, 12));
                return Result.TERMINAL;
            }
            case "explore": {
                Walker.cancel(name);
                Missions.explore(name, clamp(a, "radius", 20, 150, 60), false, ownerKey);
                return Result.TERMINAL;
            }
            case "find_village": {
                Walker.cancel(name);
                Missions.explore(name, 80, true, ownerKey);
                return Result.TERMINAL;
            }
            case "mine":
            case "get_item": {
                String item = str(a, "item");
                if (self == null) return Result.FAILED;
                if (str(a, "do").equals("mine") && !Crafting.RAW.contains(item)) {
                    BotChat.speak(server, name, "I can't mine " + item.replace('_', ' '));
                    return Result.FAILED;
                }
                Walker.cancel(name);
                Crafting.Result plan = Missions.startPlan(server, self, name, item, clamp(a, "count", 1, 64, 1));
                if (!plan.ok()) {
                    BotChat.speak(server, name, plan.error());
                    return Result.FAILED;
                }
                if (plan.steps().isEmpty()) {
                    BotChat.speak(server, name, "I already have that");
                    return Result.DONE;
                }
                return Result.TERMINAL;
            }
            case "give": {
                String item = str(a, "item");
                if (self == null || who == null) return Result.FAILED;
                Walker.cancel(name);
                Crafting.Result plan = Missions.startPlan(server, self, name, item, clamp(a, "count", 1, 64, 1), speaker);
                if (!plan.ok()) {
                    BotChat.speak(server, name, plan.error());
                    return Result.FAILED;
                }
                return Result.TERMINAL;
            }
            case "look_at_me": {
                if (who == null) return Result.FAILED;
                Walker.cancel(name);
                BotChat.act(server, name, String.format(Locale.ROOT, "look at %.2f %.2f %.2f", who.getX(), who.getEyeY(), who.getZ()));
                return Result.DONE;
            }
            case "jump": {
                BotChat.act(server, name, "jump");
                return Result.DONE;
            }
            case "sneak": {
                BotChat.act(server, name, a.has("on") && !a.get("on").getAsBoolean() ? "unsneak" : "sneak");
                return Result.DONE;
            }
            default:
                return Result.DONE; // unknown actions are ignored
        }
    }

    private static String str(JsonObject o, String field) {
        if (!o.has(field) || o.get(field).isJsonNull()) return "";
        try {
            return o.get(field).getAsString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static int clamp(JsonObject o, String field, int lo, int hi, int dflt) {
        try {
            if (!o.has(field) || o.get(field).isJsonNull()) return dflt;
            return Math.max(lo, Math.min(hi, o.get(field).getAsInt()));
        } catch (RuntimeException e) {
            return dflt;
        }
    }
}
