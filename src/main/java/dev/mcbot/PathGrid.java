package dev.mcbot;

/** What the pathfinder needs to know about the world. Unloaded space must answer false to everything. */
interface PathGrid {
    /** A body can occupy this cell (no solid block, no liquid, nothing harmful). Wooden doors count as passable. */
    boolean passable(int x, int y, int z);

    /** This cell is a solid block that can be stood on. */
    boolean solid(int x, int y, int z);

    /** This cell holds water with no solid block (the bot can wade through it if it is one block deep). */
    default boolean water(int x, int y, int z) {
        return false;
    }

    /** This cell holds a wooden door (open or closed). The walker opens it on the way through. */
    default boolean door(int x, int y, int z) {
        return false;
    }

    /**
     * Solid, natural and safe to dig out (no liquid next to it, nothing falling on top). Only grids made for a job
     * that may tunnel say yes. Standing cells and moves may pass through such cells at an extra cost.
     */
    default boolean diggable(int x, int y, int z) {
        return false;
    }
}
