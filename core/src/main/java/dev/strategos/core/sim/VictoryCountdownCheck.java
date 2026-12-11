package dev.strategos.core.sim;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.SiteStore;
import dev.strategos.core.sim.victory.VictoryState;
import java.util.List;

/**
 * Evaluates hold-to-win countdowns (MATCH-10, M14 §2.6) in FINAL: cancels broken conditions, ends the match at the
 * end tick (with simultaneous non-allied completions drawing), starts wonder countdowns on completion (one per holder,
 * tracking the first completed standing wonder), and resolves standing winners after resignation when no elimination
 * condition is active.
 */
final class VictoryCountdownCheck {
    private VictoryCountdownCheck() {}

    static void cancelAll(MatchState s) {
        VictoryState state = s.play().victory();
        if (state.empty()) {
            return;
        }
        while (!state.empty()) {
            VictoryState.Countdown c = state.at(0);
            state.cancelAt(0);
            s.outputs().add(new CountdownCancelled(c.condition(), new FactionSlot(c.holder())));
        }
    }

    static void cancelBroken(MatchState s) {
        VictoryState state = s.play().victory();
        if (state.empty()) {
            return;
        }
        Victory victory = s.config().rules().play().victory();
        Outcome o = s.outcome();
        BuildingStore buildings = s.buildings();
        TemplateSet templates = s.templates();
        RelicStore relics = s.play().relics();
        SiteStore sites = s.play().sites();
        int i = 0;
        while (i < state.count()) {
            VictoryState.Countdown c = state.at(i);
            if (!holdsCondition(victory, o, buildings, templates, relics, sites, c)) {
                state.cancelAt(i);
                s.outputs().add(new CountdownCancelled(c.condition(), new FactionSlot(c.holder())));
            } else {
                i++;
            }
        }
    }

    static void resolveResignations(MatchState s) {
        Outcome o = s.outcome();
        int factions = s.config().factions();
        boolean anyDefeated = false;
        for (int f = 0; f < factions; f++) {
            anyDefeated |= o.defeated(f);
        }
        if (!anyDefeated) {
            return;
        }
        markActiveFactionsHeld(s, o, factions);
        int standing = 0;
        for (int f = 0; f < factions; f++) {
            if (o.held(f) && !o.defeated(f)) {
                standing |= 1 << f;
            }
        }
        VictoryResolution.finish(s, true, standing);
    }

    static void resolveAndStart(MatchState s) {
        Outcome o = s.outcome();
        if (o.ended()) {
            return;
        }
        VictoryState state = s.play().victory();
        if (!state.empty()) {
            long minEnd = Long.MAX_VALUE;
            long tick = s.tick();
            for (int i = 0; i < state.count(); i++) {
                VictoryState.Countdown c = state.at(i);
                if (tick >= c.endTick() && c.endTick() < minEnd) {
                    minEnd = c.endTick();
                }
            }
            if (minEnd != Long.MAX_VALUE) {
                int holderMask = 0;
                for (int i = 0; i < state.count(); i++) {
                    VictoryState.Countdown c = state.at(i);
                    if (c.endTick() == minEnd) {
                        holderMask |= 1 << c.holder();
                    }
                }
                VictoryResolution.resolveHolders(s, holderMask);
                return;
            }
        }

        PlayRules play = s.config().rules().play();
        Victory victory = play.victory();
        startRelicCountdown(s, state, play);
        startSiteCountdown(s, state, play);
        TemplateSet templates = s.templates();
        if (!victory.hasWonder() || !templates.hasWonders()) {
            return;
        }
        BuildingStore buildings = s.buildings();
        if (!state.needsWonderScan(buildings.changes(), victory.mask(), templates)) {
            return;
        }
        int factions = s.config().factions();
        long endTick = s.tick() + play.victoryRules().wonderHoldTicks();
        int wonderCode = Victory.Flag.WONDER.code();
        for (int k = 0; k < buildings.capacity(); k++) {
            int handle = buildings.handleAt(k);
            if (handle == Handle.NONE || buildings.state(handle) != BuildingStore.COMPLETE) {
                continue;
            }
            int holder = buildings.faction(handle);
            if (holder < 0 || holder >= factions || o.defeated(holder)) {
                continue;
            }
            if (!templates.isWonder(buildings.template(handle))) {
                continue;
            }
            if (state.has(wonderCode, holder)) {
                continue;
            }
            state.start(wonderCode, holder, endTick, handle);
            s.outputs().add(new CountdownStarted(wonderCode, new FactionSlot(holder), endTick));
        }
        state.markWonderScanned(buildings.changes(), victory.mask(), templates);
    }

