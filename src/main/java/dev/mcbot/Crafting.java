package dev.mcbot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The crafting planner: given a target item and what the bot already carries, work out the ordered steps
 * (gather raw materials, craft, smelt), including the tools needed along the way.
 * Pure Java with no Minecraft classes so it is tested on its own (tools/CraftingCheck.java).
 * Starter recipe table: extend recipe(), RAW, toolFor() and needsTable() to teach it more.
 */
final class Crafting {
    enum Type { GATHER, CRAFT, SMELT }

    /** GATHER: count = items wanted. CRAFT/SMELT: count = how many times to craft/smelt. */
    record Step(Type type, String item, int count) {}

    record Result(List<Step> steps, String error) {
        boolean ok() { return error == null; }
    }

    enum Kind { CRAFT, SMELT }

    record Input(String item, int n) {}

    record Recipe(Kind kind, int out, List<Input> inputs) {}

    /** Raw food, got by hunting the matching animal (cow, pig, sheep, chicken). */
    static final Set<String> HUNTED = Set.of("beef", "porkchop", "mutton", "chicken");

    /** Items you get by mining, chopping or hunting rather than crafting. ("oak_log" stands for any kind of log.) */
    static final Set<String> RAW = Set.of(
        "oak_log", "cobblestone", "raw_iron", "coal", "diamond", "sand", "dirt", "gravel",
        "beef", "porkchop", "mutton", "chicken");

    /** Something to get: an item and how many of it. */
    record Want(String item, int count) {}

    static boolean isHunted(String item) {
        return HUNTED.contains(item);
    }

    private Crafting() {}

    /** The tool needed to harvest a raw item (null = bare hands are fine). */
    static String toolFor(String item) {
        return switch (item) {
            case "cobblestone", "coal" -> "wooden_pickaxe";
            case "raw_iron" -> "stone_pickaxe";
            case "diamond" -> "iron_pickaxe";
            default -> null;
        };
    }

    /** Recipes that need the 3x3 grid of a crafting table (the rest fit in the 2x2 inventory grid). */
    static boolean needsTable(String item) {
        return switch (item) {
            case "wooden_pickaxe", "wooden_sword", "stone_pickaxe", "iron_pickaxe", "stone_sword", "iron_sword", "furnace" -> true;
            default -> false;
        };
    }

