package dev.mcbot;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** The three kinds of work a plan is made of: mining blocks, crafting, and smelting. Each is ticked once per server tick. */
final class Jobs {
    enum Status { RUNNING, DONE, FAILED }

    interface Job {
        Status tick(MinecraftServer server, ServerPlayer p);

        String describe();

        String failure();
    }

    private Jobs() {}

    static Job create(String bot, Crafting.Step step) {
        return switch (step.type()) {
            case GATHER -> Crafting.isHunted(step.item()) ? new Hunt(bot, step.item(), step.count()) : new Mine(bot, step.item(), step.count());
            case CRAFT -> new Craft(bot, step.item(), step.count());
            case SMELT -> new Smelt(step.item(), step.count());
        };
    }

    private static String lookAt(BlockPos b) {
        return String.format(Locale.ROOT, "look at %.2f %.2f %.2f", b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5);
    }

    // ------------------------------------------------------------------ mining

    /**
     * Mines blocks until the bot carries `count` more of the item. Finds the nearest matching block that has open
     * air beside it (so it can be reached without digging), walks next to it, equips the best tool and digs.
     */
    static final class Mine implements Job {
        private enum Phase { SEARCH, WALK, DIG, COLLECT }

        private record Found(BlockPos block, BlockPos stand, boolean dig) {}

        private final String bot;
        private final String target;
        private final int count;
        private final Map<Long, Integer> bad = new HashMap<>(); // block -> tick until which we ignore it
        private Phase phase = Phase.SEARCH;
        private int age;
        private int start = -1;
        private int phaseStart;
        private int misses;
        private int seenAte = -1;
        private BlockPos block;
        private BlockPos stand;
        private boolean tunnelling;
        private String failure = "";

        Mine(String bot, String target, int count) {
            this.bot = bot;
            this.target = target;
            this.count = count;
        }

        @Override
        public String describe() {
            return "mining " + target.replace('_', ' ');
        }

        @Override
        public String failure() {
            return failure;
        }

        private void markBad() {
            if (block != null) bad.put(block.asLong(), age + 1200);
        }

        private void stopDigging(MinecraftServer server) {
            BotChat.act(server, bot, "stop");
        }

        @Override
        public Status tick(MinecraftServer server, ServerPlayer p) {
            age++;
            int ate = Survival.ateCount(bot);
            if (seenAte < 0) seenAte = ate;
            else if (ate != seenAte) { // a meal stopped our actions: start the dig again
                seenAte = ate;
                if (phase == Phase.DIG) phase = Phase.WALK;
            }
            int have = Gear.count(p, target);
            if (start < 0) start = have;
            if (have - start >= count) {
                stopDigging(server);
                return Status.DONE;
            }
            Level level = p.level();

            switch (phase) {
                case SEARCH -> {
                    if (age % 10 != 0) return Status.RUNNING;
                    Found f = find(level, p, false);
                    if (f == null) f = find(level, p, true); // nothing exposed: tunnel to buried ore
                    if (f == null) {
                        if (++misses >= 3) {
                            failure = "I can't find any " + target.replace('_', ' ') + " I can reach near here, even by digging";
                            return Status.FAILED;
                        }
                        return Status.RUNNING;
                    }
                    misses = 0;
                    block = f.block();
                    stand = f.stand();
                    tunnelling = f.dig();
                    phase = Phase.WALK;
                    phaseStart = age;
                    if (!p.blockPosition().equals(stand)) Walker.walkTo(bot, stand, false, true, tunnelling);
                }
                case WALK -> {
                    if (Walker.isActive(bot)) {
                        if (age - phaseStart > (tunnelling ? 2400 : 600)) { // taking too long
                            Walker.abort(server, bot);
                            markBad();
                            phase = Phase.SEARCH;
                        }
                        return Status.RUNNING;
                    }
                    double off = Math.hypot(p.getX() - (stand.getX() + 0.5), p.getZ() - (stand.getZ() + 0.5));
                    if (off > 1.6 || Math.abs(p.getY() - stand.getY()) > 1.6) { // the walk failed
                        markBad();
                        phase = Phase.SEARCH;
                        return Status.RUNNING;
                    }
                    BlockState state = level.getBlockState(block);
                    if (!Gear.matchesBlock(target, state)) { // already gone
                        phase = Phase.SEARCH;
                        return Status.RUNNING;
                    }
                    if (!Gear.equipBestTool(server, p, bot, state)) {
                        failure = "I need a better tool to mine " + target.replace('_', ' ');
                        return Status.FAILED;
                    }
                    BotChat.act(server, bot, lookAt(block));
                    BotChat.act(server, bot, "attack continuous");
                    phase = Phase.DIG;
                    phaseStart = age;
                }
                case DIG -> {
                    if (!Gear.matchesBlock(target, level.getBlockState(block))) { // broken
                        stopDigging(server);
                        phase = Phase.COLLECT;
                        phaseStart = age;
                        return Status.RUNNING;
                    }
                    if (age - phaseStart > 400) { // not breaking: give up on this block
                        stopDigging(server);
                        markBad();
                        phase = Phase.SEARCH;
                        return Status.RUNNING;
                    }
                    if ((age - phaseStart) % 40 == 0) BotChat.act(server, bot, lookAt(block));
                }
                case COLLECT -> {
                    if (age - phaseStart >= 15) phase = Phase.SEARCH; // let the drops be picked up
                }
            }
            return Status.RUNNING;
        }

