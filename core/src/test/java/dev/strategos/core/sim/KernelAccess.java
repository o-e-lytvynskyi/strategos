package dev.strategos.core.sim;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import java.util.List;

/** Test-only access to a core's state, for tests in the kernel's subpackages. */
public final class KernelAccess {
    private KernelAccess() {}

    public static MatchState state(MatchCore core) {
        return ((MatchCoreImpl) core).state();
    }

    /** Exercises summary restoration even for pages the current victim selector pins. */
    public static void evict(MatchCore core, int... pages) {
        state(core).terrain().evict(pages);
    }

    /** Injects retained floors independently of the snapshot reader's legacy filtering. */
    public static void restoreEvictedFloors(MatchCore core, List<MatchSnapshot.BaselinePage> pages) {
        state(core).terrain().restoreEvictedFloors(pages);
    }

    /** A core whose journal checkpoints and re-bases at the given limits. */
    public static MatchCore create(
            MatchConfig config, TemplateSet templates, CorePorts ports, int checkpointEvery, int maxJournalTicks) {
        return MatchCoreImpl.create(config, templates, ports, checkpointEvery, maxJournalTicks);
    }

    /** The computer players' part of the state hash, for a test that hunts a divergence. */
    public static long aiHash(MatchState s) {
        return s.aiSlots().mix(0);
    }

    /** The pending commands' count, for the same. */
    public static int pending(MatchState s) {
        return s.pendingCommands().size();
    }

    /** Locked teams, one per faction ({@code teams[f]}), set as a restore sets them: MATCH-06's alliances for a test. */
    public static void teams(MatchState s, int... teams) {
        DiplomacyState d = DiplomacyState.identity(teams.length);
        for (int f = 0; f < teams.length; f++) {
            d = d.withTeam(new FactionSlot(f), teams[f]);
        }
        MatchStateIo.restoreDiplomacy(s, d.lockTeams());
    }

    /**
     * Tells {@code watcher} every placement probe the computer players make, as {@code template << 8 | faction << 4 |
     * rule rank} (15 when the ground takes the site): the measurement of AI-16 (M13 T14).
     */
    public static void watchPlacementProbes(MatchCore core, java.util.function.IntConsumer watcher) {
        ((QueriesImpl) core.queries()).watchPlacementProbes(watcher);
    }
}
