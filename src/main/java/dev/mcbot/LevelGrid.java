package dev.mcbot;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Lets the pathfinder look at a real Minecraft world. Unloaded chunks count as blocked (nothing gets force-loaded). */
final class LevelGrid implements PathGrid {
    private final Level level;
    private final ServerPlayer digger; // null = this grid never allows tunnelling
    private final Map<Block, Boolean> toolOk = new HashMap<>();

    LevelGrid(Level level) {
        this(level, null);
    }

    /** With a digger, natural stone, dirt and ore the digger has the right tool for count as diggable. */
    LevelGrid(Level level, ServerPlayer digger) {
        this.level = level;
        this.digger = digger;
    }

    private static boolean woodenDoor(BlockState state) {
        return state.is(BlockTags.WOODEN_DOORS);
    }

    @Override
    public boolean passable(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (woodenDoor(state)) return true; // the walker opens it on the way through
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty() && !harmful(state);
    }

    @Override
    public boolean solid(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return !woodenDoor(state) && !state.getCollisionShape(level, pos).isEmpty() && !harmful(state);
    }

    @Override
    public boolean water(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().is(FluidTags.WATER) && state.getCollisionShape(level, pos).isEmpty();
    }

    @Override
    public boolean door(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return level.hasChunkAt(pos) && woodenDoor(level.getBlockState(pos));
    }

    /** Only natural material is ever dug through, so the bot can't tunnel through someone's build. */
    private static boolean natural(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.DIRT)
            || state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)
            || state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)
            || state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE)
            || state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE)
            || state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)
            || state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE)
            || state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)
            || state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE);
    }

    private boolean hasToolFor(BlockState state) {
        if (!state.requiresCorrectToolForDrops()) return true;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = digger.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.isCorrectToolForDrops(state)) return true;
        }
        return false;
    }

    @Override
    public boolean diggable(int x, int y, int z) {
        if (digger == null) return false;
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!natural(state) || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0) return false;
        if (!toolOk.computeIfAbsent(state.getBlock(), b -> hasToolFor(state))) return false;
        // never open a tunnel into liquid, and never dig out from under a falling block
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (!level.hasChunkAt(n) || !level.getBlockState(n).getFluidState().isEmpty()) return false;
        }
        return !(level.getBlockState(pos.above()).getBlock() instanceof FallingBlock);
    }

    /** A solid block that is physically in the way (doors don't count: the walker opens them). */
    static boolean blocks(Level level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return !woodenDoor(state) && !state.getCollisionShape(level, pos).isEmpty();
    }

    /** Lava touching this block would flow into whatever we open up. */
    static boolean nextToLava(Level level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (level.hasChunkAt(n) && level.getFluidState(n).is(FluidTags.LAVA)) return true;
        }
        return false;
    }

    /** Opens a closed wooden door in the next waypoint's cell (or the one above) once the bot is close to it. */
    static void openDoors(ServerPlayer p, BlockPos waypoint) {
        Level level = p.level();
        double dx = waypoint.getX() + 0.5 - p.getX();
        double dz = waypoint.getZ() + 0.5 - p.getZ();
        if (dx * dx + dz * dz > 6.25) return; // only when about to walk through (within 2.5 blocks)
        for (BlockPos pos : new BlockPos[] {waypoint, waypoint.above()}) {
            BlockState state = level.getBlockState(pos);
            if (woodenDoor(state) && state.getBlock() instanceof DoorBlock door && !state.getValue(DoorBlock.OPEN)) {
                door.setOpen(p, level, state, pos, true);
            }
        }
    }

    private static boolean harmful(BlockState state) {
        return state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.COBWEB) || state.is(Blocks.POWDER_SNOW);
    }
}
