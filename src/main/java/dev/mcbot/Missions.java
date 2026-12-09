package dev.mcbot;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** Long-running jobs a bot can be given: guarding an area, exploring, and looking for a village. */
final class Missions {
    private abstract static class Mission {
        final String bot;
        int age;

        Mission(String bot) {
            this.bot = bot;
        }

        abstract void tick(MinecraftServer server, ServerPlayer p);

        abstract String describe();
    }

    private static final Map<String, Mission> ACTIVE = new ConcurrentHashMap<>();

    private Missions() {}

    private static String key(String bot) {
        return bot.toLowerCase(Locale.ROOT);
    }

    static void cancel(String bot) {
        ACTIVE.remove(key(bot));
    }

    static void clear() {
        ACTIVE.clear();
    }

    static String describe(String bot) {
        Mission m = ACTIVE.get(key(bot));
        return m == null ? null : m.describe();
    }

    static void guard(String bot, BlockPos center, int radius) {
        ACTIVE.put(key(bot), new Guard(bot, center, radius));
    }

    static void explore(String bot, int radius, boolean untilVillage, String ownerKey) {
        ACTIVE.put(key(bot), new Explore(bot, radius, untilVillage, ownerKey));
    }

    /**
     * Works out how to get an item from what the bot carries (gathering, crafting, smelting) and starts doing it.
     * Returns the plan so the caller can report it; nothing starts if the plan has an error or no steps.
     */
    static Crafting.Result startPlan(MinecraftServer server, ServerPlayer p, String bot, String item, int count) {
        return startPlan(server, p, bot, item, count, null);
    }

    /** giveTo != null: after getting the items, bring them to that player (even if nothing needs fetching). */
    static Crafting.Result startPlan(MinecraftServer server, ServerPlayer p, String bot, String item, int count, String giveTo) {
        Map<String, Integer> inventory = Gear.counts(p);
        Crafting.Result result = Crafting.plan(item, count, inventory);
        // Work that goes underground (coal, iron, diamonds): bring torches along if it has fewer than 4.
        if (result.ok() && !item.equals("torch") && inventory.getOrDefault("torch", 0) < 4 && goesUnderground(result.steps())) {
            Crafting.Result lit = Crafting.planMany(List.of(new Crafting.Want("torch", 8), new Crafting.Want(item, count)), inventory);
            if (lit.ok()) result = lit;
        }
        if (result.ok() && (!result.steps().isEmpty() || giveTo != null)) {
            ACTIVE.put(key(bot), new Plan(bot, item, count, result.steps(), giveTo));
        }
        return result;
    }

    private static boolean goesUnderground(List<Crafting.Step> steps) {
        for (Crafting.Step st : steps) {
            if (st.type() == Crafting.Type.GATHER && (st.item().equals("coal") || st.item().equals("raw_iron") || st.item().equals("diamond"))) {
                return true;
            }
        }
        return false;
    }

    /** The item a bot is fetching for someone, if any: the bot must not eat it. */
    static String reservedItem(String bot) {
        Mission m = ACTIVE.get(key(bot));
        return m instanceof Plan plan && plan.giveTo != null ? plan.item : null;
    }

    static void tick(MinecraftServer server) {
        for (Mission m : ACTIVE.values()) {
            try {
                ServerPlayer p = server.getPlayerList().getPlayerByName(m.bot);
                if (p == null) {
                    ACTIVE.remove(key(m.bot), m);
                    continue;
                }
                if (Survival.isPaused(m.bot)) continue; // a meal or an escape comes first
                m.age++;
                m.tick(server, p);
            } catch (RuntimeException e) {
                BotBrain.LOG.warn("Mission failed for {}: {}", m.bot, e.toString());
                ACTIVE.remove(key(m.bot), m);
            }
        }
    }

    /** Stay near a spot and fight hostile mobs that come close. Creepers are left alone on purpose. */
    private static final class Guard extends Mission {
        final BlockPos center;
        final int radius;
        int attackCooldown;
        boolean armed;
        int seenAte = -1;

        Guard(String bot, BlockPos center, int radius) {
            super(bot);
            this.center = center;
            this.radius = radius;
        }

        @Override
        String describe() {
            return "guarding the area around " + center.getX() + " " + center.getY() + " " + center.getZ();
        }

        @Override
        void tick(MinecraftServer server, ServerPlayer p) {
            if (attackCooldown > 0) attackCooldown--;
            int ate = Survival.ateCount(bot);
            if (seenAte < 0) seenAte = ate;
            else if (ate != seenAte) { // eating changed what's in hand: re-equip at the next fight
                seenAte = ate;
                armed = false;
            }
            if (age % 5 != 0) return;

            Level level = p.level();
            AABB box = new AABB(
                center.getX() - radius, center.getY() - 6, center.getZ() - radius,
                center.getX() + radius + 1, center.getY() + 6, center.getZ() + radius + 1);
            List<Entity> mobs = level.getEntitiesOfClass(Entity.class, box,
                e -> e.isAlive() && e.getType().getCategory() == MobCategory.MONSTER && e.getType() != EntityType.CREEPER);

            Entity target = null;
            double best = Double.MAX_VALUE;
            for (Entity e : mobs) {
                double d = p.distanceToSqr(e);
                if (d < best) {
                    best = d;
                    target = e;
                }
            }

            if (target != null) {
                if (best <= 9.0) {
                    Walker.abort(server, bot);
                    if (!armed) {
                        armed = true;
                        Gear.equipWeapon(server, p, bot); // no sword: it just uses what it has
                    }
                    if (attackCooldown == 0) {
                        BotChat.act(server, bot, String.format(Locale.ROOT, "look at %.2f %.2f %.2f", target.getX(), target.getEyeY(), target.getZ()));
                        BotChat.act(server, bot, "attack once");
                        attackCooldown = 14;
                    }
                } else if (!Walker.isActive(bot) || age % 20 == 0) {
                    Walker.walkTo(bot, target.blockPosition(), true, true);
                }
                return;
            }

            armed = false;
            double dx = p.getX() - center.getX();
            double dz = p.getZ() - center.getZ();
            if (dx * dx + dz * dz > 25 && !Walker.isActive(bot)) {
                Walker.walkTo(bot, center, false, true); // drift back to the post
            }
        }
    }

