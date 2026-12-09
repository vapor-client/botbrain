package dev.mcbot;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Plain-chat control: "Hey Bob, come here", "bob follow me", "Hey Bob, could you guard this house?".
 * Short exact commands are handled instantly by simple rules; longer or polite sentences go to the AI brain
 * (if configured), which answers with a plan. If the AI is off or fails, the rules still work.
 * Only the player who spawned a bot may command it.
 */
final class BotChat {
    private static final Pattern GOTO = Pattern.compile("(?:go ?to|goto|walk to|move to)\\s+(-?\\d+)[ ,]+(-?\\d+)[ ,]+(-?\\d+)");
    private static final String FALLBACK =
        "I can't do that yet. I can: come, follow me, go to x y z, stop, look at me, jump, attack, walk forward/back, sprint, sneak, leave";
    private static final String BRAIN_OFFLINE =
        "my brain is offline, so I only know simple commands: come, follow me, go to x y z, stop, guard, mine/craft/get something, jump, leave";

    /** Bots currently waiting for the AI, so one message can't trigger a pile of requests. */
    private static final Set<String> THINKING = ConcurrentHashMap.newKeySet();

    private BotChat() {}

    static void onChat(ServerPlayer sender, String text) {
        MinecraftServer server = BotBrain.server();
        if (server == null || text == null || BotBrain.BOTS.isEmpty()) return;
        String lower = text.toLowerCase(Locale.ROOT);

        for (BotBrain.Bot bot : BotBrain.BOTS.values()) {
            String n = bot.name().toLowerCase(Locale.ROOT);
            int i = lower.indexOf(n);
            if (i < 0 || i > 14) continue; // the bot's name must be near the start ("hey, bob ...")
            int end = i + n.length();
            if (end < lower.length() && Character.isLetterOrDigit(lower.charAt(end))) continue;
            if (i > 0 && Character.isLetterOrDigit(lower.charAt(i - 1))) continue;

            String rest = text.substring(end).replaceFirst("^[\\s,:!?.]+", "");
            String who = sender.getName().getString();
            if (!bot.owner().isEmpty() && !who.equalsIgnoreCase(bot.owner())) {
                speak(server, bot.name(), "sorry " + who + ", I only listen to " + bot.owner());
                return;
            }
            handle(server, sender, bot, rest);
            return;
        }
    }

