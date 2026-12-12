package dev.strategos.core.sim.ai;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.board.Blackboard;
import dev.strategos.core.sim.ai.board.JobCursor;
import dev.strategos.core.sim.ai.board.Request;
import dev.strategos.core.sim.ai.board.Treasury;
import dev.strategos.core.sim.ai.board.TreasuryMode;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.civ.AiHint;
import dev.strategos.core.sim.econ.NodeView;
import dev.strategos.core.sim.nav.MaterialKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The placement mechanics the managers that put buildings up share (M11 T8): the scripted or searched site, the crew,
 * the treasury's spend and the depth path's permission. It is a helper over one player's script, memory and board, not
 * a manager: Build and Headquarters each hold one, so neither calls the other.
 */
public final class Placement {
    private final StrategyScript script;
    private final AiMemory memory;
    private final Blackboard board;

    public Placement(StrategyScript script, AiMemory memory, Blackboard board) {
        this.script = script;
        this.memory = memory;
        this.board = board;
    }

    /**
     * AI-09 (T25b), the depth path's late game: whether {@code building} may be placed while a phase is saved for. It may
     * not take a resource the phase still lacks, unless it is a Town-class building (what City asks for); outside the
     * late game, or with no phase saved, it always may.
     */
    public boolean permitted(AiView view, TemplateId building) {
        return permitted(view, building, null);
    }

    /** As above; a dropsite by a node of {@code resource} is also free when the phase lacks that resource (it unlocks it). */
    public boolean permitted(AiView view, TemplateId building, @Nullable String resource) {
        if (!script.depth().late(view.tick()) || view.is(building, "Town")) {
            return true;
        }
        Treasury treasury = board.treasury();
        long[] saved = treasury.phase();
        return saved == null
                || (resource != null && treasury.phaseLacks(resource))
                || treasury.fits(board.price(building), TreasuryMode.STRICT, saved);
    }

    /** Whether a search of {@code kind} holds its cursor: it did not finish this think. */
    public boolean searching(int kind) {
        for (JobCursor c : board.state().jobs()) {
            if (c.kind() == kind) {
                return true;
            }
        }
        return false;
    }

    public void place(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            int kind,
            TemplateId template,
            String near,
            Request request) {
        double[] want = want(view, base, near);
        placeAt(view, budget, sink, base, kind, template, want[0], want[1], false, request);
    }

    /** Places {@code template} by (wantX, wantZ); whether a placement went out. */
    public boolean placeAt(
            AiView view,
            AiBudget budget,
            CommandSink sink,
            Base base,
            int kind,
            TemplateId template,
            double wantX,
            double wantZ,
            boolean remote,
            Request request) {
        UnitTemplate t = view.templates().byId(template);
        Blueprint bp = t == null ? null : view.templates().blueprint(t.netIndex());
        if (bp == null) {
            return false;
        }
        if (script.sites().isEmpty()) { // no scripted sites: the player finds its own (AI-02)
            AiJob.Step found = AiJob.drive(
                    board.state(),
                    SiteJob.site(kind, base, template, wantX, wantZ, memory.get(Slots.LAST_SITE) - 1, remote),
                    view,
                    budget);
            if (!found.done()) {
                return false; // still searching: the next think takes the search up, no wait between
            }
            memory.set(Slots.PLACED, view.tick() + 1);
            if (!found.found()) {
                return false; // nothing within reach now; the wait, then a look again
            }
            int[] at = {found.x(), found.z()};
            Footprint f = Footprint.of(bp, at[0], at[1], 0);
            UnitSet crew = board.crew(f.anchorX() + f.spanX() / 2.0, f.anchorZ() + f.spanZ() / 2.0, 2);
            if (crew == null) {
                return false;
            }
            memory.set(Slots.LAST_SITE, SiteFinder.pack(at[0], at[1]) + 1);
            budget.spend(20);
            board.treasury().ask(request);
            sink.send(new PlaceBuilding(template, at[0], at[1], 0, crew, QueueMode.REPLACE));
            return true;
        }
        int k = (int) (memory.get(Slots.SITE) % script.sites().size());
        List<Integer> offset = script.sites().get(k);
        Footprint probe = Footprint.of(bp, 0, 0, 0);
        double sx = base.x() + base.mirror() * offset.get(0);
        double sz = base.z() + base.mirror() * offset.get(1);
        int x = (int) Math.floor(sx) - probe.spanX() / 2;
        int z = (int) Math.floor(sz) - probe.spanZ() / 2;
        UnitSet crew = board.crew(sx, sz, 2);
        if (crew == null) {
            return false;
        }
        memory.set(Slots.SITE, memory.get(Slots.SITE) + 1);
        memory.set(Slots.PLACED, view.tick() + 1);
        if (!view.needs(AiHint.NEEDS_BUILDERS) && !footprintVisible(view, bp, x, z, 0)) {
            return false;
        }
        if ("TERRITORY".equals(view.placementRefusal(template, x, z))) {
            return false; // AI-08: a scripted site off its land is skipped, not sent to be refused
        }
        budget.spend(20);
        board.treasury().ask(request);
        sink.send(new PlaceBuilding(template, x, z, 0, crew, QueueMode.REPLACE));
        return true;
    }

