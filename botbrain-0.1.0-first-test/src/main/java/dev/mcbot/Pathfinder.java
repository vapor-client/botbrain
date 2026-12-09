package dev.mcbot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A* over standable cells. Moves: one step in 4 directions, stepping up 1 block (needs head room),
 * or dropping up to 3 blocks. Wooden doors can be walked through and one-block-deep water can be waded.
 * Where the grid says a solid cell is diggable it can tunnel through it (at extra cost, so it prefers open routes);
 * tunnels are level or one-block stairs. No diagonals, ladders or deep swimming.
 * Pure Java on purpose: no Minecraft classes, so it can be tested on its own (see tools/PathfinderCheck.java).
 */
final class Pathfinder {
    record Pos(int x, int y, int z) {}

    private record Node(Pos pos, double g, double f, Node parent) {}

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[] DYS = {0, 1, -1, -2, -3};

    /** Extra cost per cell that has to be dug out; a detour of a few blocks is cheaper than tunnelling. */
    private static final double DIG_COST = 3.0;

    private Pathfinder() {}

    private static boolean openOrDiggable(PathGrid g, int x, int y, int z) {
        return g.passable(x, y, z) || g.diggable(x, y, z);
    }

    /** How many cells must be dug out to make this move. */
    private static int digs(PathGrid g, Pos from, Pos to, int dy) {
        int n = 0;
        if (g.diggable(to.x(), to.y(), to.z())) n++;
        if (g.diggable(to.x(), to.y() + 1, to.z())) n++;
        if (dy == 1 && g.diggable(from.x(), from.y() + 2, from.z())) n++;
        if (dy == -1 && g.diggable(to.x(), to.y() + 2, to.z())) n++;
        return n;
    }

    static boolean standable(PathGrid g, int x, int y, int z) {
        // feet may be in shallow water, but the head must be in open air (no drowning); diggable cells count as open
        return (g.passable(x, y, z) || g.water(x, y, z) || g.diggable(x, y, z))
            && (g.passable(x, y + 1, z) || g.diggable(x, y + 1, z))
            && g.solid(x, y - 1, z);
    }

    /** Closest standable cell within r blocks (horizontally) and 3 vertically, or null. */
    static Pos nearestStandable(PathGrid g, Pos p, int r) {
        Pos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    int x = p.x() + dx, y = p.y() + dy, z = p.z() + dz;
                    if (!standable(g, x, y, z)) continue;
                    double d = dx * dx + dz * dz + dy * dy * 1.5;
                    if (d < bestD) {
                        bestD = d;
                        best = new Pos(x, y, z);
                    }
                }
            }
        }
        return best;
    }

    /** Highest standable y at (x, z) between fromY+15 and fromY-25, or null (unloaded, water, or no ground). */
    static Integer groundY(PathGrid g, int x, int z, int fromY) {
        for (int y = fromY + 15; y >= fromY - 25; y--) {
            if (standable(g, x, y, z)) return y;
        }
        return null;
    }

    /** Cells from start to goal inclusive, or null if there is no route within maxNodes expansions. */
    static List<Pos> find(PathGrid g, Pos rawStart, Pos rawGoal, int maxNodes) {
        Pos start = standable(g, rawStart.x(), rawStart.y(), rawStart.z()) ? rawStart : nearestStandable(g, rawStart, 2);
        Pos goal = standable(g, rawGoal.x(), rawGoal.y(), rawGoal.z()) ? rawGoal : nearestStandable(g, rawGoal, 3);
        if (start == null || goal == null) return null;

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<Pos, Double> bestG = new HashMap<>();
        open.add(new Node(start, 0, heuristic(start, goal), null));
        bestG.put(start, 0.0);

        int expanded = 0;
        while (!open.isEmpty() && expanded < maxNodes) {
            Node cur = open.poll();
            if (cur.g() > bestG.getOrDefault(cur.pos(), Double.MAX_VALUE)) continue; // stale entry
            if (cur.pos().equals(goal)) return build(cur);
            expanded++;

            for (int[] d : DIRS) {
                for (int dy : DYS) {
                    Pos next = step(g, cur.pos(), d[0], d[1], dy);
                    if (next == null) continue;
                    double cost = cur.g() + 1 + (dy > 0 ? 1.0 : 0) + (dy < 0 ? 0.5 : 0) + DIG_COST * digs(g, cur.pos(), next, dy)
                        + (g.water(next.x(), next.y(), next.z()) ? 1.0 : 0)
                        + (g.door(next.x(), next.y(), next.z()) || g.door(next.x(), next.y() + 1, next.z()) ? 1.5 : 0);
                    if (cost >= bestG.getOrDefault(next, Double.MAX_VALUE)) continue;
                    bestG.put(next, cost);
                    open.add(new Node(next, cost, cost + heuristic(next, goal), cur));
                }
            }
        }
        return null;
    }

    private static Pos step(PathGrid g, Pos from, int dx, int dz, int dy) {
        int x = from.x() + dx, z = from.z() + dz, y = from.y() + dy;
        if (!standable(g, x, y, z)) return null;
        if (dy == 0) return new Pos(x, y, z);
        if (dy == 1) {
            // jumping up needs head room above where we start
            return openOrDiggable(g, from.x(), from.y() + 2, from.z()) ? new Pos(x, y, z) : null;
        }
        // dropping: walk off the ledge, then fall straight down; the whole column must be open
        // (a one-block stair down may dig its headroom, longer drops may not)
        for (int yy = from.y() + 1; yy > y + 1; yy--) {
            if (dy == -1 ? !openOrDiggable(g, x, yy, z) : !g.passable(x, yy, z)) return null;
        }
        return new Pos(x, y, z);
    }

    private static double heuristic(Pos a, Pos b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) + Math.abs(a.y() - b.y());
    }

    private static List<Pos> build(Node end) {
        List<Pos> path = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent()) path.add(n.pos());
        Collections.reverse(path);
        return path;
    }
}
