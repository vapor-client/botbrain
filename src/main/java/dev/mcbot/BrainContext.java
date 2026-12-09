package dev.mcbot;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** A small snapshot of the bot's situation, sent to the AI with each request. */
final class BrainContext {
    private BrainContext() {}

    static JsonObject build(MinecraftServer server, BotBrain.Bot bot, ServerPlayer speaker, String message) {
        JsonObject o = new JsonObject();
        String speakerName = speaker.getName().getString();
        o.addProperty("bot", bot.name());
        o.addProperty("speaker", speakerName);
        o.addProperty("message", message);
        o.add("speaker_pos", pos(speaker.blockPosition()));

        ServerPlayer p = server.getPlayerList().getPlayerByName(bot.name());
        if (p != null) {
            o.add("pos", pos(p.blockPosition()));
            o.addProperty("health", Math.round(p.getHealth()));
            o.addProperty("food", p.getFoodData().getFoodLevel());
            o.add("inventory", inventory(p));
        }
        o.addProperty("task", describeTask(bot.name()));

        String ownerKey = bot.owner().isEmpty() ? speakerName : bot.owner();
        JsonObject places = new JsonObject();
        for (Map.Entry<String, BlockPos> e : Places.all(ownerKey).entrySet()) {
            places.add(e.getKey(), pos(e.getValue()));
        }
        o.add("places", places);
        return o;
    }

    static String describeTask(String bot) {
        String danger = Danger.describe(bot);
        if (danger != null) return danger;
        String mission = Missions.describe(bot);
        if (mission != null) return mission;
        String walking = Walker.describe(bot);
        return walking != null ? walking : "idle";
    }

    private static JsonArray pos(BlockPos p) {
        JsonArray a = new JsonArray();
        a.add(p.getX());
        a.add(p.getY());
        a.add(p.getZ());
        return a;
    }

    private static JsonArray inventory(ServerPlayer p) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) counts.merge(stack.getHoverName().getString(), stack.getCount(), Integer::sum);
        }
        JsonArray out = new JsonArray();
        List<Map.Entry<String, Integer>> sorted = counts.entrySet().stream()
            .sorted((x, y) -> y.getValue() - x.getValue())
            .limit(8)
            .toList();
        for (Map.Entry<String, Integer> e : sorted) out.add(e.getValue() + " " + e.getKey());
        return out;
    }
}
