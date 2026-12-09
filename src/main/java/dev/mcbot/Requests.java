package dev.mcbot;

import java.util.Locale;

/**
 * Understands "mine 10 iron", "get 3 torches", "craft a stone pickaxe", "smelt 5 iron", "chop some wood".
 * Pure Java (tested in tools/CraftingCheck.java).
 */
final class Requests {
    /** give = bring the items to the player afterwards ("give me 10 cobblestone"). */
    record Request(String item, int count, boolean give) {
        Request(String item, int count) {
            this(item, count, false);
        }
    }

    private Requests() {}

    private static boolean isVerb(String w) {
        return switch (w) {
            case "mine", "dig", "chop", "get", "collect", "gather", "fetch", "craft", "make", "smelt", "cook", "give", "bring", "hand", "hunt", "kill" -> true;
            default -> false;
        };
    }

    private static Integer number(String w) {
        try {
            return Integer.parseInt(w);
        } catch (NumberFormatException e) {
            return switch (w) {
                case "a", "an", "one" -> 1;
                case "two" -> 2;
                case "three" -> 3;
                case "four" -> 4;
                case "five" -> 5;
                case "ten" -> 10;
                default -> null;
            };
        }
    }

    /** null when the sentence isn't a request for an item. */
    static Request parse(String text) {
        String[] words = text.toLowerCase(Locale.ROOT).trim().split("[^a-z0-9_]+");
        int v = -1;
        for (int i = 0; i < words.length; i++) {
            if (isVerb(words[i])) {
                v = i;
                break;
            }
        }
        if (v < 0) return null;
        String verb = words[v];
        boolean smelting = verb.equals("smelt") || verb.equals("cook");
        boolean give = verb.equals("give") || verb.equals("bring") || verb.equals("hand");

        int i = v + 1;
        boolean explicitCount = false;
        int count = 0;
        while (i < words.length && (words[i].equals("some") || words[i].equals("me") || words[i].equals("the") || words[i].equals("of"))) i++;
        if (i < words.length) {
            Integer n = number(words[i]);
            if (n != null) {
                count = n;
                explicitCount = true;
                i++;
            }
        }
        while (i < words.length && (words[i].equals("of") || words[i].equals("the"))) i++;
        if (i >= words.length) return null;

        String first = words[i];
        String second = i + 1 < words.length ? words[i + 1] : "";
        String item = item(first, second, smelting);
        if (item == null) return null;

        boolean gathering = Crafting.RAW.contains(item);
        if (!explicitCount) count = gathering ? 5 : item.startsWith("cooked_") ? 4 : 1;
        return new Request(item, Math.max(1, Math.min(64, count)), give);
    }

    private static String item(String first, String second, boolean smelting) {
        boolean pick = second.equals("pickaxe") || second.equals("pick");
        boolean sword = second.equals("sword");
        switch (first) {
            case "wooden", "wood", "stone", "iron" -> {
                if (pick) return first.equals("wood") ? "wooden_pickaxe" : first.equals("wooden") ? "wooden_pickaxe" : first + "_pickaxe";
                if (sword) return first.equals("wooden") || first.equals("wood") ? "wooden_sword" : first + "_sword";
                if (second.startsWith("ingot")) return first.equals("iron") ? "iron_ingot" : null;
            }
            default -> { }
        }
        if (first.equals("crafting") && second.equals("table")) return "crafting_table";
        if (first.equals("cooked") || first.equals("roast")) {
            return switch (second) {
                case "beef", "steak" -> "cooked_beef";
                case "pork", "porkchop", "porkchops" -> "cooked_porkchop";
                case "mutton" -> "cooked_mutton";
                case "chicken" -> "cooked_chicken";
                default -> null;
            };
        }
        if (first.equals("raw") && second.equals("iron")) return "raw_iron";
        return switch (first) {
            case "iron" -> smelting ? "iron_ingot" : "raw_iron";
            case "ingot", "ingots", "iron_ingot", "iron_ingots" -> "iron_ingot";
            case "wood", "log", "logs", "oak_log", "oak_logs", "tree", "trees" -> "oak_log";
            case "plank", "planks", "oak_planks" -> "oak_planks";
            case "stone", "cobble", "cobblestone" -> "cobblestone";
            case "stick", "sticks" -> "stick";
            case "table", "crafting_table", "workbench" -> "crafting_table";
            case "torch", "torches" -> "torch";
            case "furnace", "furnaces" -> "furnace";
            case "coal" -> "coal";
            case "diamond", "diamonds" -> "diamond";
            case "sand" -> "sand";
            case "dirt" -> "dirt";
            case "gravel" -> "gravel";
            case "pickaxe", "pick" -> "wooden_pickaxe";
            case "sword" -> "wooden_sword";
            case "raw_iron" -> "raw_iron";
            case "food", "steak", "steaks", "meal", "meals", "meat" -> "cooked_beef";
            case "cooked_beef" -> "cooked_beef";
            case "beef", "cow", "cows" -> "beef";
            case "pork", "porkchop", "porkchops", "pig", "pigs" -> "porkchop";
            case "mutton", "sheep" -> "mutton";
            case "chicken", "chickens" -> "chicken";
            default -> null;
        };
    }
}
