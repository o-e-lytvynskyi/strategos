package dev.strategos.core.sim.naval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.garrison.Garrisons;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0035's pins for the garrison rows a unit holder adds: a store holding buildings' occupants only hashes as it
 * always did (a literal hash), a transport's rows are kept apart, and a restore refuses a row that names no live
 * transport that admits the unit, or one the bell called in.
 */
class GarrisonCarrierRowsTest {
    private static final int BUILDING = Handle.of(BuildingStore.BASE + 2, 1);
    private static final int HULL = Handle.of(7, 1);
    /** The hash of a store holding units 1 and 2 in {@link #BUILDING}, computed once before the garrison held units. */
    private static final long LEGACY_HASH = 2757136511791751931L;

    private static int unit(int index) {
        return Handle.of(index, 1);
    }

    @Test
    void aStoreOfBuildingsOccupantsOnlyHashesAsTheGarrisonAlwaysDid() {
        GarrisonStore store = new GarrisonStore();
        store.add(1, unit(1), BUILDING);
        store.add(2, unit(2), BUILDING);

        assertThat(store.mix(0L)).isEqualTo(LEGACY_HASH);
        assertThat(store.anyCarried()).isFalse();
        assertThat(store.holders()).containsExactly(BUILDING);
        assertThat(store.carriers()).isEmpty();
        assertThat(store.save())
                .containsExactly(
                        new GarrisonStore.Saved(unit(1), BUILDING), new GarrisonStore.Saved(unit(2), BUILDING));
    }

    @Test
    void aUnitHoldersRowsAreItsOwnAndLeaveTheBuildingsViewAsItWas() {
        GarrisonStore store = new GarrisonStore();
        store.add(1, unit(1), BUILDING);
        long buildings = store.mix(0L);
        store.add(3, unit(3), HULL);
        store.add(4, unit(4), HULL);

        assertThat(store.anyCarried()).isTrue();
        assertThat(store.carried(3)).isTrue();
        assertThat(store.carried(1)).as("a garrisoned unit is not carried").isFalse();
        assertThat(store.holders()).containsExactly(BUILDING);
        assertThat(store.carriers()).containsExactly(HULL);
        assertThat(store.occupants(HULL)).containsExactly(unit(3), unit(4));
        assertThat(store.occupantAt(HULL, 1)).isEqualTo(unit(4));
        assertThat(store.mix(0L)).as("the rows are hashed").isNotEqualTo(buildings);

        GarrisonStore again = new GarrisonStore();
        again.restore(store.save(), Handle::index);
        assertThat(again.mix(0L)).as("saved and restored, the same hash").isEqualTo(store.mix(0L));

        store.remove(3);
        store.remove(4);
        assertThat(store.anyCarried()).isFalse();
        assertThat(store.mix(0L)).as("none left aboard: as before").isEqualTo(buildings);
    }

    @Test
    void aRestoredRowMustNameALiveTransportOfTheUnitsOwnFactionThatAdmitsItWithRoom() {
        Crossing c = new Crossing();
        c.load();
        int soldier = c.n.units(TemplateSet.INFANTRY, 0, 28, 14, 1)[0];
        int foe = c.n.units(TemplateSet.INFANTRY, 1, 60, 12, 1)[0];
        assertThat(c.n.s.entities().isAlive(soldier)).isTrue();
        int ship = c.n.train(NavalScene.TRANSPORT);

        assertThatThrownBy(() -> Carriers.checkRestored(c.n.s, soldier, foe, "row"))
                .as("a soldier is no transport")
                .hasMessageContaining("no live transport");
        assertThatThrownBy(() -> Carriers.checkRestored(c.n.s, soldier, c.transport, "row"))
                .as("it is full")
                .hasMessageContaining("capacity");
        assertThatThrownBy(() -> Carriers.checkRestored(c.n.s, foe, c.transport, "row"))
                .as("another faction's unit")
                .hasMessageContaining("another faction");
        assertThatThrownBy(() -> Carriers.checkRestored(c.n.s, ship, c.transport, "row"))
                .as("a ship does not board")
                .hasMessageContaining("does not admit");
        assertThatThrownBy(() -> Carriers.checkRestored(c.n.s, soldier, Handle.of(Handle.index(c.transport), 9), "row"))
                .as("a stale handle")
                .hasMessageContaining("no live transport");
    }

    @Test
    void theRestoreOfARowRefusesABellCallAndADeadHullAndTakesAGoodRow() {
        Crossing c = new Crossing();
        c.load();
        int unit = c.soldiers[0];
        int i = Handle.index(unit);
        c.n.s.garrison().remove(i); // out of the store, still in the GARRISONED state: a row to put back
        int stale = Handle.of(Handle.index(c.transport), Handle.generation(c.transport) + 3);

        assertThatThrownBy(() -> Garrisons.restore(c.n.s, List.of(new GarrisonStore.Saved(unit, c.transport, true))))
                .hasMessageContaining("bell");
        assertThatThrownBy(() -> Garrisons.restore(c.n.s, List.of(new GarrisonStore.Saved(unit, stale))))
                .hasMessageContaining("no live transport");
        assertThat(c.n.s.garrison().inside(i))
                .as("a refused row leaves nothing behind")
                .isFalse();
        assertThatCode(() -> Garrisons.restore(c.n.s, List.of(new GarrisonStore.Saved(unit, c.transport))))
                .doesNotThrowAnyException();
        assertThat(c.n.s.garrison().buildingOf(i)).isEqualTo(c.transport);
    }

    /** A transport at the dock and ten soldiers aboard it. */
    private static final class Crossing {
        final NavalScene n = new NavalScene();
        final int transport = n.train(NavalScene.TRANSPORT);
        final int[] soldiers = n.units(TemplateSet.INFANTRY, 0, 28, 12, 10);

        void load() {
            n.h.submit(NavalScene.P0, new Load(UnitSet.of(soldiers), transport));
            n.h.step();
            assertThat(n.h.runUntil(() -> n.s.garrison().count(transport) == 10, 3_000))
                    .isTrue();
        }
    }
}
