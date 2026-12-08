package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.AiView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.List;

/** What the treasury reads of the world: the tick, the resources in order, the stock and what a standing item costs. */
public interface TreasuryMarket {
    long tick();

    List<String> resources();

    /** Its stock of resource number {@code r}, in thousandths. */
    long stock(int r);

    /** The cost per resource of a standing request's {@code item}, as category {@code category} reads it. */
    long[] cost(int category, String item);

    /** What the sim charges for sowing a field again, in thousandths of wood (the production manager's price too). */
    long RESEED_WOOD = 40_000;

    /**
     * A field with this much or less left (thousandths) is reaped empty within the tick: five gatherers take about 700
     * a tick (TreasuryInvariantTest seed 59), and the sim sows it again in that same tick, after the think.
     */
    long LAST_HARVEST = 1_000;

    /**
     * The market a view makes. Its stock is the view's less what the sim itself will spend before this think's commands
     * apply: a field reaped empty is sown again by the sim's auto-reseed in the tick of the think, when an own farmstead
     * has it on, and pays {@link #RESEED_WOOD} untracked. The treasury must not grant that wood.
     */
    static TreasuryMarket of(AiView view) {
        List<String> resources = view.resources();
        long reseeding = autoReseeds(view) * RESEED_WOOD;
        return new TreasuryMarket() {
            @Override
            public long tick() {
                return view.tick();
            }

            @Override
            public List<String> resources() {
                return resources;
            }

            @Override
            public long stock(int r) {
                String id = resources.get(r);
                long stock = view.stock(id);
                return id.equals("wood") ? Math.max(0, stock - reseeding) : stock;
            }

            @Override
            public long[] cost(int category, String item) {
                long[] cost = new long[resources.size()];
                if (category == Treasury.PHASE && view.needs(dev.strategos.core.sim.civ.AiHint.LANDMARK_PHASE)) {
                    var next = view.nextLandmark();
                    for (int r = 0; next != null && next.tech().value().equals(item) && r < cost.length; r++) {
                        cost[r] = view.cost(next.building(), resources.get(r));
                    }
                } else if (TreasuryTerms.tech(category)) {
                    TechDef tech = view.templates().tech(new TechId(item));
                    for (int r = 0; tech != null && r < cost.length; r++) {
                        cost[r] = view.cost(tech, resources.get(r));
                    }
                } else if (view.templates().byId(new TemplateId(item)) != null) {
                    for (int r = 0; r < cost.length; r++) {
                        cost[r] = view.cost(new TemplateId(item), resources.get(r));
                    }
                }
                return cost;
            }
        };
    }

    /**
     * How many own fields the sim will sow again this tick: not ripening, and either empty or on its last harvest with a
     * gatherer working it (an idle near-empty field is not reaped), and within the reseeding reach of a finished own
     * building with its toggle on ({@code Reseeder/reach}, the sim's own rule: {@code Fields.autoReseed}).
     */
    private static long autoReseeds(AiView view) {
        ValuePath reach = view.templates().valuePaths().byPath("Reseeder/reach");
        if (reach == null) {
            return 0;
        }
        List<double[]> sowers = new ArrayList<>(); // middle x, middle z, reach
        for (BuildingView b : view.buildings()) {
            UnitTemplate t = b.state() == BuildingStore.COMPLETE && b.autoReseed()
                    ? view.templates().byId(b.template())
                    : null;
            double r = t == null ? 0 : view.templates().value(t.netIndex(), reach.id());
            if (r > 0) {
                Footprint f = b.footprint();
                sowers.add(new double[] {f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0, r});
            }
        }
        if (sowers.isEmpty()) {
            return 0;
        }
        long reseeding = 0;
        List<UnitView> own = null;
        for (BuildingView b : view.buildings()) {
            if (b.state() != BuildingStore.COMPLETE
                    || !view.is(b.template(), "Field")
                    || b.fieldAmount() > LAST_HARVEST
                    || b.fieldRipening() != 0
                    || !sown(sowers, b.footprint())) {
                continue;
            }
            if (b.fieldAmount() > 0) { // on its last harvest: only a gatherer at work empties it within the tick
                own = own == null ? view.units() : own;
                reseeding += worked(own, b.footprint()) ? 1 : 0;
            } else {
                reseeding++;
            }
        }
        return reseeding;
    }

    private static boolean sown(List<double[]> sowers, Footprint f) {
        for (double[] s : sowers) {
            if (DetMath.length(f.anchorX() + f.spanX() / 2.0 - s[0], f.anchorZ() + f.spanZ() / 2.0 - s[1]) <= s[2]) {
                return true;
            }
        }
        return false;
    }

    /** Whether one of the units {@code own} gathers on the field {@code f} (at work within a block of its cells). */
    private static boolean worked(List<UnitView> own, Footprint f) {
        for (UnitView u : own) {
            if (u.state() == UnitState.GATHERING
                    && u.x() >= f.anchorX() - 1
                    && u.x() <= f.anchorX() + f.spanX() + 1
                    && u.z() >= f.anchorZ() - 1
                    && u.z() <= f.anchorZ() + f.spanZ() + 1) {
                return true;
            }
        }
        return false;
    }
}