    static Recipe recipe(String item) {
        return switch (item) {
            case "oak_planks" -> new Recipe(Kind.CRAFT, 4, List.of(new Input("oak_log", 1)));
            case "stick" -> new Recipe(Kind.CRAFT, 4, List.of(new Input("oak_planks", 2)));
            case "crafting_table" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("oak_planks", 4)));
            case "wooden_pickaxe" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("oak_planks", 3), new Input("stick", 2)));
            case "wooden_sword" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("oak_planks", 2), new Input("stick", 1)));
            case "stone_pickaxe" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("cobblestone", 3), new Input("stick", 2)));
            case "stone_sword" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("cobblestone", 2), new Input("stick", 1)));
            case "iron_sword" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("iron_ingot", 2), new Input("stick", 1)));
            case "furnace" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("cobblestone", 8)));
            case "torch" -> new Recipe(Kind.CRAFT, 4, List.of(new Input("coal", 1), new Input("stick", 1)));
            case "iron_ingot" -> new Recipe(Kind.SMELT, 1, List.of(new Input("raw_iron", 1)));
            case "cooked_beef" -> new Recipe(Kind.SMELT, 1, List.of(new Input("beef", 1)));
            case "cooked_porkchop" -> new Recipe(Kind.SMELT, 1, List.of(new Input("porkchop", 1)));
            case "cooked_mutton" -> new Recipe(Kind.SMELT, 1, List.of(new Input("mutton", 1)));
            case "cooked_chicken" -> new Recipe(Kind.SMELT, 1, List.of(new Input("chicken", 1)));
            case "iron_pickaxe" -> new Recipe(Kind.CRAFT, 1, List.of(new Input("iron_ingot", 3), new Input("stick", 2)));
            default -> null;
        };
    }

    static boolean knows(String item) {
        return RAW.contains(item) || recipe(item) != null;
    }

    static Result plan(String target, int count, Map<String, Integer> inventory) {
        return planMany(List.of(new Want(target, count)), inventory);
    }

    /** Plans several things in order, sharing one inventory (so ingredients aren't counted twice). */
    static Result planMany(List<Want> wants, Map<String, Integer> inventory) {
        Map<String, Integer> inv = new HashMap<>(inventory);
        List<Step> steps = new ArrayList<>();
        try {
            for (Want w : wants) {
                if (!knows(w.item())) return new Result(List.of(), "I don't know how to get " + w.item().replace('_', ' '));
                ensure(w.item(), w.count(), inv, steps, 0);
            }
        } catch (IllegalStateException e) {
            return new Result(List.of(), e.getMessage());
        }
        return new Result(mergeGathers(steps), null);
    }

    private static void ensure(String item, int qty, Map<String, Integer> inv, List<Step> steps, int depth) {
        if (depth > 16) throw new IllegalStateException("recipe loop while working out " + item);

        // Use what we already have first.
        int have = inv.getOrDefault(item, 0);
        int useNow = Math.min(have, qty);
        if (useNow > 0) inv.put(item, have - useNow);
        int missing = qty - useNow;
        if (missing == 0) return;

        Recipe r = recipe(item);
        if (r != null) {
            int times = (missing + r.out() - 1) / r.out();
            if (needsTable(item)) {
                ensure("crafting_table", 1, inv, steps, depth + 1);
                inv.merge("crafting_table", 1, Integer::sum); // placed once and reused, not consumed
            }
            for (Input in : r.inputs()) ensure(in.item(), in.n() * times, inv, steps, depth + 1);
            if (r.kind() == Kind.SMELT) {
                // A furnace is placed once and reused; fuel is consumed (1 coal smelts 8 items).
                ensure("furnace", 1, inv, steps, depth + 1);
                inv.merge("furnace", 1, Integer::sum);
                ensure("coal", (times + 7) / 8, inv, steps, depth + 1);
            }
            steps.add(new Step(r.kind() == Kind.CRAFT ? Type.CRAFT : Type.SMELT, item, times));
            int surplus = times * r.out() - missing; // keep what the recipe made beyond what we needed
            if (surplus > 0) inv.merge(item, surplus, Integer::sum);
            return;
        }

        if (RAW.contains(item)) {
            String tool = toolFor(item);
            if (tool != null) {
                ensure(tool, 1, inv, steps, depth + 1);
                inv.merge(tool, 1, Integer::sum); // tools aren't consumed
            }
            steps.add(new Step(Type.GATHER, item, missing));
            return;
        }
        throw new IllegalStateException("I don't know how to get " + item.replace('_', ' '));
    }

    /** Fold repeated gathers of the same item into the first one (fewer trips). */
    private static List<Step> mergeGathers(List<Step> steps) {
        List<Step> out = new ArrayList<>();
        for (Step s : steps) {
            if (s.type() == Type.GATHER) {
                int at = -1;
                for (int i = 0; i < out.size(); i++) {
                    Step o = out.get(i);
                    if (o.type() == Type.GATHER && o.item().equals(s.item())) {
                        at = i;
                        break;
                    }
                }
                if (at >= 0) {
                    out.set(at, new Step(Type.GATHER, s.item(), out.get(at).count() + s.count()));
                    continue;
                }
            }
            out.add(s);
        }
        return out;
    }

    static String describe(List<Step> steps) {
        List<String> parts = new ArrayList<>();
        for (Step s : steps) {
            String name = s.item().replace('_', ' ');
            parts.add(switch (s.type()) {
                case GATHER -> "get " + s.count() + " " + name;
                case CRAFT -> "craft " + name + (s.count() > 1 ? " x" + s.count() : "");
                case SMELT -> "smelt " + name + (s.count() > 1 ? " x" + s.count() : "");
            });
        }
        return String.join(", ", parts);
    }
}
