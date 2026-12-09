package dev.strategos.core.sim.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.testkit.SimHarness;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TERR-04's Gaia slot (M14 spec §2.8): points of a building handed to Gaia, the slot after the players'. A row carries
 * the slot only while Gaia holds points, so a match that never touches Gaia saves and hashes exactly as before, and one
 * that does keeps the old layout until its first point goes to Gaia.
 */
class CaptureStoreGaiaTest {
    static final long CENTRE = 2_000_000; // 2,000 points in thousandths

    /** A match's store, as {@code PlayState} builds it: two players and Gaia's slot, the third. */
    static CaptureStore match() {
        return new CaptureStore(2, 3);
    }

    /**
     * A store the way the match fills it: two buildings with an entry, one of them with a capturer's strength this
     * second. Handles chosen apart so that both rows sort by handle.
     */
    static CaptureStore populated() {
        CaptureStore store = match();
        store.open(5, 1, 800_000); // building 5: its owner 1 holds 800 points
        store.open(7, 0, CENTRE); // building 7: its owner 0 holds 2,000
        store.points(7)[1] = 500_000; // a capturer of 1 took 500 of them
        store.contribute(7, 1, 30_000); // its strength this second
        return store;
    }

    /**
     * The hash of {@code saved} by the algorithm of before TERR-04, over a row as wide as one of that time was: the
     * entries in handle order, a {@code mix} of the handle then of each of its player factions' points, then the
     * strength rows, a {@code mix} of {@code ~handle} then of each value. Copied from {@code CaptureStore.mix} at HEAD
     * and frozen, to pin it; a row's Gaia slot is read here only to check that it holds nothing.
     */
    static long legacyMix(List<Long> saved, int factions, long seed) {
        long h = Hasher.start(seed);
        int i = 0;
        while (i < saved.size()) {
            long kind = saved.get(i + 1);
            assertThat(kind).as("a row of before the slot").isIn(0L, 1L);
            h = Hasher.mix(h, kind == 1 ? ~saved.get(i) : saved.get(i));
            for (int f = 0; f < factions; f++) {
                h = Hasher.mix(h, saved.get(i + 2 + f));
            }
            i += 2 + factions;
        }
        return h;
    }

    @Test
    void aMatchThatNeverTouchesGaiaSavesAndHashesExactlyAsBeforeTheSlot() {
        CaptureStore store = populated();
        List<Long> saved = store.save();
        assertThat(saved)
                .as("[handle, kind, points × players]…, then strength's rows: the layout of before the slot")
                .containsExactly(
                        5L, 0L, 0L, 800_000L, // building 5: owner 1 holds all of it
                        7L, 0L, CENTRE, 500_000L, // building 7: its capturer has taken part
                        7L, 1L, 0L, 30_000L); // and its strength this second
        assertThat(legacyMix(saved, 2, 17L)).isEqualTo(store.mix(Hasher.start(17L)));
        assertThat(legacyMix(saved, 2, 0L)).isEqualTo(store.mix(Hasher.start(0L)));
    }

    @Test
    void aSaveOfTheOldLayoutRestoresAndSavesBackAsItCame() {
        List<Long> before = List.of(5L, 0L, 0L, 800_000L, 7L, 0L, CENTRE, 500_000L, 7L, 1L, 0L, 30_000L);
        CaptureStore back = match();
        back.restore(before);
        assertThat(back.points(7)).as("a row of the players only").containsExactly(CENTRE, 500_000);
        assertThat(back.save()).as("out again as it came in").isEqualTo(before);
        assertThat(back.mix(Hasher.start(17L))).as("and hashed as it was").isEqualTo(legacyMix(before, 2, 17L));
    }

    @Test
    void aRowCarriesGaiasSlotOnlyOnceGaiaHoldsPoints() {
        CaptureStore store = populated();
        assertThat(store.gaia()).as("the slot after the players'").isEqualTo(2);
        assertThat(store.points(5)).as("a row opened without Gaia").hasSize(2);

        store.addPoints(5, store.gaia(), 1_000, 1, 800_000);

        assertThat(store.points(5))
                .as("widened to take Gaia's, 1,000 of them its owner's")
                .containsExactly(0, 799_000, 1_000);
        assertThat(store.save())
                .as("kind 2 on the row that carries Gaia's value only")
                .containsExactly(5L, 2L, 0L, 799_000L, 1_000L, 7L, 0L, CENTRE, 500_000L, 7L, 1L, 0L, 30_000L);
        assertThat(store.mix(Hasher.start(17L)))
                .as("its hash is not the one without Gaia's points")
                .isNotEqualTo(legacyMix(
                        List.of(5L, 0L, 0L, 799_000L, 7L, 0L, CENTRE, 500_000L, 7L, 1L, 0L, 30_000L), 2, 17L));
    }

    @Test
    void aSaveWithGaiaRestoresItsSlotAndItsStrength() {
        CaptureStore store = populated();
        store.addPoints(7, store.gaia(), 100_000, 0, CENTRE);
        List<Long> saved = store.save();
        CaptureStore back = match();
        back.restore(saved);
        assertThat(back.save()).isEqualTo(saved);
        assertThat(back.points(7))
                .as("its owner 100,000 of its points the less, those Gaia's")
                .containsExactly(CENTRE - 100_000, 500_000, 100_000);
        assertThat(back.points(5)).as("a row of the players only").containsExactly(0, 800_000);
        long mix = store.mix(Hasher.start(17L)); // with the strength row in
        assertThat(back.mix(Hasher.start(17L))).as("and hashes as it stood").isEqualTo(mix);
        assertThat(back.takeStrength(7))
                .as("its own strength, not another entry's")
                .containsExactly(0, 30_000);
    }

