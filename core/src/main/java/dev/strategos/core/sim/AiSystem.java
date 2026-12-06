package dev.strategos.core.sim;

import dev.strategos.core.diag.AiTimers;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.ai.AiBudget;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.ai.ComputerPlayer;
import dev.strategos.core.sim.ai.ModuleObserver;

/**
 * P3, AI: every computer player thinks every {@value #EVERY} ticks (a level's own period, AI-05), its turn offset by its faction and the seed, or in the tick
 * after it was attacked or lost a building (AI-01, 04 §14). A think is sliced over consecutive ticks (a level's {@code
 * slices}, AI-10, M11 §2.4): each tick of its turn runs one slice, a run of its modules, over a share of the work cap;
 * the player the blow woke runs its first slice, where the defence is, at once. It reads the match's queries through an {@link AiView}
 * and its commands join the pending commands under its bound primary player slot, so the next tick's COMMANDS phase applies them
 * with the same validators as a human's; they are not journaled, since a replay thinks them again. A defeated
 * faction, or an ended match, thinks no more.
 */
final class AiSystem implements MatchSystem {
    static final int EVERY = 20;

    private final MatchQueries queries;

    AiSystem(MatchQueries queries) {
        this.queries = queries;
    }

    /**
     * Faction {@code f}'s turn within its player's period: 7 apart, the order by the match's seed, so which computer
     * player thinks first is the seed's, not always the first slot's. A player that slices its think ({@code
     * slices} above 1) takes the period's even share instead, {@code period / factions} apart, so that its slices
     * (at most that many, {@link ComputerPlayer#slices}) of different players never share a tick.
     */
    static long offset(MatchState s, int f, int period, int slices) {
        int factions = s.config().factions();
        long k = Math.floorMod(f + s.config().seed(), factions);
        return (slices > 1 ? (long) (period / factions) : 7L) * k;
    }

    @Override
    public Phase phase() {
        return Phase.AI;
    }

    @Override
    public void run(MatchState s) {
        AiSlots slots = s.aiSlots();
        if (!slots.any() || s.outcome().ended()) {
            return;
        }
        long tick = s.tick();
        int factions = s.config().factions();
        for (int f = 0; f < factions; f++) {
            ComputerPlayer player = slots.get(f);
            if (player == null) {
                continue;
            }
            boolean woken = slots.takeWake(f);
            if (s.outcome().defeated(f)) {
                continue;
            }
            int slices = player.slices(factions);
            long turn = Math.floorMod(tick + offset(s, f, player.period(), slices), (long) player.period());
            int due = turn < slices ? (int) turn : -1; // the slice of its think this tick carries
            if (woken && due != 0) {
                think(s, slots, f, player, 0, slices); // the defence answers the tick after the blow (AI-04)
            }
            if (due >= 0) {
                think(s, slots, f, player, due, slices);
            }
        }
    }

    /** Slice {@code slice} of {@code slices} of faction {@code f}'s think, over its own share of the work cap. */
    private void think(MatchState s, AiSlots slots, int f, ComputerPlayer player, int slice, int slices) {
        int controller = s.diplomacy().firstPrimaryPlayer(f);
        if (controller < 0) return;
        long tick = s.tick();
        PlayerSlot issuer = new PlayerSlot(controller);
        int[] k = {0};
        AiBudget budget = new AiBudget(AiBudget.CAP / slices);
        AiTimers timers = s.scratch().aiTimers();
        timers.beginThink(tick, f);
        player.slice(
                new AiView(
                        queries,
                        f,
                        budget,
                        (ally, wave) -> {
                            ComputerPlayer peer = slots.get(ally);
                            return peer == null || s.outcome().defeated(ally) ? 0 : peer.projectedWaveLaunch(wave);
                        },
                        s.buildingMemories().get(new FactionSlot(f)),
                        player.topDifficulty(),
                        player.scoutedStartsMask()),
                budget,
                command -> s.pendingCommands()
                        .addLast(new CommandEnvelope(issuer, (int) ((tick << 7) | k[0]++), tick, command)),
                new ModuleObserver() {
                    @Override
                    public void begin(String module) {
                        timers.beginModule(module);
                    }

                    @Override
                    public void end(int units) {
                        timers.endModule(units);
                    }
                },
                slice,
                slices);
        timers.endThink(budget.spent());
    }
}
