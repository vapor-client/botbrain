package dev.mcbot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Bridges the planner's plain item names ("oak_log", "stone_pickaxe") to real Minecraft items and blocks:
 * counting and moving things in a bot's inventory, which blocks count as a target, and picking the best tool.
 * "oak_log" stands for any kind of log.
 */
final class Gear {
    private static volatile Map<String, Item> known;

    private Gear() {}

    private static Map<String, Item> known() {
        Map<String, Item> m = known;
        if (m == null) {
            m = new LinkedHashMap<>();
            m.put("oak_planks", Items.OAK_PLANKS);
            m.put("stick", Items.STICK);
            m.put("crafting_table", Items.CRAFTING_TABLE);
            m.put("wooden_pickaxe", Items.WOODEN_PICKAXE);
            m.put("wooden_sword", Items.WOODEN_SWORD);
            m.put("stone_pickaxe", Items.STONE_PICKAXE);
            m.put("iron_pickaxe", Items.IRON_PICKAXE);
            m.put("stone_sword", Items.STONE_SWORD);
            m.put("iron_sword", Items.IRON_SWORD);
            m.put("furnace", Items.FURNACE);
            m.put("torch", Items.TORCH);
            m.put("cobblestone", Items.COBBLESTONE);
            m.put("coal", Items.COAL);
            m.put("raw_iron", Items.RAW_IRON);
            m.put("iron_ingot", Items.IRON_INGOT);
            m.put("diamond", Items.DIAMOND);
            m.put("sand", Items.SAND);
            m.put("dirt", Items.DIRT);
            m.put("gravel", Items.GRAVEL);
            m.put("beef", Items.BEEF);
            m.put("porkchop", Items.PORKCHOP);
            m.put("mutton", Items.MUTTON);
            m.put("chicken", Items.CHICKEN);
            m.put("cooked_beef", Items.COOKED_BEEF);
            m.put("cooked_porkchop", Items.COOKED_PORKCHOP);
            m.put("cooked_mutton", Items.COOKED_MUTTON);
            m.put("cooked_chicken", Items.COOKED_CHICKEN);
            known = m;
        }
        return m;
    }

    static Item item(String name) {
        return known().get(name);
    }

    private static boolean matches(ItemStack stack, String name) {
        if (stack.isEmpty()) return false;
        if (name.equals("oak_log")) return stack.is(ItemTags.LOGS);
        Item item = item(name);
        return item != null && stack.is(item);
    }