        /**
         * The nearest target block. Normally one with open air beside it; with tunnel = true, any target at all,
         * reached by digging to a cell beside it. Blocks touching lava are never chosen.
         */
        private Found find(Level level, ServerPlayer p, boolean tunnel) {
            BlockPos c = p.blockPosition();
            PathGrid grid = new LevelGrid(level);
            PathGrid digGrid = new LevelGrid(level, p);
            int r = tunnel ? 14 : 20;
            Found best = null;
            double bestD = Double.MAX_VALUE;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!level.hasChunkAt(new BlockPos(c.getX() + dx, c.getY(), c.getZ() + dz))) continue;
                    for (int dy = -8; dy <= 12; dy++) {
                        BlockPos b = new BlockPos(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                        Integer until = bad.get(b.asLong());
                        if (until != null && until > age) continue;
                        double d = dx * dx + dy * dy * 2.0 + dz * dz;
                        if (d >= bestD) continue;
                        if (!Gear.matchesBlock(target, level.getBlockState(b))) continue;
                        if (LevelGrid.nextToLava(level, b)) continue;
                        BlockPos s = tunnel ? tunnelStand(digGrid, b, c) : standFor(grid, b);
                        if (s == null) continue;
                        bestD = d;
                        best = new Found(b, s, tunnel);
                    }
                }
            }
            return best;
        }

        /** For buried ore: the neighbouring cell (at the ore's level) nearest the bot that it could stand in once dug out. */
        private static BlockPos tunnelStand(PathGrid g, BlockPos b, BlockPos from) {
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            BlockPos best = null;
            double bestD = Double.MAX_VALUE;
            for (int[] d : dirs) {
                int nx = b.getX() + d[0], nz = b.getZ() + d[1];
                if (!Pathfinder.standable(g, nx, b.getY(), nz)) continue;
                double dist = Math.pow(nx - from.getX(), 2) + Math.pow(nz - from.getZ(), 2);
                if (dist < bestD) {
                    bestD = dist;
                    best = new BlockPos(nx, b.getY(), nz);
                }
            }
            return best;
        }

        /**
         * A cell to stand in beside the block: open air next to it, at most 3 below it (so it is within reach),
         * with clear space up the side. Null means the block is buried or out of reach without digging.
         */
        private static BlockPos standFor(PathGrid g, BlockPos b) {
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int nx = b.getX() + d[0], nz = b.getZ() + d[1];
                if (!g.passable(nx, b.getY(), nz)) continue; // the face must be exposed
                for (int s = b.getY(); s >= b.getY() - 3; s--) {
                    if (!Pathfinder.standable(g, nx, s, nz)) continue;
                    boolean clear = true;
                    for (int y = s + 2; y <= b.getY(); y++) {
                        if (!g.passable(nx, y, nz)) {
                            clear = false;
                            break;
                        }
                    }
                    if (clear) return new BlockPos(nx, s, nz);
                }
            }
            return null;
        }
    }

    // ------------------------------------------------------------- hunting

    private static EntityType<?> preyFor(String item) {
        return switch (item) {
            case "beef" -> EntityType.COW;
            case "porkchop" -> EntityType.PIG;
            case "mutton" -> EntityType.SHEEP;
            case "chicken" -> EntityType.CHICKEN;
            default -> null;
        };
    }

    /** Hunts the matching animal (cow, pig, sheep or chicken) until the bot carries `count` more of its meat. */
    static final class Hunt implements Job {
        private enum Phase { SEARCH, CHASE, COLLECT }

        private final String bot;
        private final String target;
        private final int count;
        private Phase phase = Phase.SEARCH;
        private int age;
        private int start = -1;
        private int phaseStart;
        private int misses;
        private int walkStarts;
        private int cooldown;
        private Entity prey;
        private BlockPos lastPos;
        private String failure = "";

        Hunt(String bot, String target, int count) {
            this.bot = bot;
            this.target = target;
            this.count = count;
        }

        @Override
        public String describe() {
            return "hunting for " + target.replace('_', ' ');
        }

        @Override
        public String failure() {
            return failure;
        }

        @Override
        public Status tick(MinecraftServer server, ServerPlayer p) {
            age++;
            if (cooldown > 0) cooldown--;
            int have = Gear.count(p, target);
            if (start < 0) start = have;
            if (have - start >= count) {
                Walker.abort(server, bot);
                return Status.DONE;
            }

            switch (phase) {
                case SEARCH -> {
                    if (age % 10 != 0) return Status.RUNNING;
                    prey = findPrey(p);
                    if (prey == null) {
                        if (++misses >= 6) {
                            failure = "I can't find any animals nearby for " + target.replace('_', ' ');
                            return Status.FAILED;
                        }
                        return Status.RUNNING;
                    }
                    misses = 0;
                    walkStarts = 0;
                    phase = Phase.CHASE;
                    phaseStart = age;
                    Gear.equipWeapon(server, p, bot); // a sword if it has one
                }
                case CHASE -> {
                    if (prey == null || !prey.isAlive()) { // got it: go to where it fell and pick up the drops
                        phase = Phase.COLLECT;
                        phaseStart = age;
                        if (lastPos != null) Walker.walkTo(bot, lastPos, false, true);
                        return Status.RUNNING;
                    }
                    lastPos = prey.blockPosition();
                    if (age - phaseStart > 1200) { // too slow, pick another animal
                        Walker.abort(server, bot);
                        prey = null;
                        phase = Phase.SEARCH;
                        return Status.RUNNING;
                    }
                    if (p.distanceToSqr(prey) <= 9.0) {
                        Walker.abort(server, bot);
                        walkStarts = 0;
                        if (cooldown == 0) {
                            BotChat.act(server, bot, String.format(Locale.ROOT, "look at %.2f %.2f %.2f", prey.getX(), prey.getEyeY(), prey.getZ()));
                            BotChat.act(server, bot, "attack once");
                            cooldown = 14;
                        }
                    } else if (!Walker.isActive(bot) || age % 20 == 0) {
                        if (++walkStarts > 12) { // can't get to it
                            Walker.abort(server, bot);
                            prey = null;
                            phase = Phase.SEARCH;
                            return Status.RUNNING;
                        }
                        Walker.walkTo(bot, prey.blockPosition(), true, true);
                    }
                }
                case COLLECT -> {
                    if (age - phaseStart >= 40) phase = Phase.SEARCH;
                }
            }
            return Status.RUNNING;
        }

        private Entity findPrey(ServerPlayer p) {
            EntityType<?> type = preyFor(target);
            if (type == null) return null;
            BlockPos c = p.blockPosition();
            AABB box = new AABB(c.getX() - 24, c.getY() - 8, c.getZ() - 24, c.getX() + 25, c.getY() + 9, c.getZ() + 25);
            Entity best = null;
            double bestD = Double.MAX_VALUE;
            for (Entity e : p.level().getEntitiesOfClass(Entity.class, box, e -> e.isAlive() && e.getType() == type)) {
                double d = p.distanceToSqr(e);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
            return best;
        }
    }

    // ------------------------------------------------------------- stations

    /** A crafting table or furnace within reach, placing one from the inventory if needed. Null if neither. */
    static BlockPos station(ServerPlayer p, Block block, String itemName) {
        Level level = p.level();
        BlockPos c = p.blockPosition();
        BlockPos found = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    BlockPos q = new BlockPos(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    if (!level.hasChunkAt(q) || !level.getBlockState(q).is(block)) continue;
                    double d = dx * dx + dy * dy + dz * dz;
                    if (d < bestD) {
                        bestD = d;
                        found = q;
                    }
                }
            }
        }
        if (found != null) return found;
        if (Gear.count(p, itemName) <= 0) return null;
        return place(p, block, itemName);
    }

    /** Puts a block down on a free spot next to the bot (instantly) and uses up one of the item. */
    private static BlockPos place(ServerPlayer p, Block block, String itemName) {
        Level level = p.level();
        PathGrid g = new LevelGrid(level);
        BlockPos me = p.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                int x = me.getX() + dx, y = me.getY(), z = me.getZ() + dz;
                if (!g.passable(x, y, z) || !g.passable(x, y + 1, z) || !g.solid(x, y - 1, z)) continue;
                double d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    best = new BlockPos(x, y, z);
                }
            }
        }
        if (best == null || !Gear.remove(p, itemName, 1)) return null;
        level.setBlock(best, block.defaultBlockState(), 3);
        return best;
    }

    // ------------------------------------------------------------- crafting

    /** Crafts an item `times` times, one craft every few ticks. 3x3 recipes need a crafting table within reach. */
    static final class Craft implements Job {
        private final String item;
        private final int times;
        private int age;
        private int done;
        private String failure = "";

        Craft(String bot, String item, int times) {
            this.item = item;
            this.times = times;
        }

        @Override
        public String describe() {
            return "crafting " + item.replace('_', ' ');
        }

        @Override
        public String failure() {
            return failure;
        }

        @Override
        public Status tick(MinecraftServer server, ServerPlayer p) {
            if (++age % 8 != 0) return Status.RUNNING;
            Crafting.Recipe r = Crafting.recipe(item);
            if (r == null || r.kind() != Crafting.Kind.CRAFT) {
                failure = "I can't craft " + item.replace('_', ' ') + " yet";
                return Status.FAILED;
            }
            if (Crafting.needsTable(item) && station(p, Blocks.CRAFTING_TABLE, "crafting_table") == null) {
                failure = "I need a crafting table for that";
                return Status.FAILED;
            }
            for (Crafting.Input in : r.inputs()) {
                if (Gear.count(p, in.item()) < in.n()) {
                    failure = "I'm missing " + in.item().replace('_', ' ');
                    return Status.FAILED;
                }
            }
            for (Crafting.Input in : r.inputs()) Gear.remove(p, in.item(), in.n());
            if (!Gear.give(p, item, r.out())) {
                failure = "my inventory is full";
                return Status.FAILED;
            }
            return ++done >= times ? Status.DONE : Status.RUNNING;
        }
    }

    // ------------------------------------------------------------- smelting

    /**
     * Smelts in a real furnace: loads the ingredient and coal, waits (about 10 seconds per item, as in the game)
     * and takes the results. Places a furnace from the inventory if none is within reach.
     */
    static final class Smelt implements Job {
        private enum Phase { LOAD, WAIT }

        private final String output;
        private final int times;
        private Phase phase = Phase.LOAD;
        private BlockPos furnacePos;
        private int age;
        private int waitStart;
        private String failure = "";

        Smelt(String output, int times) {
            this.output = output;
            this.times = times;
        }

        @Override
        public String describe() {
            return "smelting " + output.replace('_', ' ');
        }

        @Override
        public String failure() {
            return failure;
        }

        private AbstractFurnaceBlockEntity furnace(Level level) {
            BlockEntity be = furnacePos == null ? null : level.getBlockEntity(furnacePos);
            return be instanceof AbstractFurnaceBlockEntity f ? f : null;
        }

        @Override
        public Status tick(MinecraftServer server, ServerPlayer p) {
            age++;
            Level level = p.level();
            if (phase == Phase.LOAD) {
                Crafting.Recipe recipe = Crafting.recipe(output);
                if (recipe == null || recipe.kind() != Crafting.Kind.SMELT) {
                    failure = "I can't smelt " + output.replace('_', ' ') + " yet";
                    return Status.FAILED;
                }
                String input = recipe.inputs().get(0).item();
                furnacePos = station(p, Blocks.FURNACE, "furnace");
                AbstractFurnaceBlockEntity f = furnace(level);
                if (f == null) {
                    failure = "I need a furnace for that";
                    return Status.FAILED;
                }
                int fuel = (times + 7) / 8;
                if (Gear.count(p, input) < times) {
                    failure = "I'm missing " + input.replace('_', ' ');
                    return Status.FAILED;
                }
                if (Gear.count(p, "coal") < fuel) {
                    failure = "I need coal for fuel";
                    return Status.FAILED;
                }
                if (!f.getItem(0).isEmpty() || !f.getItem(1).isEmpty()) {
                    failure = "that furnace is busy";
                    return Status.FAILED;
                }
                Gear.remove(p, input, times);
                Gear.remove(p, "coal", fuel);
                f.setItem(0, new ItemStack(Gear.item(input), times));
                f.setItem(1, new ItemStack(Gear.item("coal"), fuel));
                f.setChanged();
                phase = Phase.WAIT;
                waitStart = age;
                return Status.RUNNING;
            }

            if (age % 20 != 0) return Status.RUNNING;
            AbstractFurnaceBlockEntity f = furnace(level);
            if (f == null) {
                failure = "the furnace is gone";
                return Status.FAILED;
            }
            ItemStack out = f.getItem(2);
            boolean finished = !out.isEmpty() && out.getCount() >= times;
            boolean timedOut = age - waitStart > times * 220 + 600;
            if (!finished && !timedOut) return Status.RUNNING;

            if (!out.isEmpty()) {
                ItemStack taken = f.removeItem(2, out.getCount());
                Gear.give(p, output, taken.getCount());
            }
            if (timedOut && !finished) {
                failure = "the smelting didn't finish";
                return Status.FAILED;
            }
            return Status.DONE;
        }
    }

    // ------------------------------------------------------------- handing over

    /** Walks to a player and drops items at their feet, like tossing them over. */
    static final class Give implements Job {
        private enum Phase { WALK, DROP }

        private final String bot;
        private final String player;
        private final String item;
        private final int count;
        private Phase phase = Phase.WALK;
        private int tries;
        private String failure = "";

        Give(String bot, String player, String item, int count) {
            this.bot = bot;
            this.player = player;
            this.item = item;
            this.count = count;
        }

        @Override
        public String describe() {
            return "bringing " + count + " " + item.replace('_', ' ') + " to " + player;
        }

        @Override
        public String failure() {
            return failure;
        }

        @Override
        public Status tick(MinecraftServer server, ServerPlayer p) {
            ServerPlayer who = server.getPlayerList().getPlayerByName(player);
            if (who == null) {
                failure = "I lost " + player;
                return Status.FAILED;
            }
            double dx = who.getX() - p.getX();
            double dz = who.getZ() - p.getZ();
            double dist = Math.hypot(dx, dz);

            if (phase == Phase.WALK) {
                if (dist <= 3.5 && Math.abs(p.getY() - who.getY()) <= 3) {
                    Walker.abort(server, bot);
                    phase = Phase.DROP;
                    return Status.RUNNING;
                }
                if (!Walker.isActive(bot)) {
                    if (++tries > 4) {
                        failure = "I can't reach you";
                        return Status.FAILED;
                    }
                    Walker.walkTo(bot, who.blockPosition(), true, true);
                }
                return Status.RUNNING;
            }

            List<ItemStack> parts = Gear.take(p, item, count);
            if (parts.isEmpty()) {
                failure = "I don't have enough " + item.replace('_', ' ') + " to give";
                return Status.FAILED;
            }
            Level level = p.level();
            double len = Math.max(0.01, dist);
            for (ItemStack part : parts) {
                ItemEntity drop = new ItemEntity(level, p.getX(), p.getY() + 0.5, p.getZ(), part);
                drop.setDeltaMovement(dx / len * 0.25, 0.15, dz / len * 0.25);
                drop.setPickUpDelay(10);
                level.addFreshEntity(drop);
            }
            BotChat.speak(server, bot, "here you go");
            return Status.DONE;
        }
    }
}
