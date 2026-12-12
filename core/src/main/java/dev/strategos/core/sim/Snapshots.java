package dev.strategos.core.sim;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.ability.AbilitySwap;
import dev.strategos.core.sim.civ.CivBonuses;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.EconomyChecks;
import dev.strategos.core.sim.econ.Treasury;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.TerrainEdits;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.prod.Production;
import dev.strategos.core.sim.prod.Techs;
import dev.strategos.core.sim.rank.ExperienceStore;
import dev.strategos.core.sim.rank.Ranks;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import dev.strategos.core.sim.unitai.StateId;
import dev.strategos.core.sim.unitai.UnitAi;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Takes a match state's snapshot and rebuilds a state from one. */
final class Snapshots {
    private Snapshots() {}

    /**
     * The state at its current tick: everything a restore needs, units in index order. Path jobs in flight are joined,
     * so their results travel with the snapshot.
     */
    static MatchSnapshot take(MatchState s) {
        EntityStore entities = s.entities();
        List<UnitRecord> units = new ArrayList<>(entities.aliveCount());
        for (int i = 0; i < entities.highWater(); i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            MotionStore motion = s.motion();
            OrderQueues orders = s.orders();
            AiStateStore ai = s.ai();
            units.add(new UnitRecord(
                    entities.handleAt(i),
                    s.templates().byIndex(s.identity().templateIndex(i)).id(),
                    new FactionSlot(s.identity().faction(i)),
                    motion.x(i),
                    motion.y(i),
                    motion.z(i),
                    motion.yaw(i),
                    new AiStateStore.Saved(UnitAi.leaf(ai.code(i)), ai.data0(i), ai.data1(i)),
                    orders.kind(i) != OrderKind.NONE ? new Vec2d(orders.targetX(i), orders.targetZ(i)) : null,
                    s.paths().unitPath(i),
                    motion.extra(i),
                    orders.saved(i),
                    s.health().damage(i),
                    s.abstractTravel().save(i, entities.handleAt(i))));
        }
        PageResidency.Saved residency = s.terrain().saveResidency();
        ExperienceStore.Saved ranked = s.play().experience().save(entities);
        @SuppressWarnings("NullAway") // residency is a nullable record component, which NullAway reads as non-null here
        MatchSnapshot taken = new MatchSnapshot(
                s.config(),
                s.tick(),
                s.templates().hash(),
                entities.slots(),
                units,
                List.copyOf(s.pendingCommands()),
                s.pageRefs(),
                s.paths().queue(),
                s.nextGroup(),
                treasury(s),
                s.terrainEdits().save(),
                s.nodes().count() > 0
                        ? s.nodes().save(i -> s.templates().byIndex(i).id().value())
                        : List.of(),
                s.buildings().empty()
                        ? List.of()
                        : s.buildings().save(i -> {
                            TechDef tech = s.templates().techByIndex(i);
                            return tech == null ? null : tech.id().value();
                        }),
                ledger(s),
                s.carry().empty() ? List.of() : s.carry().save(entities.highWater(), entities::handleAt),
                new PlaySnapshot(
                        s.outcome().save(),
                        s.aiSlots().save(),
                        s.aiSlots().wakeMask(),
                        s.matchPlay().alerts().save(),
                        s.progress().save(),
                        s.matchStats().save(),
                        s.visionSystem() != null ? s.visionSystem().save() : List.of(),
                        s.shots().save(),
                        s.stances().save(),
                        s.garrison().save(),
                        s.play().territorySystem() != null
                                ? s.play().territorySystem().save()
                                : List.of(),
                        s.play().capture().save(),
                        s.play().gates().save(),
                        s.play().breaches().save(entities::isAlive),
                        new PlaySnapshot.Depth(
                                s.play().abilities().save(s),
                                ranked,
                                s.play().formations().save(),
                                s.play().treasures().save(),
                                s.scenario().save(),
                                s.play().auras().save(s),
                                s.play().heroes().save(s.templates()),
                                s.play().victory().save(),
                                s.play().relics().save(),
                                s.play().sites().save(),
                                s.play().herds().save(),
                                s.play().market().save(),
                                s.play().trade().save()),
                        s.diplomacy(),
                        s.presentation(),
                        new FogSnapshot(
                                s.visionSystem() == null
                                        ? List.of()
                                        : s.visionSystem().saveReceived(),
                                s.buildingMemories().save())),
                s.buildings().empty()
                        ? List.of()
                        : s.templates().all().stream()
                                .map(t -> new MatchSnapshot.TemplateBinding(t.netIndex(), t.id()))
                                .toList(),
                residency,
                s.legacyReplay() ? List.of() : s.terrain().saveBaselinePages(),
                s.legacyReplay() ? List.of() : s.terrain().saveEvictedFloors(),
                pendingRebuild(s),
                s.savePendingFootprints(),
                pendingEdits(s));
        return taken;
    }

