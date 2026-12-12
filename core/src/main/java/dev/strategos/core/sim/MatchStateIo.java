package dev.strategos.core.sim;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.sim.civ.CivBonuses;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.DamageOrigins;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.List;
import java.util.Objects;

/** Initialization, snapshot/restore setup, and helper plumbing for {@link MatchState}. */
final class MatchStateIo {
    private MatchStateIo() {}

    static void init(MatchState state, int highWater) {
        ensureCapacity(state, highWater);
        CivBonuses.reapply(state); // the civilisations' bonuses, derived at the start as at every restore (CIV-01)
        NightFactor.reapply(state); // night's vision, derived like them (MATCH-16)
    }

    static void ensureCapacity(MatchState state, int size) {
        state.identity().ensureCapacity(size);
        state.motion().ensureCapacity(size);
        state.orders().ensureCapacity(size);
        state.ai().ensureCapacity(size);
        state.paths().ensureCapacity(size);
        state.health().ensureCapacity(size);
        state.carry().ensureCapacity(size);
        state.garrison().ensureCapacity(size);
        state.play().experience().ensureCapacity(size);
    }

    /** Discover the resource model once all terrain slices have arrived. */
    static void discoverNodes(MatchState state, byte[][] sliceBytes) {
        state.invalidateNodeIndex();
        MatchResourceDiscovery.discover(state, sliceBytes);
    }

    static Blueprint blueprintOf(MatchState state, int handle) {
        return Objects.requireNonNull(
                state.templates().blueprint(state.buildings().template(handle)),
                "a building template without a blueprint");
    }

    static String buildingMaterial(MatchState state, int owner, Blueprint blueprint, int block) {
        String stateName = blueprint.palette().get(blueprint.state(block));
        return owner == 0
                ? stateName
                : CivilisationArt.material(
                        state.presentation()
                                .style(state.buildings().faction(owner))
                                .civilisation(),
                        blueprint.id(),
                        stateName);
    }

    static int addNode(
            MatchState state,
            MaterialKind kind,
            int resource,
            int subtype,
            long perBlock,
            long amount,
            double anchorX,
            double anchorZ,
            int baseY,
            long[] blocks,
            int[] slots) {
        int id = state.nodes().add(kind, resource, subtype, perBlock, amount, anchorX, anchorZ, baseY, blocks, slots);
        state.invalidateNodeIndex();
        return id;
    }

    static void queueDamage(MatchState state, List<Damage> damage, Damage packet) {
        damage.add(DamageOrigins.captureQueued(state, packet));
    }

    static List<Damage> takeDamage(List<Damage> damage) {
        if (damage.isEmpty()) {
            return List.of();
        }
        List<Damage> taken = List.copyOf(damage);
        damage.clear();
        return taken;
    }

    static boolean canGather(MatchState state, int i, int resource, int subtype) {
        int faction = state.identity().faction(i);
        return state.gatherRates().gathers(state.stats(), i, resource, subtype)
                && state.civs().rules(faction).resource().uses(faction, resource)
                && !state.civs()
                        .rules(faction)
                        .mercenary()
                        .premium(state.config()
                                .rules()
                                .economy()
                                .resources()
                                .get(resource)
                                .id());
    }

    static void configurePresentation(MatchState state, PresentationSetup setup) {
        state.matchPlay().configurePresentation(state.tick(), state.config(), state.log(), setup);
    }

    static void restorePresentation(MatchState state, FactionPresentation saved) {
        state.matchPlay().restorePresentation(state.tick(), state.config(), saved);
    }

    static void configureDiplomacy(MatchState state, DiplomacySetup setup) {
        state.matchPlay().configureDiplomacy(state.tick(), state.config(), state.log(), state.play(), setup);
    }

    static void restoreDiplomacy(MatchState state, DiplomacyState saved) {
        state.matchPlay().restoreDiplomacy(state.config(), state.play(), saved);
    }

    /**
     * INGEST's template swap (DATA-03): the stats and the spatial index take the new set's values; refused, keeping the
     * set, when a live unit's template is missing from it or holds another net index there.
     */
    static void swapTemplates(MatchState state, TemplateSet set) {
        TemplateSwap.apply(state, set);
    }
}