    /**
     * Starts the relics countdown for the faction whose finished buildings hold every relic, unless it already runs or
     * the faction is defeated (MATCH-10, T12). The relics are checked every tick (there are at most
     * {@value RelicStore#MAX}); nothing runs in a match without relics or with the rule off.
     */
    private static void startRelicCountdown(MatchState s, VictoryState state, PlayRules play) {
        if (!play.victory().hasRelics() || s.play().relics().empty()) {
            return;
        }
        int holder = s.play().relics().holder(s.buildings());
        int code = Victory.Flag.RELICS.code();
        if (holder < 0 || holder >= s.config().factions() || s.outcome().defeated(holder) || state.has(code, holder)) {
            return;
        }
        long endTick = s.tick() + play.victoryRules().relicHoldTicks();
        state.start(code, holder, endTick);
        s.outputs().add(new CountdownStarted(code, new FactionSlot(holder), endTick));
    }

    /**
     * Starts the sacred-sites countdown for the faction that owns every site, unless it already runs or the faction is
     * defeated (MATCH-15, T13). The sites are checked every tick (there are at most {@value SiteStore#MAX}); nothing runs
     * in a match without sites or with the rule off.
     */
    private static void startSiteCountdown(MatchState s, VictoryState state, PlayRules play) {
        if (!play.victory().hasSites() || s.play().sites().empty()) {
            return;
        }
        int holder = s.play().sites().holder();
        int code = Victory.Flag.SITES.code();
        if (holder < 0 || holder >= s.config().factions() || s.outcome().defeated(holder) || state.has(code, holder)) {
            return;
        }
        long endTick = s.tick() + play.victoryRules().siteHoldTicks();
        state.start(code, holder, endTick);
        s.outputs().add(new CountdownStarted(code, new FactionSlot(holder), endTick));
    }

    private static boolean holdsCondition(
            Victory victory,
            Outcome o,
            BuildingStore buildings,
            TemplateSet templates,
            RelicStore relics,
            SiteStore sites,
            VictoryState.Countdown c) {
        if (o.defeated(c.holder())) {
            return false;
        }
        if (c.condition() == Victory.Flag.SITES.code()) {
            return victory.hasSites() && sites.holder() == c.holder();
        }
        if (c.condition() == Victory.Flag.RELICS.code()) {
            return victory.hasRelics() && relics.holder(buildings) == c.holder();
        }
        if (c.condition() == Victory.Flag.WONDER.code()) {
            int target = c.target();
            return victory.hasWonder()
                    && target != Handle.NONE
                    && buildings.alive(target)
                    && buildings.state(target) == BuildingStore.COMPLETE
                    && buildings.faction(target) == c.holder()
                    && templates.isWonder(buildings.template(target));
        }
        return false;
    }

    private static void markActiveFactionsHeld(MatchState s, Outcome o, int factions) {
        if (allFactionsHeld(o, factions)) {
            return;
        }
        EntityStore entities = s.entities();
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            int f = s.identity().faction(i);
            if (f >= 0 && f < factions && !o.held(f)) {
                o.hold(f);
                if (allFactionsHeld(o, factions)) {
                    return;
                }
            }
        }
        BuildingStore b = s.buildings();
        for (int k = 0; k < b.capacity(); k++) {
            int handle = b.handleAt(k);
            if (handle == Handle.NONE) {
                continue;
            }
            int f = b.faction(handle);
            if (f < 0 || f >= factions || o.held(f)) {
                continue;
            }
            int state = b.state(handle);
            if (state != BuildingStore.CONSTRUCTING && state != BuildingStore.COMPLETE) {
                continue;
            }
            List<String> classes = s.templates().byIndex(b.template(handle)).classes();
            if (classes.contains("Field") || classes.contains("Decoration")) {
                continue;
            }
            o.hold(f);
            if (allFactionsHeld(o, factions)) {
                return;
            }
        }
    }

    private static boolean allFactionsHeld(Outcome o, int factions) {
        for (int f = 0; f < factions; f++) {
            if (!o.held(f) && !o.defeated(f)) {
                return false;
            }
        }
        return true;
    }
}
