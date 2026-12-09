package dev.mcbot;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BotBrain: spawn/remove Carpet fake players with /bot, talk to them in plain chat (an AI turns sentences into actions), and walk them around.
 * The bodies are Carpet's fake players; this mod drives them by running Carpet's own /player command,
 * so it keeps working whenever Carpet does.
 */
public final class BotBrain implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("botbrain");

    /** A bot we spawned. owner is empty when it was spawned from the console (anyone may talk to it). */
    public record Bot(String name, String owner) {}

    /** Lower-case bot name -> bot. */
    public static final Map<String, Bot> BOTS = new ConcurrentHashMap<>();

    private static volatile MinecraftServer server;

    public static MinecraftServer server() {
        return server;
    }

    @Override
    public void onInitialize() {
        BrainConfig.load();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            Places.load();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            BOTS.clear();
            Walker.clear();
            Missions.clear();
            Survival.clear();
            Danger.clear();
            server = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(Danger::tick);
        ServerTickEvents.END_SERVER_TICK.register(Walker::tick);
        ServerTickEvents.END_SERVER_TICK.register(Missions::tick);
        ServerTickEvents.END_SERVER_TICK.register(Survival::tick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> BotCommands.register(dispatcher));
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> BotChat.onChat(sender, message.signedContent()));
        LOG.info("BotBrain loaded. It needs the Carpet mod for the bots' bodies. Run /bot diagnose to check your setup.");
    }
}