    /** Whether live sight covers every occupied column, using the same quarter turns as {@link Footprint}. */
    public static boolean footprintVisible(AiView view, Blueprint bp, int x, int z, int rotation) {
        for (int cx = 0; cx < bp.sizeX(); cx++) {
            for (int cz = 0; cz < bp.sizeZ(); cz++) {
                if (!bp.covers(cx, cz)) {
                    continue;
                }
                boolean visible = switch (rotation) {
                    case 0 -> view.positivelySees(x + cx, z + cz);
                    case 1 -> view.positivelySees(x + bp.sizeZ() - 1 - cz, z + cx);
                    case 2 -> view.positivelySees(x + bp.sizeX() - 1 - cx, z + bp.sizeZ() - 1 - cz);
                    case 3 -> view.positivelySees(x + cz, z + bp.sizeX() - 1 - cx);
                    default -> throw new IllegalArgumentException("rotation outside 0..3");
                };
                if (!visible) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Where a step wants its building (AI-02): by the nearest live node of resource {@code near} to the centre, or by
     * the nearest own building of template {@code near}; by the centre itself otherwise.
     */
    public static double[] want(AiView view, Base base, String near) {
        if (near.isEmpty()) {
            return new double[] {base.x(), base.z()};
        }
        double best = Double.POSITIVE_INFINITY;
        double[] out = {base.x(), base.z()};
        for (NodeView n : view.nodes()) {
            if (n.resource().equals(near)
                    && n.amount() > 0
                    && n.kind() != MaterialKind.CROP
                    && n.kind() != MaterialKind.FISH) {
                double d = DetMath.length(n.anchorX() - base.x(), n.anchorZ() - base.z());
                if (d < best) {
                    best = d;
                    out = new double[] {n.anchorX(), n.anchorZ()};
                }
            }
        }
        for (BuildingView b : view.buildings()) {
            if (b.template().value().equals(near)) {
                Footprint f = b.footprint();
                double x = f.anchorX() + f.spanX() / 2.0;
                double z = f.anchorZ() + f.spanZ() / 2.0;
                double d = DetMath.length(x - base.x(), z - base.z());
                if (d < best) {
                    best = d;
                    out = new double[] {x, z};
                }
            }
        }
        return out;
    }

    public static int count(AiView view, TemplateId template) {
        int n = 0;
        for (BuildingView b : view.buildings()) {
            if (b.template().equals(template)) {
                n++;
            }
        }
        return n;
    }

    /** Whether one of {@code template} is still being built. */
    public static boolean building(AiView view, TemplateId template) {
        for (BuildingView b : view.buildings()) {
            if (b.template().equals(template) && b.state() != 2) {
                return true;
            }
        }
        return false;
    }
}