    private static String normalize(String rest) {
        return " " + rest.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 -]", " ").replaceAll("\\s+", " ") + " ";
    }

    /** Short commands: rules first. Longer sentences: AI first. Either way the other is the backup. */
    private static void handle(MinecraftServer server, ServerPlayer sender, BotBrain.Bot bot, String rest) {
        String t = normalize(rest);
        int words = t.isBlank() ? 0 : t.trim().split(" ").length;
        boolean brain = BrainConfig.enabled();

        if (brain && words > 3) {
            think(server, sender, bot, rest);
            return;
        }
        if (handleRules(server, sender, bot, t)) return;
        if (brain) {
            think(server, sender, bot, rest);
            return;
        }
        speak(server, bot.name(), FALLBACK);
    }

    private static void think(MinecraftServer server, ServerPlayer sender, BotBrain.Bot bot, String text) {
        String botKey = bot.name().toLowerCase(Locale.ROOT);
        if (!THINKING.add(botKey)) {
            speak(server, bot.name(), "one sec, still thinking");
            return;
        }
        String speakerName = sender.getName().getString();
        JsonObject payload = BrainContext.build(server, bot, sender, text);

        BrainClient.think(payload).whenComplete((plan, error) -> server.execute(() -> {
            THINKING.remove(botKey);
            if (BotBrain.BOTS.get(botKey) == null) return; // bot left while we were thinking
            if (error != null || plan == null) {
                BotBrain.LOG.warn("AI brain failed: {}", error == null ? "empty answer" : error.toString());
                ServerPlayer again = server.getPlayerList().getPlayerByName(speakerName);
                if (again == null || !handleRules(server, again, bot, normalize(text))) {
                    speak(server, bot.name(), BRAIN_OFFLINE);
                }
                return;
            }
            Actions.apply(server, bot, speakerName, plan);
        }));
    }

    /** The simple rule set. Returns false when the sentence isn't something the rules understand. */
    private static boolean handleRules(MinecraftServer server, ServerPlayer sender, BotBrain.Bot bot, String t) {
        String name = bot.name();

        if (any(t, " stop ", " halt ", " stay ", " wait ", " freeze ")) {
            Walker.stop(server, name);
            speak(server, name, "ok, standing still");
            return true;
        }
        if (any(t, " leave ", " go away ", " disconnect ", " goodbye ", " bye ")) {
            Walker.cancel(name);
            speak(server, name, "see you");
            act(server, name, "kill");
            BotBrain.BOTS.remove(name.toLowerCase(Locale.ROOT));
            return true;
        }
        if (any(t, " what are you doing ", " what are you up to ", " status ")) {
            speak(server, name, BrainContext.describeTask(name));
            return true;
        }

        if (any(t, " inventory ", " what do you have ", " what are you carrying ", " what do you carry ")) {
            ServerPlayer self = server.getPlayerList().getPlayerByName(name);
            speak(server, name, self == null ? "I can't check right now" : describeInventory(self));
            return true;
        }

        Matcher m = GOTO.matcher(t);
        if (m.find()) {
            int x = Integer.parseInt(m.group(1)), y = Integer.parseInt(m.group(2)), z = Integer.parseInt(m.group(3));
            Walker.goTo(name, new BlockPos(x, y, z), false);
            speak(server, name, "heading to " + x + " " + y + " " + z);
            return true;
        }
        Requests.Request request = Requests.parse(t);
        if (request != null) {
            ServerPlayer self = server.getPlayerList().getPlayerByName(name);
            if (self == null) return true;
            Walker.cancel(name);
            String giveTo = request.give() ? sender.getName().getString() : null;
            Crafting.Result plan = Missions.startPlan(server, self, name, request.item(), request.count(), giveTo);
            if (!plan.ok()) speak(server, name, plan.error());
            else if (plan.steps().isEmpty()) speak(server, name, giveTo != null ? "coming right over" : "I already have that");
            else speak(server, name, "on it: " + Crafting.describe(plan.steps()) + (giveTo != null ? ", then I'll bring it to you" : ""));
            return true;
        }
        String ownerKey = bot.owner().isEmpty() ? sender.getName().getString() : bot.owner();
        if (any(t, " guard ", " protect ")) {
            Walker.cancel(name);
            Missions.guard(name, sender.blockPosition(), 12);
            speak(server, name, "guarding this spot");
            return true;
        }
        if (any(t, " village ")) {
            Walker.cancel(name);
            Missions.explore(name, 80, true, ownerKey);
            speak(server, name, "ok, I'll look for a village");
            return true;
        }
        if (any(t, " explore ", " wander ", " scout ")) {
            Walker.cancel(name);
            Missions.explore(name, 60, false, ownerKey);
            speak(server, name, "off to explore");
            return true;
        }
        if (any(t, " follow ")) {
            Walker.follow(name, sender.getName().getString());
            speak(server, name, "right behind you");
            return true;
        }
        if (any(t, " come here ", " come to me ", " come ", " get over here ", " over here ")) {
            Walker.goTo(name, sender.blockPosition(), true);
            speak(server, name, "coming");
            return true;
        }

        // Anything below is a manual body action, which takes over from any walking or mission.
        if (any(t, " look at me ", " face me ", " look here ", " look at us ")) {
            Walker.cancel(name);
            act(server, name, String.format(Locale.ROOT, "look at %.2f %.2f %.2f", sender.getX(), sender.getEyeY(), sender.getZ()));
            speak(server, name, "looking");
        } else if (any(t, " unsneak ", " uncrouch ", " stand up ")) {
            Walker.cancel(name);
            act(server, name, "unsneak");
            speak(server, name, "standing up");
        } else if (any(t, " sneak ", " crouch ")) {
            Walker.cancel(name);
            act(server, name, "sneak");
            speak(server, name, "sneaking");
        } else if (any(t, " sprint ", " run ")) {
            Walker.cancel(name);
            act(server, name, "sprint");
            act(server, name, "move forward");
            speak(server, name, "running");
        } else if (any(t, " jump ")) {
            Walker.cancel(name);
            act(server, name, "jump");
            speak(server, name, "boing");
        } else if (any(t, " keep attacking ", " keep hitting ", " mine ")) {
            Walker.cancel(name);
            act(server, name, "attack continuous");
            speak(server, name, "hitting what's in front of me, say stop to stop");
        } else if (any(t, " attack ", " hit ")) {
            Walker.cancel(name);
            act(server, name, "attack once");
            speak(server, name, "hit");
        } else if (any(t, " forward ", " forwards ")) {
            Walker.cancel(name);
            act(server, name, "move forward");
            speak(server, name, "walking forward");
        } else if (any(t, " backward ", " backwards ", " back ")) {
            Walker.cancel(name);
            act(server, name, "move backward");
            speak(server, name, "walking back");
        } else if (any(t, " left ")) {
            Walker.cancel(name);
            act(server, name, "move left");
            speak(server, name, "going left");
        } else if (any(t, " right ")) {
            Walker.cancel(name);
            act(server, name, "move right");
            speak(server, name, "going right");
        } else if (any(t, " hi ", " hello ", " hey ", " how are you ", " sup ")) {
            speak(server, name, "hey " + sender.getName().getString());
        } else {
            return false;
        }
        return true;
    }

    private static String describeInventory(ServerPlayer p) {
        java.util.Map<String, Integer> counts = Gear.counts(p);
        if (counts.isEmpty()) return "I'm not carrying anything useful";
        String list = counts.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue())
            .limit(8)
            .map(e -> e.getValue() + " " + e.getKey().replace('_', ' '))
            .collect(java.util.stream.Collectors.joining(", "));
        return "I have " + list;
    }

    private static boolean any(String text, String... needles) {
        for (String n : needles) {
            if (text.contains(n)) return true;
        }
        return false;
    }

    /** Run one of Carpet's /player actions as the server console, so it works whoever is talking. */
    static void act(MinecraftServer server, String botName, String action) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "player " + botName + " " + action);
    }

    /** Make a bot say something in chat, shown like a normal chat line. */
    static void speak(MinecraftServer server, String botName, String message) {
        server.getPlayerList().broadcastSystemMessage(Component.literal("<" + botName + "> " + message), false);
    }
}
