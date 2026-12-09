package dev.mcbot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntBinaryOperator;

/** Stand-alone checks for the pathfinder: compile and run with plain javac/java (no Minecraft needed). */
public final class PathfinderCheck {
    /** Blocks at y <= floor(x,z) are solid; extra solid blocks can be added. World is 61x61 and y in -10..10. */
    static final class Grid implements PathGrid {
        final IntBinaryOperator floor;
        final Set<String> blocks = new HashSet<>();
        final Set<String> doors = new HashSet<>();
        final Set<String> waters = new HashSet<>();
        final Set<String> diggables = new HashSet<>();

        Grid(IntBinaryOperator floor) { this.floor = floor; }

        void add(int x, int y, int z) { blocks.add(x + "," + y + "," + z); }

        void addDoor(int x, int y, int z) { doors.add(x + "," + y + "," + z); }

        /** A solid block that may be tunnelled through. */
        void addDig(int x, int y, int z) { add(x, y, z); diggables.add(x + "," + y + "," + z); }

        void addWater(int x, int y, int z) { waters.add(x + "," + y + "," + z); }

        boolean inside(int x, int y, int z) { return Math.abs(x) <= 30 && Math.abs(z) <= 30 && y >= -10 && y <= 10; }

        @Override public boolean solid(int x, int y, int z) {
            return inside(x, y, z) && (y <= floor.applyAsInt(x, z) || blocks.contains(x + "," + y + "," + z));
        }

        @Override public boolean passable(int x, int y, int z) {
            return inside(x, y, z) && (doors.contains(x + "," + y + "," + z) || (!solid(x, y, z) && !waters.contains(x + "," + y + "," + z)));
        }

        @Override public boolean water(int x, int y, int z) {
            return inside(x, y, z) && waters.contains(x + "," + y + "," + z);
        }

        @Override public boolean diggable(int x, int y, int z) {
            return inside(x, y, z) && diggables.contains(x + "," + y + "," + z);
        }

        @Override public boolean door(int x, int y, int z) {
            return inside(x, y, z) && doors.contains(x + "," + y + "," + z);
        }
    }

