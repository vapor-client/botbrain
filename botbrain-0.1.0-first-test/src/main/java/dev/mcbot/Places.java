package dev.mcbot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;

/** Named places each player has told their bots about ("home", "village", ...). Saved in config/botbrain-places.properties. */
final class Places {
    private static final Map<String, Map<String, BlockPos>> DATA = new ConcurrentHashMap<>();

    private Places() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("botbrain-places.properties");
    }

    static String clean(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9_-]", "_");
    }

    static synchronized void load() {
        DATA.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        Properties props = new Properties();
        try (var in = Files.newInputStream(f)) {
            props.load(in);
        } catch (IOException e) {
            BotBrain.LOG.warn("Couldn't read places: {}", e.toString());
            return;
        }
        for (String key : props.stringPropertyNames()) {
            int slash = key.indexOf('/');
            String[] xyz = props.getProperty(key).split(",");
            if (slash <= 0 || xyz.length != 3) continue;
            try {
                BlockPos pos = new BlockPos(Integer.parseInt(xyz[0].trim()), Integer.parseInt(xyz[1].trim()), Integer.parseInt(xyz[2].trim()));
                DATA.computeIfAbsent(key.substring(0, slash), o -> new ConcurrentHashMap<>()).put(key.substring(slash + 1), pos);
            } catch (NumberFormatException ignored) {
                // skip a damaged line
            }
        }
    }

    static synchronized void set(String owner, String name, BlockPos pos) {
        DATA.computeIfAbsent(clean(owner), o -> new ConcurrentHashMap<>()).put(clean(name), pos);
        save();
    }

    static BlockPos get(String owner, String name) {
        Map<String, BlockPos> m = DATA.get(clean(owner));
        return m == null ? null : m.get(clean(name));
    }

    static Map<String, BlockPos> all(String owner) {
        Map<String, BlockPos> m = DATA.get(clean(owner));
        return m == null ? Collections.emptyMap() : m;
    }

    private static void save() {
        Properties props = new Properties();
        DATA.forEach((owner, places) -> places.forEach((name, p) ->
            props.setProperty(owner + "/" + name, p.getX() + "," + p.getY() + "," + p.getZ())));
        try (var out = Files.newOutputStream(file())) {
            props.store(out, "BotBrain remembered places (owner/name=x,y,z)");
        } catch (IOException e) {
            BotBrain.LOG.warn("Couldn't save places: {}", e.toString());
        }
    }
}
