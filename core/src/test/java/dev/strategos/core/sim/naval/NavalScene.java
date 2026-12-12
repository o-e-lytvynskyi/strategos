package dev.strategos.core.sim.naval;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Map;
import java.util.TreeMap;

/**
 * UNIT-08's tests' match: land with a lake {@code x 8..87, z 20..59} to its south, deep (four blocks) at {@code x 20..36, z 30..59}, split by a wall of land {@code x
 * 38..40, z 20..56} whose only way round is the channel at {@code z 57..59}, and an island {@code x 60..70, z 35..45}
 * east of the wall; a dock on the north shore west of the wall, and two factions.
 */
final class NavalScene {
    static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    static final TemplateId TRANSPORT = new TemplateId("strategos:unit/transport");
    static final TemplateId WARSHIP = new TemplateId("strategos:unit/warship");
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final int SIZE = 96;
    static final int FLOOR = 4;
    static final PlayerSlot P0 = new PlayerSlot(0);

    final VoxelWorld world = world();
    final SimHarness h;
    final MatchState s;
    int dock;

    NavalScene() {
        this(null);
    }

    /** As the plain match, with {@code victory} as its rule when not null. */
    NavalScene(Victory victory) {
        SimHarness.Builder builder = SimHarness.builder()
                .templates(TemplateSet.builtin())
                .size(SIZE, SIZE)
                .yBand(0, 12, 1);
        if (victory != null) {
            builder.rules(MatchRules.DEFAULTS.withPlay(
                    new PlayRules(victory, false, true, false, false, false, VictoryRules.DEFAULTS)));
        }
        h = builder.build();
        h.publishAll(world);
        h.step();
        s = KernelAccess.state(h.core());
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "wood", 5_000));
        h.submit(PlayerSlot.ADMIN, new Grant(new FactionSlot(0), "iron", 5_000));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 60, 70, 0));
        h.step();
        dock = building(10, 16);
    }

    private static VoxelWorld world() {
        VoxelWorld w = VoxelFixtures.flat(SIZE, SIZE, 12, FLOOR);
        for (int x = 8; x <= SIZE - 9; x++) {
            for (int z = 20; z <= 59; z++) {
                boolean wall = x >= 38 && x <= 40 && z <= 56;
                boolean island = x >= 60 && x <= 70 && z >= 35 && z <= 45;
                boolean deep = x >= 20 && x <= 36 && z >= 30;
                if (!wall && !island) {
                    w.fill(x, deep ? 0 : 2, z, x, 3, z, VoxelFixtures.WATER);
                }
            }
        }
        return w;
    }

    /** A finished dock of faction 0 turned so its water side faces south. */
    int building(int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(DOCK, new FactionSlot(0), x, z, 2));
        h.step();
        int[] handles = s.buildings().handles();
        return handles[handles.length - 1];
    }

    /** Trains {@code template} at the dock; its unit handle. */
    int train(TemplateId template) {
        h.submit(P0, new Train(dock, template));
        for (int t = 0; t < 1_200; t++) {
            for (var e : h.step().events()) {
                if (e instanceof UnitCreated c
                        && s.templates().byIndex(c.templateIndex()).id().equals(template)) {
                    return c.handle();
                }
            }
        }
        throw new AssertionError("no " + template + " was trained");
    }

    /** {@code count} units of {@code template} of {@code faction} near ({@code x}, {@code z}); their handles. */
    int[] units(TemplateId template, int faction, double x, double z, int count) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, new FactionSlot(faction), new Vec2d(x, z), count, 1.5));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
    }

    double x(int unit) {
        return s.motion().x(Handle.index(unit));
    }

    double z(int unit) {
        return s.motion().z(Handle.index(unit));
    }

    /** The match saved, run through its JSON codec, and restored beside the live one. */
    SimHarness restored() {
        MatchSnapshot raw = h.core().snapshot();
        JsonElement json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, raw);
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new TreeMap<>();
        Map<MobilityClass, Map<Integer, PageSummary>> summaries = new TreeMap<>();
        for (MobilityClass m : MobilityClass.values()) {
            summaries.put(m, new TreeMap<>());
        }
        MatchQueries q = h.queries();
        for (int p = 0; p < (SIZE / 16) * (SIZE / 16); p++) {
            if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                slices.put(q.pageSliceHash(p), q.pageSlice(p));
            }
        }
        return SimHarness.restore(
                decoded,
                s.templates(),
                slices::get,
                (page, mobility) -> summaries.get(mobility).get(page));
    }
}
