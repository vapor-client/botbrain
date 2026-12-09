package dev.mcbot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.fabricmc.loader.api.FabricLoader;

/** Reads config/botbrain.properties (created with placeholders on first run). */
final class BrainConfig {
    private static final String DEFAULT = """
        # BotBrain AI settings.
        # brain.url   = address of your Cloudflare "brain" Worker, e.g. https://botbrain-brain.YOURNAME.workers.dev
        # brain.token = the same secret you stored as BRAIN_TOKEN in that Worker
        brain.url=https://botbrain-brain.YOURNAME.workers.dev
        brain.token=
        brain.timeout.seconds=15
        """;

    private static volatile String url = "";
    private static volatile String token = "";
    private static volatile int timeout = 15;

    private BrainConfig() {}

    static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("botbrain.properties");
        Properties props = new Properties();
        try {
            if (Files.exists(file)) {
                try (var in = Files.newInputStream(file)) {
                    props.load(in);
                }
            } else {
                Files.writeString(file, DEFAULT);
            }
        } catch (IOException e) {
            BotBrain.LOG.warn("Couldn't read {}: {}", file, e.toString());
        }
        url = props.getProperty("brain.url", "").trim().replaceAll("/+$", "");
        token = props.getProperty("brain.token", "").trim();
        try {
            timeout = Math.max(3, Math.min(60, Integer.parseInt(props.getProperty("brain.timeout.seconds", "15").trim())));
        } catch (NumberFormatException e) {
            timeout = 15;
        }
        BotBrain.LOG.info("AI brain is {}", enabled() ? "ON" : "OFF (set brain.url and brain.token in config/botbrain.properties)");
    }

    static boolean enabled() {
        return !url.isEmpty() && !url.contains("YOURNAME") && token.length() >= 16;
    }

    static String url() { return url; }

    static String token() { return token; }

    static int timeoutSeconds() { return timeout; }
}
