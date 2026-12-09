package dev.mcbot;

import dev.mcbot.DangerPolicy.Action;
import dev.mcbot.DangerPolicy.Decision;
import dev.mcbot.DangerPolicy.Facts;
import dev.mcbot.DangerPolicy.Memory;
import dev.mcbot.DangerPolicy.State;

/** Stand-alone checks for the danger policy (plain javac/java, no Minecraft). */
public final class DangerCheck {
    static int failures = 0;
    static final double FAR = 1000;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) failures++;
    }

    static Facts facts(float health, double hostile, double creeper, int near) {
        return new Facts(health, hostile, creeper, near);
    }

    static Decision decide(Memory m, Facts f) {
        return DangerPolicy.decide(m, f, 5);
    }

    /** Runs the policy for ticks with the same facts; returns the actions that were not NONE. */
    static java.util.List<Action> run(Memory start, Facts f, int ticks) {
        java.util.List<Action> actions = new java.util.ArrayList<>();
        Memory m = start;
        for (int t = 0; t < ticks; t += 5) {
            Decision d = decide(m, f);
            m = d.next();
            if (d.action() != Action.NONE) actions.add(d.action());
        }
        return actions;
    }

    public static void main(String[] args) {
        Memory normal = Memory.start();

        // ---- starting to run ----
        check("healthy and alone: nothing happens", decide(normal, facts(20, FAR, FAR, 0)).action() == Action.NONE);
        check("healthy with a zombie close: fights, doesn't flee", decide(normal, facts(20, 3, FAR, 1)).action() == Action.NONE);
        check("creeper at 5 blocks: back off even at full health", decide(normal, facts(20, 5, 5, 1)).action() == Action.START_FLEE);
        check("creeper at 8 blocks: not yet", decide(normal, facts(20, 8, 8, 1)).action() == Action.NONE);
        check("badly hurt with a monster near: flee", decide(normal, facts(6, 10, FAR, 1)).action() == Action.START_FLEE);
        check("half health with a monster near: carries on", decide(normal, facts(10, 10, FAR, 1)).action() == Action.NONE);
        check("badly hurt but nothing around: no need to flee", decide(normal, facts(6, 20, FAR, 0)).action() == Action.NONE);
        check("outnumbered while wounded: flee", decide(normal, facts(11, 6, FAR, 3)).action() == Action.START_FLEE);
        check("two monsters while wounded: carries on", decide(normal, facts(11, 6, FAR, 2)).action() == Action.NONE);
        check("starting to flee moves to the FLEEING state", decide(normal, facts(20, 5, 5, 1)).next().state() == State.FLEEING);

        // ---- running ----
        Memory fleeing = new Memory(State.FLEEING, 0, 0);
        java.util.List<Action> chased = run(fleeing, facts(6, 8, FAR, 1), 300);
        check("still chased: re-plans the escape route every 3 seconds", chased.size() == 5 && chased.stream().allMatch(a -> a == Action.KEEP_FLEEING));
        java.util.List<Action> escapedHurt = run(fleeing, facts(7, 30, FAR, 0), 100);
        check("escaped but hurt: stops and rests", escapedHurt.equals(java.util.List.of(Action.STOP_FLEE_REST)));
        java.util.List<Action> escapedFine = run(fleeing, facts(18, 30, FAR, 0), 100);
        check("escaped and fine: stops and goes straight back to work", escapedFine.equals(java.util.List.of(Action.STOP_FLEE_RESUME)));

        // a short breather does not end the run
        Memory m = fleeing;
        for (int i = 0; i < 4; i++) m = decide(m, facts(7, 30, FAR, 0)).next();   // 20 ticks of quiet
        Decision back = decide(m, facts(7, 9, FAR, 1));                           // monster is back
        check("a brief gap in the chase doesn't count as safe", back.action() != Action.STOP_FLEE_REST && back.next().safeTicks() == 0 && back.next().state() == State.FLEEING);

        java.util.List<Action> cornered = run(fleeing, facts(5, 6, FAR, 2), 700);
        check("cornered: gives up running after 30 seconds and re-assesses", cornered.contains(Action.STOP_FLEE_REST));

        // ---- resting ----
        Memory resting = new Memory(State.RESTING, 0, 0);
        check("resting at low health: stays put", run(resting, facts(8, FAR, FAR, 0), 600).isEmpty());
        check("resting until recovered, then back to work", run(resting, facts(14, FAR, FAR, 0), 20).equals(java.util.List.of(Action.END_REST)));
        check("resting gives up waiting after a minute", run(resting, facts(9, FAR, FAR, 0), 1300).equals(java.util.List.of(Action.END_REST)));
        check("resting: danger shows up again, runs", decide(resting, facts(6, 7, FAR, 1)).action() == Action.START_FLEE);
        check("resting: a creeper wanders close, backs off", decide(resting, facts(15, 5, 5, 1)).action() == Action.START_FLEE);
        check("end of rest returns to NORMAL", decide(new Memory(State.RESTING, 10, 0), facts(16, FAR, FAR, 0)).next().state() == State.NORMAL);

        // ---- no flapping ----
        java.util.List<Action> mixed = run(normal, facts(20, 10, FAR, 1), 1000);
        check("a healthy bot near a monster never flees or rests", mixed.isEmpty());

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
