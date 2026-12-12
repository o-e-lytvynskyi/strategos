package dev.strategos.core.sim;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.diplomacy.DiplomacyState;

/**
 * Play progress, diplomacy authority, presentation and alert state owned by a {@link MatchState}.
 */
final class MatchPlay {
    private DiplomacyState diplomacy;
    private FactionPresentation presentation;
    private boolean presentationConfigured;
    private final Allies allies = new Allies() {
        @Override
        public boolean allied(int a, int b) {
            return diplomacy.alliedFactions(a, b);
        }

        @Override
        public boolean hostile(int a, int b) {
            return diplomacy.hostile(a, b);
        }
    };
    private final Outcome outcome = new Outcome();
    private final AiSlots aiSlots = new AiSlots();
    private final MatchStats matchStats;
    private final Progress progress; // the techs each faction has researched (TECH-01)
    private final Alerts alerts = new Alerts(); // UI-12's live alerts, saved (MATCH-04)

    MatchPlay(MatchConfig config, TemplateSet templates) {
        this.diplomacy = DiplomacyState.identity(config.factions());
        this.presentation = FactionPresentation.legacy(config.factions());
        this.matchStats = new MatchStats(config.factions());
        this.progress = new Progress(templates, config.factions());
    }

    DiplomacyState diplomacy() {
        return diplomacy;
    }

    FactionPresentation presentation() {
        return presentation;
    }

    Allies allies() {
        return allies;
    }

    Outcome outcome() {
        return outcome;
    }

    AiSlots aiSlots() {
        return aiSlots;
    }

    MatchStats matchStats() {
        return matchStats;
    }

    Progress progress() {
        return progress;
    }

    Alerts alerts() {
        return alerts;
    }

    void setControl(PlayerSlot grantor, PlayerSlot recipient, boolean granted) {
        diplomacy = granted ? diplomacy.grant(grantor, recipient) : diplomacy.revoke(grantor, recipient);
    }

    void setStance(PlayState play, int from, int to, int stance) {
        diplomacy = diplomacy.withStance(from, to, stance);
        play.gates().touch(); // GateLinks.Pass caches per faction with the alliances baked in
    }

    void configurePresentation(long tick, MatchConfig config, MatchLog log, PresentationSetup setup) {
        if (tick != 1 || presentationConfigured || setup.presentation().styles().size() != config.factions()) {
            log.warn(tick, "ignored presentation setup: late, duplicate or wrong faction count");
            return;
        }
        presentation = setup.presentation();
        presentationConfigured = true;
    }

    void restorePresentation(long tick, MatchConfig config, FactionPresentation saved) {
        if (saved.styles().size() != config.factions()) {
            throw new IllegalArgumentException("saved presentation faction count differs from match config");
        }
        presentation = saved;
        presentationConfigured = tick > 0 || !saved.isLegacy();
    }

    void configureDiplomacy(long tick, MatchConfig config, MatchLog log, PlayState play, DiplomacySetup setup) {
        if (tick != 1 || diplomacy.teamPlay() || setup.snapshot().teams().size() != config.factions()) {
            log.warn(tick, "ignored diplomacy setup: late, duplicate or wrong faction count");
            return;
        }
        diplomacy = DiplomacyState.restore(setup.snapshot());
        play.gates().touch(); // GateLinks.Pass caches per faction with the alliances baked in
    }

    void restoreDiplomacy(MatchConfig config, PlayState play, DiplomacyState saved) {
        if (saved.factions() != config.factions()) {
            throw new IllegalArgumentException("saved diplomacy faction count differs from match config");
        }
        diplomacy = saved;
        play.gates().touch();
    }

    void recordLoss(MatchState state, int handle) {
        int faction = state.buildings().faction(handle);
        if (aiSlots.get(faction) != null) {
            Footprint at = state.footprintOf(handle);
            alerts.lost(
                    faction,
                    state.buildings().template(handle),
                    at.anchorX(),
                    at.anchorZ(),
                    at.rotation(),
                    state.tick());
        }
    }
}