    /** The pages whose rebuild waits for the next paced tick, ascending; a restore calls their change on time. */
    private static List<Integer> pendingRebuild(MatchState s) {
        BitSet pages = new BitSet();
        s.terrain().markPendingRebuilds(pages);
        return pages.stream().boxed().toList();
    }

    /** The resident pages' terrain edits no rebuild has laid over their slice yet, as {page, count} pairs. */
    private static List<Integer> pendingEdits(MatchState s) {
        List<Integer> out = new ArrayList<>();
        PageResidency residency = s.terrain().residency();
        TerrainEdits edits = s.terrainEdits();
        for (int p = 0; p < edits.pageCount(); p++) {
            if (edits.pending(p) > 0 && (residency == null || !residency.isSummary(p))) {
                out.add(p);
                out.add(edits.pending(p));
            }
        }
        return out;
    }

    /** Refuses a saved list of waiting footprint changes ({kind, x, z, y}) that names a kind or column that is none. */
    private static void checkPendingFootprints(MatchState state, List<Integer> ops) {
        MatchBounds bounds = state.config().bounds();
        for (int i = 0; i < ops.size(); i += 4) {
            int kind = ops.get(i);
            int x = ops.get(i + 1);
            int z = ops.get(i + 2);
            if (kind < PendingFootprints.BLOCK
                    || kind > PendingFootprints.LOWER
                    || x < 0
                    || z < 0
                    || x >= bounds.sizeX()
                    || z >= bounds.sizeZ()) {
                throw new IllegalArgumentException("a saved footprint change of kind " + kind + " at column (" + x
                        + ", " + z + ") is none in a match of " + bounds.sizeX() + " by " + bounds.sizeZ());
            }
        }
    }

    /** Takes the saved pending edits ({page, count} pairs) off the restored ones, refusing a page or count that is none. */
    private static List<Long> holdBackEdits(MatchState state, List<Integer> pending) {
        TerrainEdits edits = state.terrainEdits();
        List<Long> held = new ArrayList<>();
        for (int k = 0; k < pending.size(); k += 2) {
            int page = pending.get(k);
            int n = pending.get(k + 1);
            if (page < 0 || page >= edits.pageCount() || n < 0 || n > edits.count(page)) {
                throw new IllegalArgumentException("a saved " + n + " pending terrain edits of page " + page
                        + ", which holds " + (page < 0 || page >= edits.pageCount() ? "none" : edits.count(page)));
            }
            held.addAll(edits.holdBack(page, n));
        }
        return held;
    }

    /** Makes the footprint changes a snapshot kept waiting again, as the live match made them. */
    private static void redoFootprints(MatchState state, List<Integer> ops) {
        for (int i = 0; i + 3 < ops.size(); i += 4) {
            int x = ops.get(i + 1);
            int z = ops.get(i + 2);
            int y = ops.get(i + 3);
            switch (ops.get(i)) {
                case PendingFootprints.BLOCK -> state.blockColumn(x, z);
                case PendingFootprints.RELEASE -> state.releaseColumn(x, z);
                case PendingFootprints.RAISE -> state.raiseTop(x, z, y, false);
                default -> state.lowerTop(x, z, y);
            }
        }
    }

