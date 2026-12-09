package dev.mcbot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stand-alone checks for the crafting planner and request parser (plain javac/java, no Minecraft). */
public final class CraftingCheck {
    static int failures = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failures++;
    }

    static boolean has(List<Crafting.Step> steps, Crafting.Type t, String item, int count) {
        return steps.contains(new Crafting.Step(t, item, count));
    }

    static int index(List<Crafting.Step> steps, Crafting.Type t, String item) {
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).type() == t && steps.get(i).item().equals(item)) return i;
        }
        return -1;
    }

    public static void main(String[] args) {
        Map<String, Integer> none = new HashMap<>();

        // ---- planner ----
        Crafting.Result r = Crafting.plan("wooden_pickaxe", 1, none);
        check("pickaxe from nothing: ok", r.ok());
        check("pickaxe from nothing: 3 logs, a table, then the pickaxe",
            has(r.steps(), Crafting.Type.GATHER, "oak_log", 3) && has(r.steps(), Crafting.Type.CRAFT, "crafting_table", 1)
                && has(r.steps(), Crafting.Type.CRAFT, "wooden_pickaxe", 1));

        Map<String, Integer> kit = new HashMap<>(Map.of("oak_planks", 3, "stick", 2, "crafting_table", 1));
        r = Crafting.plan("wooden_pickaxe", 1, kit);
        check("uses the inventory first", r.ok() && r.steps().equals(List.of(new Crafting.Step(Crafting.Type.CRAFT, "wooden_pickaxe", 1))));
        check("does not modify the caller's inventory", kit.get("oak_planks") == 3 && kit.size() == 3);

        r = Crafting.plan("raw_iron", 3, none);
        check("iron: stone pickaxe is crafted before the iron is gathered",
            r.ok() && index(r.steps(), Crafting.Type.CRAFT, "stone_pickaxe") >= 0
                && index(r.steps(), Crafting.Type.CRAFT, "stone_pickaxe") < index(r.steps(), Crafting.Type.GATHER, "raw_iron"));
        check("iron: wooden pickaxe comes first too",
            index(r.steps(), Crafting.Type.CRAFT, "wooden_pickaxe") < index(r.steps(), Crafting.Type.CRAFT, "stone_pickaxe"));
        check("iron: gathers are merged (one cobblestone step)",
            r.steps().stream().filter(s -> s.type() == Crafting.Type.GATHER && s.item().equals("cobblestone")).count() == 1);

        r = Crafting.plan("iron_ingot", 3, none);
        check("ingot: needs a furnace, coal, and ends with the smelt",
            r.ok() && has(r.steps(), Crafting.Type.CRAFT, "furnace", 1) && has(r.steps(), Crafting.Type.GATHER, "coal", 1)
                && r.steps().get(r.steps().size() - 1).equals(new Crafting.Step(Crafting.Type.SMELT, "iron_ingot", 3)));
        r = Crafting.plan("iron_ingot", 9, none);
        check("ingot: 9 items need 2 coal", has(r.steps(), Crafting.Type.GATHER, "coal", 2));

        r = Crafting.plan("iron_pickaxe", 1, none);
        check("iron pickaxe: plans all the way through smelting", r.ok() && index(r.steps(), Crafting.Type.SMELT, "iron_ingot") >= 0
            && index(r.steps(), Crafting.Type.SMELT, "iron_ingot") < index(r.steps(), Crafting.Type.CRAFT, "iron_pickaxe"));

        r = Crafting.plan("torch", 8, none);
        check("torches: 8 torches = 2 crafts, 2 coal", r.ok() && has(r.steps(), Crafting.Type.CRAFT, "torch", 2) && has(r.steps(), Crafting.Type.GATHER, "coal", 2));

        r = Crafting.plan("stone_sword", 1, none);
        check("stone sword: 2 cobblestone + stick, wooden pickaxe first", r.ok() && has(r.steps(), Crafting.Type.CRAFT, "stone_sword", 1)
            && index(r.steps(), Crafting.Type.CRAFT, "wooden_pickaxe") < index(r.steps(), Crafting.Type.GATHER, "cobblestone"));
        r = Crafting.plan("iron_sword", 1, none);
        check("iron sword: smelts 2 ingots first", r.ok() && has(r.steps(), Crafting.Type.SMELT, "iron_ingot", 2)
            && index(r.steps(), Crafting.Type.SMELT, "iron_ingot") < index(r.steps(), Crafting.Type.CRAFT, "iron_sword"));

        r = Crafting.plan("cooked_beef", 3, none);
        check("steak: hunt beef, furnace and coal, smelt last", r.ok() && has(r.steps(), Crafting.Type.GATHER, "beef", 3)
            && has(r.steps(), Crafting.Type.CRAFT, "furnace", 1) && has(r.steps(), Crafting.Type.GATHER, "coal", 1)
            && r.steps().get(r.steps().size() - 1).equals(new Crafting.Step(Crafting.Type.SMELT, "cooked_beef", 3)));
        r = Crafting.plan("beef", 2, none);
        check("raw beef is just hunted", r.ok() && r.steps().equals(List.of(new Crafting.Step(Crafting.Type.GATHER, "beef", 2))));
        check("hunted items are known as hunted", Crafting.isHunted("beef") && !Crafting.isHunted("coal"));

        r = Crafting.planMany(List.of(new Crafting.Want("torch", 8), new Crafting.Want("raw_iron", 3)), none);
        check("planMany: torches then iron, shared inventory", r.ok() && has(r.steps(), Crafting.Type.CRAFT, "torch", 2)
            && has(r.steps(), Crafting.Type.GATHER, "raw_iron", 3)
            && r.steps().stream().filter(st -> st.type() == Crafting.Type.GATHER && st.item().equals("coal")).count() == 1
            && has(r.steps(), Crafting.Type.GATHER, "coal", 2));
        check("planMany: unknown item gives an error", !Crafting.planMany(List.of(new Crafting.Want("torch", 4), new Crafting.Want("elytra", 1)), none).ok());

        r = Crafting.plan("elytra", 1, none);
        check("unknown item: clear error", !r.ok() && r.error().contains("elytra"));

        r = Crafting.plan("oak_log", 4, new HashMap<>(Map.of("oak_log", 4)));
        check("already have it: no steps", r.ok() && r.steps().isEmpty());

        r = Crafting.plan("diamond", 2, none);
        check("diamond: needs an iron pickaxe first", r.ok() && index(r.steps(), Crafting.Type.CRAFT, "iron_pickaxe") < index(r.steps(), Crafting.Type.GATHER, "diamond"));

        check("describe reads naturally", Crafting.describe(Crafting.plan("stick", 1, none).steps()).equals("get 1 oak log, craft oak planks, craft stick"));

        // ---- request parser ----
        check("parse: mine 10 iron", Requests.parse("mine 10 iron").equals(new Requests.Request("raw_iron", 10)));
        check("parse: get 3 torches", Requests.parse("could you get 3 torches").equals(new Requests.Request("torch", 3)));
        check("parse: craft a stone pickaxe", Requests.parse("craft a stone pickaxe").equals(new Requests.Request("stone_pickaxe", 1)));
        check("parse: smelt 5 iron means ingots", Requests.parse("smelt 5 iron").equals(new Requests.Request("iron_ingot", 5)));
        check("parse: chop some wood defaults to 5", Requests.parse("chop some wood").equals(new Requests.Request("oak_log", 5)));
        check("parse: make a wooden sword", Requests.parse("make a wooden sword").equals(new Requests.Request("wooden_sword", 1)));
        check("parse: get me 12 cobblestone", Requests.parse("get me 12 cobblestone").equals(new Requests.Request("cobblestone", 12)));
        check("parse: counts are capped at 64", Requests.parse("mine 500 coal").equals(new Requests.Request("coal", 64)));
        check("parse: two-word names", Requests.parse("get a crafting table").equals(new Requests.Request("crafting_table", 1)));
        check("parse: give me 10 cobblestone", Requests.parse("give me 10 cobblestone").equals(new Requests.Request("cobblestone", 10, true)));
        check("parse: bring me some wood", Requests.parse("bring me some wood").equals(new Requests.Request("oak_log", 5, true)));
        check("parse: get is not a delivery", !Requests.parse("get 3 coal").give());
        check("parse: swords", Requests.parse("make an iron sword").equals(new Requests.Request("iron_sword", 1))
            && Requests.parse("craft a stone sword").equals(new Requests.Request("stone_sword", 1)));
        check("parse: get some food means 4 steaks", Requests.parse("get some food").equals(new Requests.Request("cooked_beef", 4)));
        check("parse: hunt 3 cows", Requests.parse("hunt 3 cows").equals(new Requests.Request("beef", 3)));
        check("parse: cooked porkchop", Requests.parse("make 2 cooked porkchops").equals(new Requests.Request("cooked_porkchop", 2)));
        check("parse: kill pigs defaults to 5", Requests.parse("kill some pigs").equals(new Requests.Request("porkchop", 5)));
        check("parse: bring me steak is a delivery", Requests.parse("bring me 2 steak").equals(new Requests.Request("cooked_beef", 2, true)));
        check("parse: plain 'mine' is not a request", Requests.parse("mine") == null);
        check("parse: chatter is not a request", Requests.parse("what a nice day") == null);
        check("parse: unknown thing is not a request", Requests.parse("get a unicorn") == null);
        check("parse: every parsed item is plannable", List.of("mine 5 diamonds", "get torches", "craft furnace", "make planks", "get sticks", "get a crafting table")
            .stream().allMatch(t -> { Requests.Request q = Requests.parse(t); return q != null && Crafting.knows(q.item()); }));

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
