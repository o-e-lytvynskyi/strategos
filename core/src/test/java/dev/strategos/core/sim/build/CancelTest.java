package dev.strategos.core.sim.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CancelBuilding;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.PlaceWall;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * BLD-09.1 in L1: a cancelled foundation gives back its whole cost, a construction cancelled at x thousandths built
 * {@code cost × (1000 − x) ÷ 1000} rounded down, and a finished building is demolished, never cancelled; demolishing
 * gives nothing back and takes its housing.
 */
class CancelTest {
    static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    static final PlayerSlot P0 = new PlayerSlot(0);

    private static SimHarness match() {
        SimHarness h = SimHarness.builder()
                .size(64, 64)
                .yBand(0, 31, 1)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(64, 64, 32, 1));
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), new FactionSlot(0), 2, 2, 0));
        h.submit(PlayerSlot.ADMIN, new dev.strategos.core.protocol.Grant(new FactionSlot(0), "wood", 1_000));
        h.step();
        return h;
    }

    private static int house(MatchState s) {
        for (int handle : s.buildings().handles()) {
            if (s.templates().byIndex(s.buildings().template(handle)).id().equals(HOUSE)) {
                return handle;
            }
        }
        return 0;
    }

    private static CommandResult result(SimHarness h, String kind) {
        List<CommandResult> r = h.step().events().stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .filter(c -> c.kind().equals(kind))
                .toList();
        assertThat(r).hasSize(1);
        return r.get(0);
    }

    @Test
    void theRefundIsTheDocumentedShare() {
        assertThat(BuildingLife.refund(new long[] {80_000, 0, 1}, 0)).containsExactly(80_000, 0, 1);
        assertThat(BuildingLife.refund(new long[] {80_000, 0, 1}, 333)).containsExactly(53_360, 0, 0);
        assertThat(BuildingLife.refund(new long[] {80_000}, 1_000)).containsExactly(0);
        assertThat(BuildingLife.refund(new long[] {Long.MAX_VALUE}, 500)).containsExactly(Long.MAX_VALUE / 2);

        SimHarness h = match();
        MatchState s = KernelAccess.state(h.core());
        long before = s.treasury().stock(0, 1);
        h.submit(P0, new PlaceBuilding(HOUSE, 30, 30, 0, UnitSet.of(), QueueMode.REPLACE));
        h.step();
        assertThat(s.treasury().stock(0, 1)).as("paid").isEqualTo(before - 80_000);
        h.submit(P0, new CancelBuilding(house(s)));
        h.step();
        assertThat(house(s)).as("gone").isZero();
        assertThat(s.treasury().stock(0, 1)).as("a foundation: all of it back").isEqualTo(before);

        int[] workers = ConstructionTest.buildersOnSlots(h, 2);
        h.submit(P0, new PlaceBuilding(HOUSE, 30, 30, 0, UnitSet.of(workers), QueueMode.REPLACE));
        h.step();
        int site = house(s);
        for (int t = 0; t < 20_000 && s.buildings().progress(site) < 400; t++) {
            h.step();
        }
        long progress = s.buildings().progress(site);
        assertThat(progress).isBetween(400L, 999L);
        assertThat(h.core().snapshot().buildings().getLast().site().paidCost()).isEmpty();
        long paid = s.treasury().stock(0, 1);
        h.submit(P0, new CancelBuilding(site));
        h.step();
        assertThat(s.treasury().stock(0, 1) - paid)
                .as("cancelled at %d thousandths", progress)
                .isEqualTo(80_000 * (1_000 - progress) / 1_000);
    }

    @ParameterizedTest
    @CsvSource({"false,80", "true,14", "false,0", "false,10000000000000"})
    void uncommittedFoundationRefundsItsPaidPriceAfterReloadAndRestore(boolean wall, long openingPrice) {
        SimHarness h = match();
        MatchState state = KernelAccess.state(h.core());
        TemplateId template = wall ? new TemplateId("strategos:building/palisade") : HOUSE;
        if (openingPrice != (wall ? 14 : 80)) {
            h.schedule(h.tick() + 1, new ContentSwap(withPrice(template, openingPrice)));
            h.step();
            state.treasury().grant(0, 1, openingPrice * 1_000L);
        }
        long openingStock = state.treasury().stock(0, 1);
        Command place = wall
                ? new PlaceWall(template, 30, 30, 33, 30, List.of(), UnitSet.of())
                : new PlaceBuilding(template, 30, 30, 0, UnitSet.of(), QueueMode.REPLACE);
        h.submit(P0, place);
        assertThat(result(h, wall ? "strategos:place_wall" : "strategos:place_building")
                        .rejected())
                .isZero();
        assertThat(state.treasury().stock(0, 1)).isEqualTo(openingStock - openingPrice * 1_000L);
        int handle = state.buildings().handles()[1];
        assertThat(state.buildings().state(handle)).isEqualTo(BuildingStore.FOUNDATION);

        TemplateSet repriced = withPrice(template, 200);
        h.schedule(h.tick() + 1, new ContentSwap(repriced));
        h.step();
        assertThat(h.queries().templates().hash()).isEqualTo(repriced.hash());
        var snapshot = h.core().snapshot();
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, snapshot);
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        var segment = h.core().journal().segments().getLast();
        SimHarness restored = SimHarness.restore(decoded, repriced, segment::slice);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());

        MatchState resumed = KernelAccess.state(restored.core());
        BuildingLife.cancelFoundation(resumed, handle);
        assertThat(resumed.buildings().alive(handle)).isFalse();
        assertThat(resumed.treasury().stock(0, 1)).isEqualTo(openingStock);
        assertThat(restored.core().snapshot().buildings().getLast().site().paidCost())
                .isEmpty();

        encoded.getAsJsonObject()
                .getAsJsonArray("buildings")
                .get(1)
                .getAsJsonObject()
                .getAsJsonObject("site")
                .remove("paidCost");
        var older = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        SimHarness legacySave = SimHarness.restore(older, repriced, segment::slice);
        assertThat(legacySave.stateHash()).isNotEqualTo(h.stateHash());
        MatchState old = KernelAccess.state(legacySave.core());
        BuildingLife.cancelFoundation(old, handle);
        assertThat(old.treasury().refunded(0, 1)).isEqualTo(200_000);

        h.submit(P0, new CancelBuilding(handle));
        assertThat(result(h, "strategos:cancel_building").accepted()).isOne();
        assertThat(state.treasury().stock(0, 1)).isEqualTo(openingStock);
    }

    private static TemplateSet withPrice(TemplateId template, long price) {
        TemplateSet builtin = TemplateSet.builtin();
        var flats = builtin.all().stream()
                .map(unit -> {
                    var json = builtin.flattened(unit.id());
                    if (unit.id().equals(template)) {
                        json.getAsJsonObject("Cost")
                                .getAsJsonObject("resources")
                                .addProperty("wood", price);
                    }
                    return new TemplateCompiler.Flat(unit.id(), unit.netIndex(), json);
                })
                .toList();
        var compiled = TemplateCompiler.fromFlattened(
                flats,
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList());
        assertThat(compiled.ok()).isTrue();
        return compiled.set();
    }

    @Test
    void aFinishedBuildingIsDemolishedForNothing() {
        SimHarness h = match();
        MatchState s = KernelAccess.state(h.core());
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(0), 30, 30, 0));
        h.step();
        int house = house(s);
        int cap = s.populationCap(0);
        long wood = s.treasury().stock(0, 1);
        h.submit(P0, new CancelBuilding(house));
        assertThat(result(h, "strategos:cancel_building").firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        h.submit(new PlayerSlot(1), new Demolish(house));
        assertThat(result(h, "strategos:demolish").firstReason()).isEqualTo(RejectReason.NOT_OWNER);
        h.submit(P0, new Demolish(house));
        assertThat(result(h, "strategos:demolish").accepted()).isOne();
        assertThat(house(s)).as("gone").isZero();
        assertThat(s.populationCap(0)).as("its housing with it").isEqualTo(cap - 5);
        assertThat(s.treasury().stock(0, 1)).as("no refund").isEqualTo(wood);
        assertThat(s.buildings().handles()).as("the centre stands").hasSize(1);
        assertThat(BuildingStore.isBuilding(house)).isTrue();
    }
}