    static int failures = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failures++;
    }

    static Pathfinder.Pos p(int x, int y, int z) { return new Pathfinder.Pos(x, y, z); }

    /** Every move is a legal single step: 1 block sideways, up at most 1, down at most 3. */
    static boolean validSteps(List<Pathfinder.Pos> path) {
        for (int i = 1; i < path.size(); i++) {
            Pathfinder.Pos a = path.get(i - 1), b = path.get(i);
            int h = Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
            int dy = b.y() - a.y();
            if (h != 1 || dy > 1 || dy < -3) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        // 1. open flat ground
        Grid flat = new Grid((x, z) -> -1);
        List<Pathfinder.Pos> path = Pathfinder.find(flat, p(0, 0, 0), p(10, 0, 0), 5000);
        check("flat: finds a path", path != null);
        check("flat: starts and ends right", path != null && path.get(0).equals(p(0, 0, 0)) && path.get(path.size() - 1).equals(p(10, 0, 0)));
        check("flat: shortest length (11 cells)", path != null && path.size() == 11);
        check("flat: legal steps only", path != null && validSteps(path));

        // 2. a wall with a gap far to one side forces a detour
        Grid wall = new Grid((x, z) -> -1);
        for (int z = -8; z <= 8; z++) for (int y = 0; y <= 2; y++) wall.add(5, y, z);
        path = Pathfinder.find(wall, p(0, 0, 0), p(10, 0, 0), 20000);
        check("wall: goes around", path != null && validSteps(path));
        check("wall: never walks through it", path != null && path.stream().noneMatch(c -> c.x() == 5 && Math.abs(c.z()) <= 8));
        check("wall: detour is longer than straight", path != null && path.size() > 11);

        // 3. a one-block step up
        Grid step = new Grid((x, z) -> x >= 5 ? 0 : -1);
        path = Pathfinder.find(step, p(0, 0, 0), p(8, 1, 0), 5000);
        check("step: climbs it", path != null && validSteps(path) && path.get(path.size() - 1).equals(p(8, 1, 0)));

        // 4. a two-block rise cannot be jumped
        Grid cliff = new Grid((x, z) -> x >= 5 ? 1 : -1);
        check("cliff: 2-block rise is unreachable", Pathfinder.find(cliff, p(0, 0, 0), p(8, 2, 0), 5000) == null);

        // 5. drops of up to 3 blocks are fine, 4 is not
        Grid drop3 = new Grid((x, z) -> x >= 5 ? -4 : -1);
        path = Pathfinder.find(drop3, p(0, 0, 0), p(8, -3, 0), 5000);
        check("drop: 3-block drop works", path != null && validSteps(path));
        Grid drop4 = new Grid((x, z) -> x >= 5 ? -5 : -1);
        check("drop: 4-block drop refused", Pathfinder.find(drop4, p(0, 0, 0), p(8, -4, 0), 5000) == null);

        // 6. no head room: a low ceiling over the whole step-up line blocks jumping
        Grid ceiling = new Grid((x, z) -> x >= 5 ? 0 : -1);
        for (int z = -30; z <= 30; z++) ceiling.add(4, 2, z);
        check("ceiling: no jump without head room", Pathfinder.find(ceiling, p(0, 0, 0), p(8, 1, 0), 20000) == null);

        // 7. a fully walled-in goal
        Grid box = new Grid((x, z) -> -1);
        for (int y = 0; y <= 2; y++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dz != 0) box.add(10 + dx, y, dz);
        check("box: goal sealed in is unreachable", Pathfinder.find(box, p(0, 0, 0), p(10, 0, 0), 20000) == null);

        // 8. search budget
        check("budget: tiny node budget gives up", Pathfinder.find(flat, p(0, 0, 0), p(25, 0, 0), 5) == null);

        // 9. a goal inside a block snaps to the nearest standable cell
        path = Pathfinder.find(flat, p(0, 0, 0), p(6, -1, 0), 5000);
        check("snap: goal inside the floor is adjusted", path != null && path.get(path.size() - 1).y() == 0);

        // 10. finding the ground height for exploring
        check("ground: flat ground is y=0", Integer.valueOf(0).equals(Pathfinder.groundY(flat, 7, 7, 0)));
        Grid hill = new Grid((x, z) -> x >= 5 ? 3 : -1);
        check("ground: hill top found from below", Integer.valueOf(4).equals(Pathfinder.groundY(hill, 8, 0, 0)));
        check("ground: outside the loaded world is null", Pathfinder.groundY(flat, 500, 0, 0) == null);
        Grid lake = new Grid((x, z) -> -1);
        check("ground: a solid column with no air above is null", Pathfinder.groundY(new Grid((x, z) -> 50), 0, 0, 0) == null);

        // 11. doors: a long wall with one wooden door is crossed through the door
        Grid house = new Grid((x, z) -> -1);
        for (int z = -8; z <= 8; z++) for (int y = 0; y <= 2; y++) {
            if (z == 0 && y <= 1) house.addDoor(5, y, z); else house.add(5, y, z);
        }
        path = Pathfinder.find(house, p(0, 0, 0), p(10, 0, 0), 20000);
        check("door: walks through the door", path != null && validSteps(path) && path.contains(p(5, 0, 0)));
        check("door: straight through, no detour", path != null && path.size() == 11 + 0);

        // 12. shallow water can be waded, deep water cannot
        Grid river = new Grid((x, z) -> -1);
        for (int x = 3; x <= 6; x++) for (int z = -30; z <= 30; z++) river.addWater(x, 0, z);
        path = Pathfinder.find(river, p(0, 0, 0), p(10, 0, 0), 20000);
        check("water: wades across a one-block-deep river", path != null && validSteps(path) && path.contains(p(4, 0, 0)));
        Grid deep = new Grid((x, z) -> -1);
        for (int x = 3; x <= 6; x++) for (int z = -30; z <= 30; z++) { deep.addWater(x, 0, z); deep.addWater(x, 1, z); }
        check("water: a two-block-deep river is not crossed", Pathfinder.find(deep, p(0, 0, 0), p(10, 0, 0), 20000) == null);

        // 13. tunnelling
        Grid thick = new Grid((x, z) -> -1);
        for (int x = 5; x <= 8; x++) for (int z = -30; z <= 30; z++) for (int y = 0; y <= 8; y++) thick.addDig(x, y, z);
        path = Pathfinder.find(thick, p(0, 0, 0), p(12, 0, 0), 20000);
        check("tunnel: digs straight through a tall thick wall", path != null && validSteps(path) && path.contains(p(6, 0, 0)));
        Grid low = new Grid((x, z) -> -1);
        for (int x = 5; x <= 8; x++) for (int z = -30; z <= 30; z++) for (int y = 0; y <= 2; y++) low.addDig(x, y, z);
        path = Pathfinder.find(low, p(0, 0, 0), p(12, 0, 0), 20000);
        check("tunnel: over a low wall it digs stairs and climbs, which is cheaper", path != null && validSteps(path)
            && path.stream().anyMatch(c -> low.diggable(c.x(), c.y(), c.z())) && path.stream().mapToInt(c -> c.y()).max().orElse(0) >= 3);
        Grid rock = new Grid((x, z) -> -1);
        for (int x = 5; x <= 8; x++) for (int z = -30; z <= 30; z++) for (int y = 0; y <= 2; y++) rock.add(x, y, z);
        check("tunnel: never digs undiggable rock", Pathfinder.find(rock, p(0, 0, 0), p(12, 0, 0), 20000) == null);
        Grid thin = new Grid((x, z) -> -1);
        for (int z = -1; z <= 1; z++) for (int y = 0; y <= 2; y++) thin.addDig(5, y, z);
        path = Pathfinder.find(thin, p(0, 0, 0), p(10, 0, 0), 20000);
        check("tunnel: walks around a small wall instead of digging", path != null && path.stream().noneMatch(c -> c.x() == 5 && Math.abs(c.z()) <= 1));
        Grid mass = new Grid((x, z) -> x >= 5 ? -7 : -1);
        for (int x = 5; x <= 12; x++) for (int z = -3; z <= 3; z++) for (int y = -6; y <= 2; y++) mass.addDig(x, y, z);
        path = Pathfinder.find(mass, p(0, 0, 0), p(9, -4, 0), 20000);
        check("tunnel: digs a staircase down to buried ore", path != null && validSteps(path) && path.get(path.size() - 1).equals(p(9, -4, 0)));
        check("tunnel: the stairs go down gradually", path != null && path.stream().mapToInt(c -> c.y()).min().orElse(0) == -4);

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
