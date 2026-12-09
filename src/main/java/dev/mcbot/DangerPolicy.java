package dev.mcbot;

/**
 * When should a bot run for it? Pure decision logic (no Minecraft classes) so it can be tested on its own.
 * Rules: a creeper close by means back off at once; being badly hurt with a monster near, or hurt and outnumbered,
 * means flee. After escaping the bot rests until it has recovered, then goes back to what it was doing.
 */
final class DangerPolicy {
    enum State { NORMAL, FLEEING, RESTING }

    enum Action { NONE, START_FLEE, KEEP_FLEEING, STOP_FLEE_REST, STOP_FLEE_RESUME, END_REST }

    /** What the bot can see right now. Distances are in blocks (use a huge number for "none"). */
    record Facts(float health, double nearestHostile, double nearestCreeper, int hostilesNear) {}

    /** What the policy remembers between decisions. */
    record Memory(State state, int ticksInState, int safeTicks) {
        static Memory start() {
            return new Memory(State.NORMAL, 0, 0);
        }
    }

    record Decision(Memory next, Action action) {}

    static final double CREEPER_PANIC = 6.0;
    static final float HURT = 8f;            // 4 hearts
    static final float WOUNDED = 12f;        // 6 hearts
    static final float RECOVERED = 14f;      // 7 hearts
    static final int MAX_FLEE_TICKS = 600;   // 30 s, then re-assess
    static final int SAFE_TICKS = 40;        // 2 s out of sight before it stops running
    static final int MAX_REST_TICKS = 1200;  // 60 s
    static final int REPLAN_TICKS = 60;      // pick a fresh escape spot every 3 s while still chased

    private DangerPolicy() {}

    static boolean inDanger(Facts f) {
        boolean creeper = f.nearestCreeper() <= CREEPER_PANIC;
        boolean hurtAndHunted = f.health() <= HURT && f.nearestHostile() <= 14.0;
        boolean outnumbered = f.health() <= WOUNDED && f.hostilesNear() >= 3 && f.nearestHostile() <= 10.0;
        return creeper || hurtAndHunted || outnumbered;
    }

    private static boolean clear(Facts f) {
        return f.nearestHostile() > 16.0 && f.nearestCreeper() > 12.0;
    }

    /** dt = ticks since the last decision. */
    static Decision decide(Memory m, Facts f, int dt) {
        switch (m.state()) {
            case NORMAL:
                if (inDanger(f)) return new Decision(new Memory(State.FLEEING, 0, 0), Action.START_FLEE);
                return new Decision(m, Action.NONE);

            case FLEEING: {
                int time = m.ticksInState() + dt;
                int safe = clear(f) ? m.safeTicks() + dt : 0;
                if (safe >= SAFE_TICKS || time >= MAX_FLEE_TICKS) {
                    if (f.health() < WOUNDED) return new Decision(new Memory(State.RESTING, 0, 0), Action.STOP_FLEE_REST);
                    return new Decision(Memory.start(), Action.STOP_FLEE_RESUME);
                }
                boolean replan = time / REPLAN_TICKS != m.ticksInState() / REPLAN_TICKS;
                return new Decision(new Memory(State.FLEEING, time, safe), replan ? Action.KEEP_FLEEING : Action.NONE);
            }

            default: { // RESTING
                int time = m.ticksInState() + dt;
                if (inDanger(f)) return new Decision(new Memory(State.FLEEING, 0, 0), Action.START_FLEE);
                if (f.health() >= RECOVERED || time >= MAX_REST_TICKS) return new Decision(Memory.start(), Action.END_REST);
                return new Decision(new Memory(State.RESTING, time, 0), Action.NONE);
            }
        }
    }
}
