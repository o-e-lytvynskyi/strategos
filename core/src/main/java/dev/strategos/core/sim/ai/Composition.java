package dev.strategos.core.sim.ai;

import dev.strategos.core.content.CivRoles;
import dev.strategos.core.shared.TemplateId;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * What a computer player trains against what the enemy fields (AI-03, M5 §2.11): the counters of the roster, spearmen
 * against horsemen, archers against spearmen, horsemen against archers. Each {@code replan} ticks it counts the
 * enemy's soldiers by role (all it may see: until fog, everything) and wants the counter of each in that share, a
 * share ({@code line}, a quarter by default) always spearmen, the line the archers stand behind. A building then trains, among the units it
 * can train and the stock pays for, the one furthest below its wanted share.
 */
public final class Composition {
    private static final int MASK = 0xFFFF;

    private Composition() {}

    /** The role whose soldiers counter {@code role}'s: archers shoot spearmen, horsemen run down archers, spearmen stop horsemen. */
    static int counterOf(int role) {
        return switch (role) {
            case AiView.ROLE_SPEAR -> AiView.ROLE_ARCHER;
            case AiView.ROLE_ARCHER -> AiView.ROLE_HORSE;
            default -> AiView.ROLE_SPEAR;
        };
    }

    /**
     * Remembers the enemy's soldiers by role while any is in sight (all a computer may know of them: fog-fair, the
     * scouted knowledge of this think): a re-plan with none in sight counters what was last seen.
     */
    public static void observe(AiView view, AiMemory memory) {
        long[] seen = new long[4];
        for (ScoutKnowledge.Target e : view.enemyUnits()) {
            seen[view.role(e)]++;
        }
        if (seen[AiView.ROLE_SPEAR] + seen[AiView.ROLE_ARCHER] + seen[AiView.ROLE_HORSE] > 0) {
            memory.set(
                    Slots.SEEN_MIX,
                    Math.min(seen[AiView.ROLE_SPEAR], MASK)
                            | Math.min(seen[AiView.ROLE_ARCHER], MASK) << 16
                            | Math.min(seen[AiView.ROLE_HORSE], MASK) << 32);
        }
    }

    /**
     * The soldiers' wanted shares, in permille (spearmen, archers, horsemen), against the enemy's mix {@code seen}:
     * the share outside the {@code line} of spearmen follows the mix (the counter of each class in its proportion, as
     * AI-03 played), and moves by {@code counter} (0 to 1) toward the counter of the majority class alone (a tie goes
     * to the lowest role). No soldier seen: spearmen alone.
     */
    static long[] shares(int[] seen, int line, double counter) {
        int total = seen[AiView.ROLE_SPEAR] + seen[AiView.ROLE_ARCHER] + seen[AiView.ROLE_HORSE];
        if (total == 0) {
            return new long[] {1000, 0, 0};
        }
        long share = 1000L - line;
        long[] mix = new long[3]; // by role - 1
        mix[AiView.ROLE_ARCHER - 1] = share * seen[AiView.ROLE_SPEAR] / total;
        mix[AiView.ROLE_HORSE - 1] = share * seen[AiView.ROLE_ARCHER] / total;
        mix[0] = 1000 - mix[1] - mix[2]; // the line and the counter to horsemen take the rest
        int majority = AiView.ROLE_SPEAR;
        for (int r = AiView.ROLE_ARCHER; r <= AiView.ROLE_HORSE; r++) {
            if (seen[r] > seen[majority]) {
                majority = r;
            }
        }
        long[] focus = new long[3];
        focus[counterOf(majority) - 1] = share;
        focus[0] += 1000 - share;
        long c = Math.round(counter * 1000);
        long[] out = new long[3];
        out[1] = (mix[1] * (1000 - c) + focus[1] * c) / 1000;
        out[2] = (mix[2] * (1000 - c) + focus[2] * c) / 1000;
        out[0] = 1000 - out[1] - out[2];
        return out;
    }

    /** Re-plans when {@code battle.replan()} ticks have passed since the last plan; {@code counter} as in {@link #shares}. */
    public static void replan(AiView view, StrategyScript.Battle battle, double counter, AiMemory memory) {
        long planned = memory.get(Slots.PLAN_AT);
        if (battle.replan() <= 0 || (planned != 0 && view.tick() - (planned - 1) < battle.replan())) {
            return;
        }
        int[] seen = new int[4];
        if (counter > 0) { // the weight remembers the last sighting; without it the mix is what is in sight, as AI-03
            // played
            long mix = memory.get(Slots.SEEN_MIX);
            seen = new int[] {0, (int) (mix & MASK), (int) (mix >> 16 & MASK), (int) (mix >> 32 & MASK)};
        } else {
            for (ScoutKnowledge.Target e : view.enemyUnits()) {
                seen[view.role(e)]++;
            }
        }
        long[] w = shares(seen, battle.line(), counter);
        memory.set(Slots.PLAN_AT, view.tick() + 1);
        memory.set(Slots.WANT, w[0] | w[1] << 16 | w[2] << 32);
    }

    /** The wanted share of {@code role} (a soldier's), in permille; spearmen alone before any plan. */
    static long want(AiMemory memory, int role) {
        long w = memory.get(Slots.WANT);
        if (w == 0) {
            return role == AiView.ROLE_SPEAR ? 1000 : 0;
        }
        return switch (role) {
            case AiView.ROLE_SPEAR -> w & MASK;
            case AiView.ROLE_ARCHER -> w >> 16 & MASK;
            default -> w >> 32 & MASK;
        };
    }

    /**
     * The soldier building {@code building} should train next, or null when it trains none the stock pays for. {@code
     * have} counts own soldiers by role, queued ones included; the caller adds the one picked. Under a reserve of spearmen
     * ({@code battle.spears()}) a spearman below the line's share is waited for when the stock cannot pay for him yet:
     * only spearmen burn buildings, and another kind bought meanwhile would keep the wood from him. {@code affordable}
     * says what the stock pays: the treasury's, with this think's grants already taken out.
     */
    public static @Nullable TemplateId pick(
            AiView view,
            StrategyScript script,
            AiMemory memory,
            TemplateId building,
            int[] have,
            Predicate<TemplateId> affordable) {
        // the foot soldier is the script's, else the civilisation's infantry; the others are its ranged and cavalry
        // roles
        TemplateId[] units = {
            script.soldier().isEmpty() ? view.civRole(CivRoles.INFANTRY) : new TemplateId(script.soldier()),
            view.civRole(CivRoles.RANGED),
            view.civRole(CivRoles.CAVALRY)
        };
        int total = have[AiView.ROLE_SPEAR] + have[AiView.ROLE_ARCHER] + have[AiView.ROLE_HORSE];
        if (script.battle().spears() > 0
                && units[0] != null
                && view.trains(building, units[0])
                && have[AiView.ROLE_SPEAR] < script.battle().line() / 1000.0 * (total + 1.0)) {
            return affordable.test(units[0]) ? units[0] : null;
        }
        TemplateId best = null;
        double deficit = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < units.length; k++) {
            TemplateId unit = units[k];
            if (unit == null || !view.trains(building, unit) || !affordable.test(unit)) {
                continue;
            }
            int role = AiView.ROLE_SPEAR + k;
            double d = want(memory, role) / 1000.0 - have[role] / (total + 1.0);
            if (d > deficit) {
                deficit = d;
                best = unit;
            }
        }
        return best;
    }
}
