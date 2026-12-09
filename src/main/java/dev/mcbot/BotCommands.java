package dev.mcbot;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /bot list | reload | help | diagnose
 * /bot <name> spawn | leave
 * /bot <name> come | follow | stop | goto <x> <y> <z>
 * /bot <name> do <carpet action>     e.g. "do move forward"
 * /bot <name> say <message>
 * Spawning uses Carpet's own permission check. Controlling a bot is limited to the player who spawned it
 * (or the console), so nobody can boss around someone else's bot.
 */
final class BotCommands {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private BotCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("bot")
            .then(literal("list").executes(BotCommands::list))
            .then(literal("reload").executes(BotCommands::reload))
            .then(literal("help").executes(BotCommands::help))
            .then(literal("diagnose").executes(BotCommands::diagnose))
            .then(argument("name", StringArgumentType.word())
                .then(literal("spawn").executes(BotCommands::spawn))
                .then(literal("leave").executes(BotCommands::leave))
                .then(literal("come").executes(BotCommands::come))
                .then(literal("follow").executes(BotCommands::follow))
                .then(literal("stop").executes(BotCommands::stop))
                .then(literal("goto")
                    .then(argument("x", IntegerArgumentType.integer())
                        .then(argument("y", IntegerArgumentType.integer())
                            .then(argument("z", IntegerArgumentType.integer()).executes(BotCommands::gotoPos)))))
                .then(literal("do")
                    .then(argument("action", StringArgumentType.greedyString()).executes(BotCommands::doAction)))
                .then(literal("say")
                    .then(argument("message", StringArgumentType.greedyString()).executes(BotCommands::say)))));
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        String text = BotBrain.BOTS.isEmpty()
            ? "No bots spawned."
            : "Bots: " + String.join(", ", BotBrain.BOTS.values().stream().map(BotBrain.Bot::name).toList());
        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        BrainConfig.load();
        Places.load();
        String msg = BrainConfig.enabled()
            ? "Reloaded. The AI brain is ON."
            : "Reloaded. The AI brain is OFF (set brain.url and brain.token in config/botbrain.properties).";
        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static void reply(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.literal(text), false);
    }

    private static int help(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        reply(src, "BotBrain commands:");
        reply(src, "/bot <name> spawn | leave | come | follow | stop | goto x y z");
        reply(src, "/bot <name> do <carpet action> | say <text>");
        reply(src, "/bot list | reload | diagnose");
        reply(src, "Or just chat with a spawned bot: \"Hey Bob, come here\", \"Bob get some wood\", \"Bob could you guard this house\"");
        return 1;
    }

    /** One-stop check for a first test: shows what is installed and what is switched on. */
    private static int diagnose(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        FabricLoader loader = FabricLoader.getInstance();
        String mine = loader.getModContainer("botbrain").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
        String minecraft = loader.getModContainer("minecraft").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
        String carpet = loader.getModContainer("carpet").map(c -> "yes, " + c.getMetadata().getVersion().getFriendlyString()).orElse("NO - install Carpet for this Minecraft version");
        String brain = "OFF (optional: set brain.url and brain.token in config/botbrain.properties, then /bot reload)";
        if (BrainConfig.enabled()) {
            String host = BrainConfig.url();
            try {
                host = java.net.URI.create(BrainConfig.url()).getHost();
            } catch (RuntimeException ignored) {
                // show the raw address
            }
            brain = "ON (" + host + ")";
        }
        reply(src, "BotBrain " + mine + " on Minecraft " + minecraft);
        reply(src, "Carpet installed: " + carpet);
        reply(src, "AI brain: " + brain);
        reply(src, "Bots: " + (BotBrain.BOTS.isEmpty() ? "none yet. Try /bot Bob spawn" : String.join(", ", BotBrain.BOTS.values().stream().map(BotBrain.Bot::name).toList())));
        reply(src, "Config folder: " + loader.getConfigDir());
        return 1;
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!checkName(src, name) || !checkCarpet(src)) return 0;
        if (BotBrain.BOTS.containsKey(name.toLowerCase(Locale.ROOT))) {
            src.sendFailure(Component.literal(name + " is already here."));
            return 0;
        }
        ServerPlayer player = src.getPlayer();
        String owner = player == null ? "" : player.getName().getString();
        // Run Carpet's command as the sender, so the bot appears where they stand and Carpet checks permission.
        src.getServer().getCommands().performPrefixedCommand(src, "player " + name + " spawn");
        BotBrain.BOTS.put(name.toLowerCase(Locale.ROOT), new BotBrain.Bot(name, owner));
        src.sendSuccess(() -> Component.literal("Asked Carpet to spawn " + name + ". Talk to it in chat: \"hey " + name + ", come here\""), false);
        return 1;
    }

    private static int leave(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null || !checkCarpet(src)) return 0;
        Walker.cancel(bot.name());
        src.getServer().getCommands().performPrefixedCommand(src, "player " + bot.name() + " kill");
        BotBrain.BOTS.remove(bot.name().toLowerCase(Locale.ROOT));
        src.sendSuccess(() -> Component.literal(bot.name() + " left."), false);
        return 1;
    }

    private static int come(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null) return 0;
        ServerPlayer player = src.getPlayer();
        if (player == null) {
            src.sendFailure(Component.literal("Only a player can call a bot over."));
            return 0;
        }
        Walker.goTo(bot.name(), player.blockPosition(), true);
        src.sendSuccess(() -> Component.literal(bot.name() + " is coming."), false);
        return 1;
    }

    private static int follow(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null) return 0;
        ServerPlayer player = src.getPlayer();
        if (player == null) {
            src.sendFailure(Component.literal("Only a player can be followed."));
            return 0;
        }
        Walker.follow(bot.name(), player.getName().getString());
        src.sendSuccess(() -> Component.literal(bot.name() + " is following you."), false);
        return 1;
    }

    private static int stop(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null) return 0;
        Walker.stop(src.getServer(), bot.name());
        src.sendSuccess(() -> Component.literal(bot.name() + " stopped."), false);
        return 1;
    }

    private static int gotoPos(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null) return 0;
        int x = IntegerArgumentType.getInteger(ctx, "x");
        int y = IntegerArgumentType.getInteger(ctx, "y");
        int z = IntegerArgumentType.getInteger(ctx, "z");
        Walker.goTo(bot.name(), new BlockPos(x, y, z), false);
        src.sendSuccess(() -> Component.literal(bot.name() + " is heading to " + x + " " + y + " " + z), false);
        return 1;
    }

    private static int doAction(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null || !checkCarpet(src)) return 0;
        Walker.cancel(bot.name());
        src.getServer().getCommands().performPrefixedCommand(src, "player " + bot.name() + " " + StringArgumentType.getString(ctx, "action"));
        return 1;
    }

    private static int say(CommandContext<CommandSourceStack> ctx) {
        BotBrain.Bot bot = controlled(ctx);
        if (bot == null) return 0;
        BotChat.speak(ctx.getSource().getServer(), bot.name(), StringArgumentType.getString(ctx, "message"));
        return 1;
    }

    /** The named bot, if it exists and the sender is allowed to control it; otherwise reports why and returns null. */
    private static BotBrain.Bot controlled(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        BotBrain.Bot bot = BotBrain.BOTS.get(name.toLowerCase(Locale.ROOT));
        if (bot == null) {
            src.sendFailure(Component.literal("No bot called " + name + ". Spawn it first: /bot " + name + " spawn"));
            return null;
        }
        ServerPlayer player = src.getPlayer();
        if (player != null && !bot.owner().isEmpty() && !player.getName().getString().equalsIgnoreCase(bot.owner())) {
            src.sendFailure(Component.literal(bot.name() + " belongs to " + bot.owner() + "."));
            return null;
        }
        return bot;
    }

    private static boolean checkName(CommandSourceStack src, String name) {
        if (!NAME.matcher(name).matches()) {
            src.sendFailure(Component.literal("Bot names must be 3-16 letters, numbers or underscores."));
            return false;
        }
        if (Set.of("list", "help", "reload", "diagnose").contains(name.toLowerCase(Locale.ROOT))) {
            src.sendFailure(Component.literal("\"" + name + "\" is a /bot command word, pick another name."));
            return false;
        }
        return true;
    }

    private static boolean checkCarpet(CommandSourceStack src) {
        if (FabricLoader.getInstance().isModLoaded("carpet")) return true;
        src.sendFailure(Component.literal("The Carpet mod is required for bot bodies. Install Carpet for this Minecraft version."));
        return false;
    }
}