    @Test
    void pointsForGaiaOnAFullyHeldBuildingOpenItWithItsOwnerHoldingTheTotal() {
        CaptureStore store = match();
        store.addPoints(4, store.gaia(), 500, 1, CENTRE);
        assertThat(store.points(4))
                .as("a decay of a held building: its owner at the total, Gaia with its share")
                .containsExactly(0, CENTRE - 500, 500);
        assertThat(store.save())
                .as("Gaia holds points: the row is wide")
                .containsExactly(4L, 2L, 0L, CENTRE - 500, 500L);
    }

    @Test
    void pointsForAMissingEntryGoToGaiaFromItsOwner() {
        CaptureStore store = match();
        store.addPoints(4, store.gaia(), CENTRE, 0, CENTRE);
        assertThat(store.points(4)).as("every point Gaia's, no player's").containsExactly(0, 0, CENTRE);
        store.addPoints(4, 1, 500, 0, CENTRE);
        assertThat(store.points(4))
                .as("an owner with nothing left hands a player nothing: points move, none are made")
                .containsExactly(0, 0, CENTRE);
        store.addPoints(5, 1, 500, 0, CENTRE);
        assertThat(store.points(5)).as("a player's come off the owner").containsExactly(CENTRE - 500, 500L);
        store.addPoints(5, store.gaia(), 2 * CENTRE, 0, CENTRE);
        assertThat(store.points(5)).as("Gaia gets at most what the owner holds").containsExactly(0, 500, CENTRE - 500);
        store.addPoints(5, 1, 0, 0, CENTRE);
        store.addPoints(5, 3, 500, 0, CENTRE);
        assertThat(store.points(5))
                .as("no slot past Gaia's, no gain without an amount")
                .containsExactly(0, 500, CENTRE - 500);
    }

    @Test
    void aRowThatLosesGaiasPointsSavesAndHashesAsBefore() {
        CaptureStore store = populated();
        store.addPoints(5, store.gaia(), 1_000, 1, 800_000);
        long[] row = store.points(5);
        row[1] += 1_000; // the owner's regeneration takes Gaia's points back (TERR-04's next slice)
        row[2] = 0;
        assertThat(store.save())
                .as("Gaia holds none: the row is of the players only, as before the slot")
                .containsExactly(5L, 0L, 0L, 800_000L, 7L, 0L, CENTRE, 500_000L, 7L, 1L, 0L, 30_000L);
        CaptureStore twin = populated();
        assertThat(store.mix(Hasher.start(17L)))
                .as("and hashed as the same row without a slot")
                .isEqualTo(twin.mix(Hasher.start(17L)));
    }

    @Test
    void rowsInEitherLayoutRestoreAllTheSame() {
        List<Long> rows = List.of(5L, 1L, 30_000L, 0L, 3L, 2L, 0L, 0L, 1_000L, 4L, 0L, 0L, 90_000L);
        CaptureStore back = match();
        back.restore(rows);
        assertThat(back.points(3)).containsExactly(0, 0, 1_000);
        assertThat(back.points(4)).as("a row of the players only").containsExactly(0, 90_000);
        assertThat(back.save())
                .as("out as it saves: the points' rows, each in its own layout, then strength's")
                .isEqualTo(List.of(3L, 2L, 0L, 0L, 1_000L, 4L, 0L, 0L, 90_000L, 5L, 1L, 30_000L, 0L));
    }

    @Test
    void aRowCutShortIsRefused() {
        CaptureStore store = match();
        assertThatThrownBy(() -> store.restore(List.of(7L, 0L, 1L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.restore(List.of(7L, CaptureStore.KIND_GAIA, 1L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.restore(List.of(7L, 0L, 0L, 1L, 8L)))
                .as("a players-only row of the wrong length")
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStoreOfPlayersAloneHasNoSlotForGaia() {
        CaptureStore plain = new CaptureStore(2);
        assertThat(plain.gaia()).as("its faction count is not a player").isEqualTo(2);
        assertThat(plain.open(9, 1, CENTRE))
                .as("a plain simulation as before TERR-04")
                .hasSize(2)
                .containsExactly(0, CENTRE);
        plain.addPoints(9, 2, 500, 1, CENTRE); // a plain store takes no Gaia's points (read as past its factions)
        assertThat(plain.points(9)).as("nothing past the players'").containsExactly(0, CENTRE);
    }

    @Test
    void aMatchesStoreHasGaiasSlotAfterItsPlayers() {
        SimHarness h = SimHarness.builder().size(64, 64).build();
        MatchState s = KernelAccess.state(h.core());
        assertThat(s.play().capture().factions()).as("the players").isEqualTo(s.gaia());
        assertThat(s.play().capture().gaia())
                .as("Gaia's slot past them, as MatchState.gaia() counts")
                .isEqualTo(s.gaia());
    }
}
