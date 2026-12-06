package dev.strategos.core.sim;

import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ability.AbilityStore;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.NodeStore;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.core.sim.formation.FormationStore;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.order.StanceStore;
import dev.strategos.core.sim.rank.ExperienceStore;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A match at a completed tick: everything a restore needs, its terrain pages as references to the slices they were
 * built from, path requests in flight with their results computed, stable template bindings (schema 3),
 * and immutable diplomacy authority (schema 4).
 * The schema version is not a field: the snapshot codec writes and migrates {@code "v"} (M0 spec 5.8).
 */
@CoreApi
public record MatchSnapshot(
        MatchConfig config,
        long tick,
        long templateSetHash,
        EntitySlots slots,
        List<UnitRecord> units,
        List<CommandEnvelope> pendingCommands,
        List<PageRef> pages,
        PathStore.Queue paths,
        int nextGroup,
        List<Long> treasury,
        List<Long> terrainEdits,
        List<NodeStore.Saved> nodes,
        List<BuildingStore.Saved> buildings,
        List<Long> ledger,
        List<CarryStore.Saved> carried,
        Play play,
        List<TemplateBinding> templateBindings) {
    /**
     * How the match is played (MATCH-01, AI-01): the outcome as {@code Outcome} saves it, the computer players, and
     * which of them think early.
     */
    @CoreApi
    public record Play(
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
         * timed modifiers (UNIT-10), the experience and ranks (CMB-11) and the formations (ORD-06). The parts share one
         * record so the play's codec stays within the sixteen fields a record codec builder takes; the codec writes
         * them as fields of the play all the same.
         */
        @CoreApi
        public record Depth(
                AbilityStore.Saved abilities,
                ExperienceStore.Saved experience,
                FormationStore.Saved formations,
                TreasureStore.Saved treasures) {
            public Depth(
                    AbilityStore.Saved abilities, ExperienceStore.Saved experience, FormationStore.Saved formations) {
                this(abilities, experience, formations, TreasureStore.Saved.EMPTY);
            }

            public static final Depth EMPTY =
                    new Depth(AbilityStore.Saved.EMPTY, ExperienceStore.Saved.EMPTY, FormationStore.Saved.EMPTY);
        }

        public static final Play EMPTY = new Play(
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

        /** A play without diplomacy and presentation: the enclosing snapshot supplies them (schema 4, 7). */
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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

        public Play withPresentation(FactionPresentation saved) {
            return new Play(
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

        public Play withDiplomacy(DiplomacyState saved) {
            return new Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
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
        public Play(
                List<Long> outcome,
                List<AiSlots.Saved> ai,
                long aiWake,
                List<Long> alerts,
                ShotStore.Snapshot shots,
                List<StanceStore.Saved> stances) {
            this(outcome, ai, aiWake, alerts, List.of(), List.of(), List.of(), shots, stances, List.of());
        }

        /** A play without stances or garrisons, as before CMB-05 / BLD-16. */
        public Play(
                List<Long> outcome, List<AiSlots.Saved> ai, long aiWake, List<Long> alerts, ShotStore.Snapshot shots) {
            this(outcome, ai, aiWake, alerts, List.of(), List.of(), List.of(), shots, List.of(), List.of());
        }

        /** A play with no match statistics, as before M6 saved them. */
        public Play(
                List<Long> outcome,
                List<AiSlots.Saved> ai,
                long aiWake,
                List<Long> alerts,
                List<List<String>> progress) {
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
        public Play(List<Long> outcome, List<AiSlots.Saved> ai, long aiWake, List<Long> alerts) {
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
        public Play(List<Long> outcome, List<AiSlots.Saved> ai, long aiWake) {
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

        public Play {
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

    /** Saved session indices, resolved by stable id on restore; absent in legacy snapshots. */
    @CoreApi
    public record TemplateBinding(int index, TemplateId id) {}

    /** Authority is non-null on every enclosing snapshot, including compatibility constructors. */
    public DiplomacyState diplomacy() {
        return java.util.Objects.requireNonNull(play.diplomacy());
    }

    public FactionPresentation presentation() {
        return java.util.Objects.requireNonNull(play.presentation());
    }

    public MatchSnapshot {
        var savedDiplomacy = play.diplomacy();
        if (savedDiplomacy == null) {
            savedDiplomacy = DiplomacyState.identity(config.factions());
            play = play.withDiplomacy(savedDiplomacy);
        }
        if (savedDiplomacy.factions() != config.factions()) {
            throw new IllegalArgumentException("saved diplomacy faction count differs from match config");
        }
        var savedPresentation = play.presentation();
        if (savedPresentation == null) {
            savedPresentation = FactionPresentation.legacy(config.factions());
            play = play.withPresentation(savedPresentation);
        }
        if (savedPresentation.styles().size() != config.factions()) {
            throw new IllegalArgumentException("saved presentation faction count differs from match config");
        }
        play.fog().validate(config, tick);
        templateBindings = List.copyOf(templateBindings);
        buildings = List.copyOf(buildings);
        ledger = List.copyOf(ledger);
        carried = List.copyOf(carried);
        units = List.copyOf(units);
        treasury = List.copyOf(treasury);
        terrainEdits = List.copyOf(terrainEdits);
        nodes = List.copyOf(nodes);
        pendingCommands = List.copyOf(pendingCommands);
        pages = List.copyOf(pages);
    }

    /** Snapshot without a persisted session table; live building references require bindings before restore. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried,
            Play play) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                play,
                List.of());
    }

    /** A snapshot from before victory and computer players (MATCH-01, AI-01). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<CarryStore.Saved> carried) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                ledger,
                carried,
                Play.EMPTY);
    }

    /** A snapshot from before gathering (ECO-05): no ledger, no loads. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes,
            List<BuildingStore.Saved> buildings) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                buildings,
                List.of(),
                List.of());
    }

    /** A snapshot from before buildings (BLD-01). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits,
            List<NodeStore.Saved> nodes) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                nodes,
                List.of());
    }

    /** A snapshot from before resource nodes (ECO-02). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury,
            List<Long> terrainEdits) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                terrainEdits,
                List.of());
    }

    /** A snapshot from before the core edited terrain (M3 T5). */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup,
            List<Long> treasury) {
        this(
                config,
                tick,
                templateSetHash,
                slots,
                units,
                pendingCommands,
                pages,
                paths,
                nextGroup,
                treasury,
                List.of());
    }

    /** A snapshot from before the economy (ECO-01): no treasury. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths,
            int nextGroup) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, paths, nextGroup, List.of());
    }

    /** A snapshot from before group orders (ORD-02): the next group id is the first. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages,
            PathStore.Queue paths) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, paths, MatchState.FIRST_GROUP);
    }

    /** A snapshot with no path request in flight. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands,
            List<PageRef> pages) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, pages, PathStore.Queue.EMPTY);
    }

    /** A snapshot without terrain pages. */
    public MatchSnapshot(
            MatchConfig config,
            long tick,
            long templateSetHash,
            EntitySlots slots,
            List<UnitRecord> units,
            List<CommandEnvelope> pendingCommands) {
        this(config, tick, templateSetHash, slots, units, pendingCommands, List.of());
    }
}
