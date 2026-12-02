package dev.strategos.core.sim.ai;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.replicate.Visibility;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Cold, tick-scoped fog-fair knowledge, not an AI controller or reveal-map exception. No private enemy orders survive.
 * AFTER-M7: adapt delivered M6 AI-18 observations to diplomacy and viewer-authorized building memory at T10,
 * then issue ordinary validated scouting commands.
 */
@CoreApi
public final class ScoutKnowledge {
    /** Publicly observed target data only; UnitView.target and private orders are intentionally absent. */
    public record Target(int handle, FactionSlot faction, TemplateId template, Vec2d position) {
        public double x() {
            return position.x();
        }

        public double z() {
            return position.z();
        }
    }

    private final long observedAt;
    private final List<Target> targets;
    private final BuildingMemory buildings;
    private final List<Vec2d> unscoutedStarts;

    private ScoutKnowledge(
            long observedAt, List<Target> targets, BuildingMemory buildings, List<Vec2d> unscoutedStarts) {
        this.observedAt = observedAt;
        this.targets = List.copyOf(targets);
        this.buildings = buildings;
        this.unscoutedStarts = List.copyOf(unscoutedStarts);
    }

    /**
     * All inputs must describe this viewer at one authoritative tick. The scouted predicate reports observations
     * at the public start positions. No predicates or mutable lists are retained.
     */
    public static ScoutKnowledge capture(
            long tick,
            FactionSlot viewer,
            List<UnitView> candidates,
            Visibility visibility,
            Predicate<FactionSlot> enemy,
            BuildingMemory buildings,
            List<Vec2d> starts,
            Predicate<Vec2d> scouted) {
        if (tick < 0 || buildings.updatedAt() > tick) {
            throw new IllegalArgumentException("knowledge predates observed building memory");
        }
        List<Vec2d> unscoutedStarts = new ArrayList<>();
        for (Vec2d start : starts) {
            if (!Double.isFinite(start.x()) || !Double.isFinite(start.z())) {
                throw new IllegalArgumentException("nonfinite map start");
            }
            if (!scouted.test(start)) {
                unscoutedStarts.add(start);
            }
        }
        List<Target> observed = new ArrayList<>();
        for (UnitView unit : candidates) {
            if (!unit.faction().equals(viewer) && enemy.test(unit.faction()) && visibility.sees(viewer, unit)) {
                observed.add(new Target(unit.handle(), unit.faction(), unit.template(), new Vec2d(unit.x(), unit.z())));
            }
        }
        observed.sort((a, b) -> Integer.compareUnsigned(a.handle(), b.handle()));
        for (int i = 1; i < observed.size(); i++) {
            if (observed.get(i - 1).handle() == observed.get(i).handle()) {
                throw new IllegalArgumentException("duplicate observed unit handle");
            }
        }
        return new ScoutKnowledge(tick, observed, buildings, unscoutedStarts);
    }

    public long observedAt() {
        return observedAt;
    }

    /** Live targets must not carry over into a later think. Building memories never enter this list. */
    public List<Target> targets(long tick) {
        return tick == observedAt ? targets : List.of();
    }

    public BuildingMemory buildings() {
        return buildings;
    }

    /** Public starts still unscouted at capture time, in map order. */
    public List<Vec2d> unscoutedStarts() {
        return unscoutedStarts;
    }
}
