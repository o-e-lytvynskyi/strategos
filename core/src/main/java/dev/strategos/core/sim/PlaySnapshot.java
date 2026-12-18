package dev.strategos.core.sim;

import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.ability.AbilityStore;
import dev.strategos.core.sim.aura.AuraStore;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.HerdStore;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.core.sim.formation.FormationStore;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.hero.HeroRoster;
import dev.strategos.core.sim.order.StanceStore;
import dev.strategos.core.sim.rank.ExperienceStore;
import dev.strategos.core.sim.scenario.ScenarioRuntime;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.SiteStore;
import dev.strategos.core.sim.victory.VictoryState;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How the match is played (MATCH-01, AI-01): the outcome as {@code Outcome} saves it, the computer players, and
 * which of them think early.
 */
@CoreApi
public record PlaySnapshot(
        List<Long> outcome,
        List<AiSlots.Saved> ai,
        long aiWake,
        List<Long> alerts,
        List<List<String>> progress,
        List<Long> matchStats,
        List<Long> vision,
        ShotStore.Snapshot shots,
        List<StanceStore.Saved> stances,
        List<GarrisonStore.Saved> garrisons,
        List<Long> territory,
        List<Long> capture,
        List<Long> gates,
        List<Long> breaches,
        Depth depth,
        @Nullable DiplomacyState diplomacy,
        @Nullable FactionPresentation presentation,
        FogSnapshot fog) {
    /**
     * What M10 adds to a play, each part saved only when non-empty (M10 spec §0.3): the abilities' cooldowns and
     * timed modifiers (UNIT-10), the experience and ranks (CMB-11), the formations (ORD-06), and M12's treasures
     * (ECO-11). The parts share one
     * record so the play's codec stays within the sixteen fields a record codec builder takes; the codec writes
     * them as fields of the play all the same.
     */
    @CoreApi
    public record Depth(
            AbilityStore.Saved abilities,
            ExperienceStore.Saved experience,
            FormationStore.Saved formations,
            TreasureStore.Saved treasures,
            ScenarioRuntime.Saved scenario,
            AuraStore.Saved auras,
            HeroRoster.Saved heroes,
            VictoryState.Saved victory,
            RelicStore.Saved relics,
            SiteStore.Saved sites,
            HerdStore.Saved herds,
            MarketBook.Saved market,
            TradeRoutes.Saved trade) {
        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes,
                VictoryState.Saved victory,
                RelicStore.Saved relics,
                SiteStore.Saved sites,
                HerdStore.Saved herds,
                MarketBook.Saved market,
                TradeRoutes.Saved trade) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    ScenarioRuntime.Saved.EMPTY,
                    auras,
                    heroes,
                    victory,
                    relics,
                    sites,
                    herds,
                    market,
                    trade);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                ScenarioRuntime.Saved scenario) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    scenario,
                    AuraStore.Saved.EMPTY,
                    HeroRoster.Saved.EMPTY,
                    VictoryState.Saved.EMPTY,
                    RelicStore.Saved.EMPTY,
                    SiteStore.Saved.EMPTY,
                    HerdStore.Saved.EMPTY,
                    MarketBook.Saved.EMPTY,
                    TradeRoutes.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes,
                VictoryState.Saved victory,
                RelicStore.Saved relics,
                SiteStore.Saved sites,
                HerdStore.Saved herds) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    auras,
                    heroes,
                    victory,
                    relics,
                    sites,
                    herds,
                    MarketBook.Saved.EMPTY,
                    TradeRoutes.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes,
                VictoryState.Saved victory,
                RelicStore.Saved relics,
                SiteStore.Saved sites) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    auras,
                    heroes,
                    victory,
                    relics,
                    sites,
                    HerdStore.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes,
                VictoryState.Saved victory,
                RelicStore.Saved relics) {
            this(abilities, experience, formations, treasures, auras, heroes, victory, relics, SiteStore.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes,
                VictoryState.Saved victory) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    auras,
                    heroes,
                    victory,
                    RelicStore.Saved.EMPTY,
                    SiteStore.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras,
                HeroRoster.Saved heroes) {
            this(abilities, experience, formations, treasures, auras, heroes, VictoryState.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures,
                AuraStore.Saved auras) {
            this(abilities, experience, formations, treasures, auras, HeroRoster.Saved.EMPTY, VictoryState.Saved.EMPTY);
        }

        public Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures) {
            this(
                    abilities,
                    experience,
                    formations,
                    treasures,
                    AuraStore.Saved.EMPTY,
                    HeroRoster.Saved.EMPTY,
                    VictoryState.Saved.EMPTY);
        }

        public Depth(AbilityStore.Saved abilities, ExperienceStore.Saved experience, FormationStore.Saved formations) {
            this(
                    abilities,
                    experience,
                    formations,
                    TreasureStore.Saved.EMPTY,
                    AuraStore.Saved.EMPTY,
                    HeroRoster.Saved.EMPTY,
                    VictoryState.Saved.EMPTY);
        }

        public static final Depth EMPTY =
                new Depth(AbilityStore.Saved.EMPTY, ExperienceStore.Saved.EMPTY, FormationStore.Saved.EMPTY);
    }

    public static final PlaySnapshot EMPTY = new PlaySnapshot(
            List.of(),
            List.of(),
            0,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            ShotStore.Snapshot.EMPTY,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Depth.EMPTY);

    public AbilityStore.Saved abilities() {
        return depth.abilities();
    }

    public ExperienceStore.Saved experience() {
        return depth.experience();
    }

    public FormationStore.Saved formations() {
        return depth.formations();
    }

    public ScenarioRuntime.Saved scenario() {
        return depth.scenario();
    }

    public AuraStore.Saved auras() {
        return depth.auras();
    }

    public HeroRoster.Saved heroes() {
        return depth.heroes();
    }

    public VictoryState.Saved victory() {
        return depth.victory();
    }

    public RelicStore.Saved relics() {
        return depth.relics();
    }

    public SiteStore.Saved sites() {
        return depth.sites();
    }

    public HerdStore.Saved herds() {
        return depth.herds();
    }

    public MarketBook.Saved market() {
        return depth.market();
    }

    public TradeRoutes.Saved trade() {
        return depth.trade();
    }

    /** A play without diplomacy and presentation: the enclosing snapshot supplies them (schema 4, 7). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates,
            List<Long> breaches,
            Depth depth) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                depth,
                null,
                null,
                FogSnapshot.EMPTY);
    }

    /** Compatibility construction before schema 9 (with M9/M10 state, diplomacy and presentation). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates,
            List<Long> breaches,
            Depth depth,
            @Nullable DiplomacyState diplomacy,
            @Nullable FactionPresentation presentation) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                depth,
                diplomacy,
                presentation,
                FogSnapshot.EMPTY);
    }

    /** A play without formations, as before ORD-06 saved them (M10 spec §0.3). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates,
            List<Long> breaches,
            AbilityStore.Saved abilities,
            ExperienceStore.Saved experience) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                new Depth(abilities, experience, FormationStore.Saved.EMPTY));
    }

    /** A play without experience, as before CMB-11 saved it (M10 spec §0.3). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates,
            List<Long> breaches,
            AbilityStore.Saved abilities) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                abilities,
                ExperienceStore.Saved.EMPTY);
    }

    /** A play without abilities, as before UNIT-10 saved them (M10 spec §0.3). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates,
            List<Long> breaches) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                Depth.EMPTY);
    }

    /** A play without the M9 and M10 state, with diplomacy and presentation. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            @Nullable DiplomacyState diplomacy,
            @Nullable FactionPresentation presentation) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Depth.EMPTY,
                diplomacy,
                presentation,
                FogSnapshot.EMPTY);
    }

    /** Compatibility construction through schema 6; the enclosing snapshot supplies legacy presentation. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            @Nullable DiplomacyState diplomacy) {
        this(outcome, ai, aiWake, alerts, progress, matchStats, vision, shots, stances, garrisons, diplomacy, null);
    }

    public PlaySnapshot withPresentation(FactionPresentation saved) {
        return new PlaySnapshot(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                depth,
                diplomacy,
                saved,
                fog);
    }

    public PlaySnapshot withDiplomacy(DiplomacyState saved) {
        return new PlaySnapshot(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                breaches,
                depth,
                saved,
                presentation,
                fog);
    }

    /** A play without breaches, as before the M9 soak's fix saved them (BLD-13). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture,
            List<Long> gates) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                gates,
                List.of());
    }

    /** A play without gates, as before PATH-12 saved them (M9 spec §2.9). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory,
            List<Long> capture) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                capture,
                List.of());
    }

    /** A play without capture, as before CMB-10 saved it (M9 spec §2.6). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons,
            List<Long> territory) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                vision,
                shots,
                stances,
                garrisons,
                territory,
                List.of());
    }

    /** A play without territory, as before TERR-01 saved it (M9 spec §2.3). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons) {
        this(outcome, ai, aiWake, alerts, progress, matchStats, vision, shots, stances, garrisons, List.of());
    }

    /** A play before M6 introduced research, statistics and vision state. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances,
            List<GarrisonStore.Saved> garrisons) {
        this(outcome, ai, aiWake, alerts, List.of(), List.of(), List.of(), shots, stances, garrisons, List.of());
    }

    /** A play without garrisons, as before BLD-16 saved them. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances) {
        this(outcome, ai, aiWake, alerts, progress, matchStats, vision, shots, stances, List.of());
    }

    /** A play without stances, as before CMB-05 saved them. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats,
            List<Long> vision,
            ShotStore.Snapshot shots) {
        this(outcome, ai, aiWake, alerts, progress, matchStats, vision, shots, List.of(), List.of());
    }

    /** A play without vision, as before FOW-01 saved it. */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            List<List<String>> progress,
            List<Long> matchStats) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                matchStats,
                List.of(),
                ShotStore.Snapshot.EMPTY,
                List.of(),
                List.of());
    }

    /** A play without shots/stances/garrisons, as before combat saves (M5). */
    public PlaySnapshot(
            List<Long> outcome,
            List<AiSlots.Saved> ai,
            long aiWake,
            List<Long> alerts,
            ShotStore.Snapshot shots,
            List<StanceStore.Saved> stances) {
        this(outcome, ai, aiWake, alerts, List.of(), List.of(), List.of(), shots, stances, List.of());
    }

    /** A play without stances or garrisons, as before CMB-05 / BLD-16. */
    public PlaySnapshot(
            List<Long> outcome, List<AiSlots.Saved> ai, long aiWake, List<Long> alerts, ShotStore.Snapshot shots) {
        this(outcome, ai, aiWake, alerts, List.of(), List.of(), List.of(), shots, List.of(), List.of());
    }

    /** A play with no match statistics, as before M6 saved them. */
    public PlaySnapshot(
            List<Long> outcome, List<AiSlots.Saved> ai, long aiWake, List<Long> alerts, List<List<String>> progress) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                progress,
                List.of(),
                List.of(),
                ShotStore.Snapshot.EMPTY,
                List.of(),
                List.of());
    }

    /** A play with nothing researched, as before TECH-01 saved the techs. */
    public PlaySnapshot(List<Long> outcome, List<AiSlots.Saved> ai, long aiWake, List<Long> alerts) {
        this(
                outcome,
                ai,
                aiWake,
                alerts,
                List.of(),
                List.of(),
                List.of(),
                ShotStore.Snapshot.EMPTY,
                List.of(),
                List.of());
    }

    /** A play with no live alert, as before MATCH-04 saved them. */
    public PlaySnapshot(List<Long> outcome, List<AiSlots.Saved> ai, long aiWake) {
        this(
                outcome,
                ai,
                aiWake,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                ShotStore.Snapshot.EMPTY,
                List.of(),
                List.of());
    }

    /** Whether the persisted victory outcome is terminal, even if the registry record is older. */
    public boolean ended() {
        Outcome restored = new Outcome();
        restored.restore(outcome);
        return restored.ended();
    }

    public PlaySnapshot {
        outcome = List.copyOf(outcome);
        ai = List.copyOf(ai);
        alerts = List.copyOf(alerts);
        progress = progress.stream().<List<String>>map(List::copyOf).toList();
        matchStats = List.copyOf(matchStats);
        vision = List.copyOf(vision);
        stances = List.copyOf(stances);
        garrisons = List.copyOf(garrisons);
        territory = List.copyOf(territory);
        capture = List.copyOf(capture);
        gates = List.copyOf(gates);
        breaches = List.copyOf(breaches);
    }
}