    /** Wander in hops of 25-60 blocks. Reports a village when two or more villagers are close; optionally stops there. */
    private static final class Explore extends Mission {
        final int radius;
        final boolean untilVillage;
        final String ownerKey;
        final Random rng = new Random();
        final int maxHops;
        double heading = rng.nextDouble() * Math.PI * 2;
        int hops;
        int failures;
        boolean reported;

        Explore(String bot, int radius, boolean untilVillage, String ownerKey) {
            super(bot);
            this.radius = radius;
            this.untilVillage = untilVillage;
            this.ownerKey = ownerKey;
            this.maxHops = Math.max(6, radius / 8);
        }

        @Override
        String describe() {
            return untilVillage ? "looking for a village" : "exploring";
        }

        @Override
        void tick(MinecraftServer server, ServerPlayer p) {
            if (age % 10 != 0) return;

            BlockPos village = findVillage(p);
            if (village != null) {
                if (!reported) {
                    reported = true;
                    Places.set(ownerKey, "village", village);
                    BotChat.speak(server, bot, "found a village near " + village.getX() + " " + village.getY() + " " + village.getZ());
                }
                if (untilVillage) {
                    Walker.abort(server, bot);
                    cancel(bot);
                    return;
                }
            }
            if (Walker.isActive(bot)) return;
            if (hops >= maxHops) {
                BotChat.speak(server, bot, "I've looked around enough here");
                Walker.abort(server, bot);
                cancel(bot);
                return;
            }

            PathGrid grid = new LevelGrid(p.level());
            for (int attempt = 0; attempt < 6; attempt++) {
                double h = heading + (rng.nextDouble() - 0.5) * 1.4;
                int dist = 25 + rng.nextInt(Math.max(1, Math.min(radius, 60) - 20));
                int tx = (int) Math.floor(p.getX() + Math.cos(h) * dist);
                int tz = (int) Math.floor(p.getZ() + Math.sin(h) * dist);
                Integer y = Pathfinder.groundY(grid, tx, tz, p.blockPosition().getY());
                if (y != null) {
                    heading = h;
                    hops++;
                    failures = 0;
                    Walker.walkTo(bot, new BlockPos(tx, y, tz), false, true);
                    return;
                }
            }
            heading += Math.PI / 2; // nothing walkable that way, turn
            failures++;
            if (failures > 6) {
                BotChat.speak(server, bot, "I can't find a way forward from here");
                Walker.abort(server, bot);
                cancel(bot);
            }
        }

        private static BlockPos findVillage(ServerPlayer p) {
            BlockPos c = p.blockPosition();
            AABB box = new AABB(c.getX() - 64, c.getY() - 40, c.getZ() - 64, c.getX() + 64, c.getY() + 40, c.getZ() + 64);
            List<Entity> villagers = p.level().getEntitiesOfClass(Entity.class, box,
                e -> e.isAlive() && e.getType() == EntityType.VILLAGER);
            return villagers.size() < 2 ? null : villagers.get(0).blockPosition();
        }
    }

    /** Carries out a crafting plan step by step: mine, craft, smelt. Stops with an explanation if a step fails. */
    private static final class Plan extends Mission {
        final String item;
        final int count;
        final Deque<Crafting.Step> steps;
        final String giveTo;
        boolean delivered;
        Jobs.Job job;

        Plan(String bot, String item, int count, List<Crafting.Step> steps, String giveTo) {
            super(bot);
            this.item = item;
            this.count = count;
            this.steps = new ArrayDeque<>(steps);
            this.giveTo = giveTo;
        }

        @Override
        String describe() {
            String what = (giveTo != null ? "fetching " : "getting ") + count + " " + item.replace('_', ' ');
            return job == null ? what : what + " (" + job.describe() + ")";
        }

        @Override
        void tick(MinecraftServer server, ServerPlayer p) {
            if (job == null) {
                Crafting.Step next = steps.poll();
                if (next != null) {
                    job = Jobs.create(bot, next);
                } else if (giveTo != null && !delivered) {
                    delivered = true;
                    job = new Jobs.Give(bot, giveTo, item, count);
                } else {
                    if (giveTo == null) BotChat.speak(server, bot, "done, I've got " + count + " " + item.replace('_', ' '));
                    cancel(bot);
                    return;
                }
            }
            Jobs.Status status = job.tick(server, p);
            if (status == Jobs.Status.DONE) {
                job = null;
            } else if (status == Jobs.Status.FAILED) {
                BotChat.speak(server, bot, job.failure());
                Walker.abort(server, bot);
                BotChat.act(server, bot, "stop");
                cancel(bot);
            }
        }
    }
}