    static Map<String, Integer> counts(ServerPlayer p) {
        Map<String, Integer> counts = new HashMap<>();
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(ItemTags.LOGS)) {
                counts.merge("oak_log", stack.getCount(), Integer::sum);
                continue;
            }
            for (Map.Entry<String, Item> e : known().entrySet()) {
                if (stack.is(e.getValue())) {
                    counts.merge(e.getKey(), stack.getCount(), Integer::sum);
                    break;
                }
            }
        }
        return counts;
    }

    static int count(ServerPlayer p, String name) {
        int total = 0;
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (matches(stack, name)) total += stack.getCount();
        }
        return total;
    }

    /** Takes n of an item out of the inventory. Returns false (changing nothing) if there isn't enough. */
    static boolean remove(ServerPlayer p, String name, int n) {
        if (count(p, name) < n) return false;
        Inventory inv = p.getInventory();
        int left = n;
        for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
            ItemStack stack = inv.getItem(i);
            if (!matches(stack, name)) continue;
            int take = Math.min(left, stack.getCount());
            stack.shrink(take);
            left -= take;
            if (stack.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
        }
        return true;
    }

    /** Takes n of an item out of the inventory and returns the actual stacks (so logs keep their wood type). */
    static List<ItemStack> take(ServerPlayer p, String name, int n) {
        List<ItemStack> taken = new ArrayList<>();
        if (count(p, name) < n) return taken;
        Inventory inv = p.getInventory();
        int left = n;
        for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
            ItemStack stack = inv.getItem(i);
            if (!matches(stack, name)) continue;
            ItemStack part = stack.split(Math.min(left, stack.getCount()));
            left -= part.getCount();
            taken.add(part);
            if (stack.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
        }
        return taken;
    }

    /** What the bot will eat, best first. Raw chicken, rotten flesh and spider eyes are never eaten. */
    private static Item[] foods() {
        return new Item[] {
            Items.COOKED_BEEF, Items.COOKED_PORKCHOP, Items.COOKED_MUTTON, Items.COOKED_SALMON, Items.COOKED_COD,
            Items.COOKED_CHICKEN, Items.BAKED_POTATO, Items.BREAD, Items.CARROT, Items.APPLE, Items.MELON_SLICE,
            Items.SWEET_BERRIES, Items.BEEF, Items.PORKCHOP, Items.MUTTON,
        };
    }

    /** Inventory slot of the best food, skipping one reserved item (something being delivered). -1 if none. */
    static int bestFoodSlot(ServerPlayer p, Item reserved) {
        Inventory inv = p.getInventory();
        for (Item food : foods()) {
            if (food == reserved) continue;
            for (int i = 0; i < 36; i++) {
                ItemStack stack = inv.getItem(i);
                if (!stack.isEmpty() && stack.is(food)) return i;
            }
        }
        return -1;
    }

    static int foodCount(ServerPlayer p) {
        int total = 0;
        Inventory inv = p.getInventory();
        for (Item food : foods()) {
            for (int i = 0; i < 36; i++) {
                ItemStack stack = inv.getItem(i);
                if (!stack.isEmpty() && stack.is(food)) total += stack.getCount();
            }
        }
        return total;
    }

    /** Moves the item in this inventory slot into the hand (swapping it into the last hotbar slot if needed). */
    static boolean equipSlot(MinecraftServer server, ServerPlayer p, String botName, int slot) {
        Inventory inv = p.getInventory();
        int hotbar = slot;
        if (slot >= 9) {
            ItemStack item = inv.getItem(slot);
            ItemStack other = inv.getItem(8);
            inv.setItem(slot, other);
            inv.setItem(8, item);
            hotbar = 8;
        }
        BotChat.act(server, botName, "hotbar " + (hotbar + 1));
        return true;
    }

    /** Puts the best sword in the bot's hand, if it has one. Returns whether it found one. */
    static boolean equipWeapon(MinecraftServer server, ServerPlayer p, String botName) {
        Item[] ranked = {Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD, Items.STONE_SWORD, Items.WOODEN_SWORD};
        Inventory inv = p.getInventory();
        for (Item sword : ranked) {
            for (int i = 0; i < 36; i++) {
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty() || !stack.is(sword)) continue;
                int hotbar = i;
                if (i >= 9) { // swap it into the last hotbar slot
                    ItemStack other = inv.getItem(8);
                    inv.setItem(i, other);
                    inv.setItem(8, stack);
                    hotbar = 8;
                }
                BotChat.act(server, botName, "hotbar " + (hotbar + 1));
                return true;
            }
        }
        return false;
    }

    /** Adds n of an item to the inventory. Returns false if it didn't all fit. */
    static boolean give(ServerPlayer p, String name, int n) {
        Item item = item(name);
        if (item == null) return false;
        int max = new ItemStack(item, 1).getMaxStackSize();
        int left = n;
        while (left > 0) {
            int take = Math.min(left, max);
            if (!p.getInventory().add(new ItemStack(item, take))) return false;
            left -= take;
        }
        return true;
    }

    /** Does this block count as the thing we're gathering? (Stone drops cobblestone; grass drops dirt.) */
    static boolean matchesBlock(String target, BlockState state) {
        return switch (target) {
            case "oak_log" -> state.is(BlockTags.LOGS);
            case "cobblestone" -> state.is(Blocks.STONE);
            case "coal" -> state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE);
            case "raw_iron" -> state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE);
            case "diamond" -> state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE);
            case "sand" -> state.is(Blocks.SAND);
            case "dirt" -> state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK);
            case "gravel" -> state.is(Blocks.GRAVEL);
            default -> false;
        };
    }

    /**
     * Puts the best tool for this block in the bot's hand. Returns false if the block needs a tool the bot doesn't have
     * (so mining it would give nothing).
     */
    static boolean equipBestTool(MinecraftServer server, ServerPlayer p, String botName, BlockState state) {
        Inventory inv = p.getInventory();
        boolean needsTool = state.requiresCorrectToolForDrops();
        int best = -1;
        float bestSpeed = 1.0F; // bare hands
        for (int i = 0; i < 36; i++) { // hotbar 0-8, then the main inventory
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (needsTool && !stack.isCorrectToolForDrops(state)) continue;
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                best = i;
            }
        }
        if (best < 0) return !needsTool; // bare hands are fine unless the block needs a tool
        int hotbar = best;
        if (best >= 9) { // swap it into the last hotbar slot
            ItemStack tool = inv.getItem(best);
            ItemStack other = inv.getItem(8);
            inv.setItem(best, other);
            inv.setItem(8, tool);
            hotbar = 8;
        }
        BotChat.act(server, botName, "hotbar " + (hotbar + 1));
        return true;
    }
}