    /** The economy ledger's counters, or none while nothing was found or taken (ECO-05). */
    private static List<Long> ledger(MatchState s) {
        if (s.ledger().empty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        for (long v : s.ledger().save()) {
            out.add(v);
        }
        return out;
    }

    /**
     * The ledger as saved; a save from before gathering that has nodes gets one whose balances hold: what its nodes hold
     * is what was found, and nothing was taken.
     */
    private static void restoreLedger(MatchState state, MatchSnapshot snapshot) {
        if (!snapshot.ledger().isEmpty()) {
            long[] counters = new long[snapshot.ledger().size()];
            for (int k = 0; k < counters.length; k++) {
                counters[k] = snapshot.ledger().get(k);
            }
            state.ledger().restore(counters);
            return;
        }
        for (int id = 1; id <= state.nodes().count(); id++) {
            state.ledger().found(state.nodes().resource(id), state.nodes().amount(id));
        }
    }

    /** The treasury's counters, or none while it is empty, so a match without an economy saves as before. */
    private static List<Long> treasury(MatchState s) {
        if (s.treasury().empty()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        for (long v : s.treasury().save()) {
            out.add(v);
        }
        return out;
    }

    /**
     * A state at the snapshot's tick. Templates are looked up by id, so a changed set still loads; a unit whose template
     * the set lacks, or whose state is no leaf of the unit tree, throws, naming the unit. Each unit's machine is put back
     * as saved, without hooks. Terrain pages are rebuilt from {@code slices}; one whose slice is missing
     * stays unpublished with its slice hash known, and a slice that does not hash to its reference throws.
     */
    static MatchState restore(MatchSnapshot snapshot, TemplateSet templates, MatchLog log, SliceSource slices) {
        return restore(snapshot, templates, RuleCatalogue.DEFAULT, log, slices, SummarySource.NONE);
    }

    /** As {@link #restore(MatchSnapshot, TemplateSet, MatchLog, SliceSource)}, with {@code summaries} for evicted pages. */
    static MatchState restore(
            MatchSnapshot snapshot, TemplateSet templates, MatchLog log, SliceSource slices, SummarySource summaries) {
        return restore(snapshot, templates, RuleCatalogue.DEFAULT, log, slices, summaries);
    }

    /** As {@link #restore(MatchSnapshot, TemplateSet, MatchLog, SliceSource)}, the civilisations' rules made by {@code catalogue}. */
    static MatchState restore(
            MatchSnapshot snapshot, TemplateSet templates, RuleCatalogue catalogue, MatchLog log, SliceSource slices) {
        return restore(snapshot, templates, catalogue, log, slices, SummarySource.NONE);
    }

    /** As {@link #restore(MatchSnapshot, TemplateSet, RuleCatalogue, MatchLog, SliceSource)}, with {@code summaries}. */
    static MatchState restore(
            MatchSnapshot snapshot,
            TemplateSet templates,
            RuleCatalogue catalogue,
            MatchLog log,
            SliceSource slices,
            SummarySource summaries) {
        return restore(snapshot, templates, catalogue, log, slices, summaries, false);
    }

    static MatchState restore(
            MatchSnapshot snapshot,
            TemplateSet templates,
            RuleCatalogue catalogue,
            MatchLog log,
            SliceSource slices,
            SummarySource summaries,
            boolean legacyReplay) {
        int[] alive = new int[snapshot.units().size()];
        for (int i = 0; i < alive.length; i++) {
            alive[i] = snapshot.units().get(i).handle();
        }
        EntityStore entities = EntityStore.restore(snapshot.slots(), alive);
        MatchState state = new MatchState(
                snapshot.config(),
                templates,
                catalogue,
                entities,
                log,
                legacyReplay,
                snapshot.templateSetHash() == templates.hash());
        state.setTick(snapshot.tick());
        MatchStateIo.restoreDiplomacy(state, snapshot.diplomacy());
        MatchStateIo.restorePresentation(state, snapshot.presentation());
        state.setNextGroup(snapshot.nextGroup());
        state.progress().restore(snapshot.play().progress());
        state.matchStats().restore(snapshot.play().matchStats());
        Techs.reapply(state, null); // the stats start empty: the researched techs' effects, before anything reads them
        long[] counters =
                new long[state.treasury().factions() * state.treasury().resources() * 5];
        if (!snapshot.treasury().isEmpty()
                && Treasury.savedBlocks(snapshot.treasury().size(), counters.length / 5) < 0) { // the optional blocks
            throw new IllegalArgumentException(
                    "a saved treasury of " + snapshot.treasury().size() + " counters for "
                            + state.treasury().factions() + " factions and "
                            + state.treasury().resources() + " resources");
        }
        if (snapshot.treasury().size() > counters.length) {
            counters = new long[snapshot.treasury().size()];
        }
        for (int k = 0; k < snapshot.treasury().size(); k++) {
            counters[k] = snapshot.treasury().get(k);
        }
        state.treasury().restore(counters); // as saved, the starting grant included; none saved is none at all
        for (UnitRecord unit : snapshot.units()) {
            UnitTemplate template = templates.byId(unit.template());
            if (template == null) {
                throw new IllegalArgumentException("unit " + Handle.toString(unit.handle()) + " needs template "
                        + unit.template() + ", which the template set lacks");
            }
            StateId leaf = unit.ai().state();
            if (!leaf.equals(UnitAi.leaf(leaf.name()))) {
                throw new IllegalArgumentException("unit " + Handle.toString(unit.handle()) + " is in state " + leaf
                        + ", which is no leaf of the unit tree");
            }
            int index = Handle.index(unit.handle());
            state.identity().set(index, template.netIndex(), unit.faction().value());
            state.motion().set(index, unit.x(), unit.y(), unit.z(), unit.yaw());
            state.ai().restore(index, unit.ai());
            Vec2d target = unit.target();
            if (target != null) {
                state.orders()
                        .restore(
                                index,
                                target.x(),
                                target.z(),
                                AbilitySwap.remap(
                                        unit.orders(),
                                        snapshot.play().abilities().ids(),
                                        templates,
                                        unit.handle()));
            } else {
                state.orders().clear(index);
            }
            state.paths().set(index, unit.path());
            state.motion().setExtra(index, unit.motion());
            state.health().setDamage(index, unit.damage());
            if (unit.travel() != null) {
                state.abstractTravel().restore(index, unit.handle(), unit.travel());
            }
        }
        state.pendingCommands().addAll(snapshot.pendingCommands());
        state.terrainEdits().restore(snapshot.terrainEdits()); // before the pages, whose publication applies them
        for (int p = 0; p < state.terrainEdits().pageCount(); p++) {
            state.terrainEdits().markApplied(p); // what no page is built from is as published as the live one's was
        }
        if (!snapshot.nodes().isEmpty()) {
            state.nodes()
                    .restore(
                            snapshot.nodes(),
                            id -> templateIndex(
                                    templates, id)); // before the pages, so their publication finds none again
        }
        dev.strategos.core.sim.econ.Deposits.restoreFootprints(state); // before the pages too (ECO-08)
        if (!snapshot.buildings().isEmpty()) {
            BuildingRestore.restore(
                    state,
                    SavedTemplates.buildings(
                            snapshot, templates)); // before the pages, so their footprints are laid over them
        }
        state.play().restoreGates(snapshot.play().gates()); // before the pages too (PATH-12)
        state.outcome().restore(snapshot.play().outcome());
        var scenario = snapshot.play().depth().scenario();
        if (!scenario.script().empty()) {
            var problems = ScenarioValidation.problems(
                    scenario.script(),
                    "saved scenario",
                    state.config().factions(),
                    templates,
                    state.config().rules().economy());
            if (!problems.isEmpty())
                throw new IllegalArgumentException(problems.getFirst().toString());
            state.scenario().restore(scenario);
        }
        state.aiSlots().restore(snapshot.play().ai(), snapshot.play().aiWake());
        AiHandicap.reapply(state); // the stats start empty: each computer player's open handicap (AI-05)
        CivBonuses.reapply(state); // and each civilisation's bonuses (CIV-01)
        NightFactor.reapply(state); // and night's vision at the restored tick (MATCH-16)
        state.matchPlay().alerts().restore(snapshot.play().alerts());
        state.shots().restore(snapshot.play().shots());
        state.stances().restore(snapshot.play().stances(), Handle::index);
        Garrisons.restore(state, snapshot.play().garrisons());
        state.play().capture().restore(snapshot.play().capture());
        state.play().breaches().restore(snapshot.play().breaches());
        state.play().abilities().restore(snapshot.play().abilities(), templates, state.stats(), state.entities());
        state.play()
                .auras()
                .restore(snapshot.play().auras(), templates, state.stats(), state.entities(), state.identity());
        state.play().heroes().restore(snapshot.play().heroes(), templates, state.entities(), state.identity());
        state.play().victory().restore(snapshot.play().victory(), state.config().factions(), state.buildings());
        state.play()
                .relics()
                .restore(
                        snapshot.play().relics(),
                        state.entities(),
                        state.buildings(),
                        state.config().bounds());
        state.play()
                .sites()
                .restore(
                        snapshot.play().sites(),
                        state.config().factions(),
                        state.config().bounds());
        state.play()
                .herds()
                .restore(
                        snapshot.play().herds(),
                        state.entities(),
                        state.identity(),
                        state.config().factions());
        state.play().market().restore(snapshot.play().market());
        state.play()
                .trade()
                .restore(snapshot.play().trade(), state); // after the units' states and orders and the buildings
        Ranks.restore(state, snapshot.play().experience());
        state.play().formations().restore(snapshot.play().formations());
        state.play()
                .treasures()
                .restore(
                        snapshot.play().depth().treasures(),
                        state.config().bounds(),
                        state.config().rules().economy().size());
        for (CarryStore.Saved load : snapshot.carried()) {
            if (!state.entities().isAlive(load.handle())) {
                throw new IllegalArgumentException(
                        "a saved load for " + Handle.toString(load.handle()) + ", which is no live unit");
            }
            state.carry().restore(Handle.index(load.handle()), load);
        }
        restoreLedger(state, snapshot);
        EconomyChecks.restoreClaims(state);
        Production.recount(state); // the population follows from the state (ECO-06)
        int missingSummaries = 0;
        int summaryTotal = 0;
        if (snapshot.residency() != null) {
            summaryTotal = snapshot.residency().infantryHashes().size();
            missingSummaries = state.terrain().restoreResidency(snapshot.residency(), summaries);
        }
        int missing = 0;
        PageResidency residency = state.terrain().residency();
        int pagesX = residency != null ? residency.pagesX() : 0;
        List<TerrainPage> pages = new ArrayList<>();
        if (!legacyReplay) {
            state.terrain().restoreBaselinePages(snapshot.baselinePages());
            state.terrain().restoreEvictedFloors(snapshot.evictedFloors());
        }
        for (PageRef ref : snapshot.pages()) {
            if (ref.pending()) {
                state.terrain().expect(ref);
                state.terrain().restoreEvictedFloors(ref, slices);
                if (residency == null || !residency.isSummary(ref.z() * pagesX + ref.x())) {
                    missing++;
                }
                continue;
            }
            byte[] slice = slices.slice(ref.slice());
            if (slice == null) {
                state.terrain().expect(ref);
                missing++;
                continue;
            }
            TerrainPage page = TerrainPage.rebuild(new PageCoord(ref.x(), ref.z()), slice);
            if (page.sliceHash() != ref.slice()) {
                throw new IllegalArgumentException("the slice of page (" + ref.x() + ", " + ref.z() + ") hashes to "
                        + Long.toHexString(page.sliceHash()) + ", the snapshot says " + Long.toHexString(ref.slice()));
            }
            pages.add(page);
        }
        checkPendingFootprints(state, snapshot.pendingFootprints());
        state.undoPendingFootprints(snapshot.pendingFootprints()); // the pages are as the live ones stood
        List<Long> held = holdBackEdits(state, snapshot.pendingEdits());
        state.terrain().publishAll(pages, true);
        redoFootprints(state, snapshot.pendingFootprints());
        for (int k = 0; k < held.size(); k += 4) {
            state.terrain()
                    .restoreEdit(
                            Math.toIntExact(held.get(k)),
                            Math.toIntExact(held.get(k + 1)),
                            (short) (long) held.get(k + 2),
                            held.get(k + 3));
        }
        state.terrain().restorePendingRebuild(snapshot.pendingRebuild());
        if (snapshot.residency() != null) {
            state.terrain().restorePace(snapshot.residency().nav()); // the backlog as it stood, not rebuilt
        }
        state.paths().restore(snapshot.paths()); // after the pages, whose publication must not count as a change
        state.spatial().rebuild(state); // from the poses, as each tick's first rebuild does (spec M9 §1.6 row 24)
        if (missingSummaries > 0) {
            log.warn(
                    snapshot.tick(),
                    "{} of {} summary pages restored without matching summaries; marked unpublished",
                    missingSummaries,
                    summaryTotal);
        }
        if (missing > 0) {
            log.info(
                    snapshot.tick(),
                    "{} of {} terrain pages restored without their slices",
                    missing,
                    snapshot.pages().size());
        }
        if (snapshot.templateSetHash() != templates.hash()) {
            log.warn(
                    snapshot.tick(),
                    "restored with a different template set: saved {}, now {}",
                    Long.toHexString(snapshot.templateSetHash()),
                    Long.toHexString(templates.hash()));
        }
        return state;
    }

    /** A deposit's template by id in {@code templates}: its net index; a template the set lacks fails the restore. */
    private static int templateIndex(TemplateSet templates, String id) {
        UnitTemplate t = templates.byId(new TemplateId(id));
        if (t == null) {
            throw new IllegalArgumentException("a deposit's template " + id + " is not in the set");
        }
        return t.netIndex();
    }
}
