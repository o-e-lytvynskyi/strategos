package dev.strategos.core.sim.diplomacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.persist.DiplomacyCodec;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MATCH-11 (M14 T18): the relation matrix of an open match, beside locked and legacy states that have none. */
class DiplomacyRelationTest {
    private static final int ALLY = DiplomacyState.ALLY;
    private static final int NEUTRAL = DiplomacyState.NEUTRAL;
    private static final int ENEMY = DiplomacyState.ENEMY;
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);

    /** Four factions, teams {0, 0, 1, 2}, open. */
    private static DiplomacyState open() {
        return DiplomacyState.identity(4)
                .withTeam(F1, 0)
                .withTeam(new FactionSlot(2), 1)
                .withTeam(new FactionSlot(3), 2)
                .openRelations();
    }

    @Test
    void theMatrixStartsFromTheLobbyTeams() {
        DiplomacyState state = open();
        assertThat(state.hasRelations()).isTrue();
        assertThat(state.teamsLocked()).isFalse();
        assertThat(state.teamPlay()).isTrue();
        assertThat(state.isLegacyIdentity()).isFalse();
        assertThat(state.stance(0, 1)).isEqualTo(ALLY);
        assertThat(state.stance(1, 0)).isEqualTo(ALLY);
        assertThat(state.stance(0, 2)).isEqualTo(ENEMY);
        assertThat(state.stance(2, 3)).isEqualTo(ENEMY);
        assertThat(state.alliedFactions(0, 1)).isTrue();
        assertThat(state.hostile(0, 1)).isFalse();
        assertThat(state.hostile(0, 2)).isTrue();
        assertThat(state.hostile(3, 2)).isTrue();
        assertThat(state.alliedFactions(0, 0)).isTrue();
        assertThat(state.hostile(0, 0)).isFalse();
        assertThat(state.neutral(0, 2)).isFalse();
        assertThat(state.enemyMask(0)).isEqualTo(0b1100);
        assertThat(state.allyMask(0)).isEqualTo(0b0011);
    }

    @Test
    void aPairIsHostileWhenEitherSideSaysEnemyAlliedWhenBothSayAllyAndNeutralOtherwise() {
        int[] stances = {ALLY, NEUTRAL, ENEMY};
        for (int ab : stances) {
            for (int ba : stances) {
                DiplomacyState state = open().withStance(0, 3, ab).withStance(3, 0, ba);
                boolean hostile = ab == ENEMY || ba == ENEMY;
                boolean allied = ab == ALLY && ba == ALLY;
                String pair = ab + "/" + ba;
                assertThat(state.hostile(0, 3)).as(pair).isEqualTo(hostile);
                assertThat(state.hostile(3, 0)).as(pair).isEqualTo(hostile);
                assertThat(state.alliedFactions(0, 3)).as(pair).isEqualTo(allied);
                assertThat(state.alliedFactions(3, 0)).as(pair).isEqualTo(allied);
                assertThat(state.neutral(0, 3)).as(pair).isEqualTo(!hostile && !allied);
                assertThat((state.enemyMask(0) & 8) != 0).as(pair).isEqualTo(hostile);
                assertThat((state.allyMask(0) & 8) != 0).as(pair).isEqualTo(allied);
            }
        }
    }

    @Test
    void gaiaAndAbsentFactionsStayOutsideTheMatrixAsNotAllied() {
        DiplomacyState state = open();
        for (int outside : new int[] {4, 9, -1}) {
            assertThat(state.alliedFactions(0, outside)).isFalse();
            assertThat(state.hostile(0, outside)).isTrue();
            assertThat(state.hostile(outside, 0)).isTrue();
            assertThat(state.neutral(0, outside)).isFalse();
        }
        assertThatIllegalArgumentException().isThrownBy(() -> state.withStance(0, 4, NEUTRAL));
        assertThatIllegalArgumentException().isThrownBy(() -> state.withStance(0, 0, NEUTRAL));
        assertThatIllegalArgumentException().isThrownBy(() -> state.withStance(0, 1, 3));
    }

    @Test
    void lockedAndLegacyStatesHaveNoMatrixAndHostileIsTheirNotAllied() {
        DiplomacyState legacy = DiplomacyState.identity(3);
        DiplomacyState locked = DiplomacyState.identity(3).withTeam(F1, 0).lockTeams();
        for (DiplomacyState state : List.of(legacy, locked)) {
            assertThat(state.hasRelations()).isFalse();
            for (int a = -1; a <= 4; a++) {
                for (int b = -1; b <= 4; b++) {
                    assertThat(state.hostile(a, b)).as(a + "," + b).isEqualTo(!state.alliedFactions(a, b));
                    assertThat(state.neutral(a, b)).isFalse();
                }
            }
            assertThat(state.snapshot().relations()).isEmpty();
        }
        assertThat(legacy.teamPlay()).isFalse();
        assertThat(locked.teamPlay()).isTrue();
        assertThat(locked.enemyMask(0)).isEqualTo(0b100);
        assertThat(locked.allyMask(0)).isEqualTo(0b011);
        assertThatIllegalStateException().isThrownBy(() -> locked.openRelations());
        assertThatIllegalStateException().isThrownBy(() -> open().lockTeams());
        assertThatIllegalStateException().isThrownBy(() -> open().withTeam(F0, 3));
    }

    @Test
    void aGrantNeverSurvivesBetweenFactionsThatStoppedBeingMutualAllies() {
        DiplomacyState state = open().bind(P0, F0).bind(P1, F1).grant(P0, P1);
        assertThat(state.controls(P1, F0)).isTrue();
        assertThat(state.withStance(1, 0, NEUTRAL).controls(P1, F0)).isFalse();
        assertThat(state.withStance(0, 1, ENEMY).controls(P1, F0)).isFalse();
        assertThat(state.withStance(0, 1, ALLY)).isSameAs(state);
        assertThat(state.withStance(1, 0, NEUTRAL).withStance(1, 0, ALLY).controls(P1, F0))
                .as("the grant does not come back with the alliance")
                .isFalse();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> state.withStance(1, 0, NEUTRAL).grant(P0, P1));
    }

    @Test
    void theMatrixRoundTripsThroughItsSnapshotAndJson() {
        DiplomacyState state = open().bind(P0, F0).bind(P1, F1).grant(P0, P1).withStance(2, 3, NEUTRAL);
        assertThat(DiplomacyState.restore(state.snapshot())).isEqualTo(state);
        JsonElement json =
                DiplomacyCodec.STATE.encodeStart(JsonOps.INSTANCE, state).getOrThrow();
        assertThat(json.getAsJsonObject().getAsJsonArray("relations")).hasSize(16);
        assertThat(DiplomacyCodec.STATE.parse(JsonOps.INSTANCE, json).getOrThrow())
                .isEqualTo(state);
    }

    @Test
    void aLockedOrLegacyStateWritesNoRelationsField() {
        for (DiplomacyState state :
                List.of(DiplomacyState.identity(3), DiplomacyState.identity(3).lockTeams())) {
            JsonObject json = DiplomacyCodec.STATE
                    .encodeStart(JsonOps.INSTANCE, state)
                    .getOrThrow()
                    .getAsJsonObject();
            assertThat(json.has("relations")).isFalse();
            assertThat(DiplomacyCodec.STATE.parse(JsonOps.INSTANCE, json).getOrThrow())
                    .isEqualTo(state);
        }
    }

    @Test
    void aMalformedSavedMatrixIsRefused() {
        DiplomacyState.Snapshot good = open().snapshot();
        List<List<Integer>> bad = new ArrayList<>();
        bad.add(good.relations().subList(0, 15)); // short
        List<Integer> stance3 = new ArrayList<>(good.relations());
        stance3.set(1, 3);
        bad.add(stance3);
        List<Integer> diagonal = new ArrayList<>(good.relations());
        diagonal.set(5, NEUTRAL); // a faction's stance toward itself is always ALLY
        bad.add(diagonal);
        for (List<Integer> relations : bad) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> DiplomacyState.restore(new DiplomacyState.Snapshot(
                            good.teams(), good.bindings(), good.grants(), false, relations)));
        }
        assertThatIllegalArgumentException()
                .as("locked teams and a matrix exclude each other")
                .isThrownBy(() -> DiplomacyState.restore(new DiplomacyState.Snapshot(
                        good.teams(), good.bindings(), good.grants(), true, good.relations())));
        DiplomacyState withGrant = open().bind(P0, F0).bind(P1, F1).grant(P0, P1);
        List<Integer> split = new ArrayList<>(withGrant.snapshot().relations());
        split.set(1, ENEMY); // F0 declares war on F1, but the saved grant remains
        assertThatIllegalArgumentException()
                .as("a saved grant between non-allies")
                .isThrownBy(() -> DiplomacyState.restore(new DiplomacyState.Snapshot(
                        withGrant.snapshot().teams(),
                        withGrant.snapshot().bindings(),
                        withGrant.snapshot().grants(),
                        false,
                        split)));
        var json = DiplomacyCodec.STATE.encodeStart(JsonOps.INSTANCE, open()).getOrThrow();
        json.getAsJsonObject().getAsJsonArray("relations").set(2, new com.google.gson.JsonPrimitive(7));
        assertThat(DiplomacyCodec.STATE.parse(JsonOps.INSTANCE, json).result()).isEmpty();
    }

    @Test
    void lockedAndLegacyStatesHashExactlyAsBeforeAndAnOpenOneAddsItsMatrix() {
        DiplomacyState locked = DiplomacyState.identity(3).withTeam(F1, 0).lockTeams();
        assertThat(Hasher.finish(locked.mixHash(Hasher.start(7)))).isEqualTo(legacyFormula(locked, 7));
        DiplomacyState unlocked = new DiplomacyState(3).bind(P0, F0).withTeam(F1, 0);
        assertThat(Hasher.finish(unlocked.mixHash(Hasher.start(7)))).isEqualTo(legacyFormula(unlocked, 7));
        Hasher object = new Hasher(7);
        locked.hashInto(object);
        assertThat(object.finish()).isEqualTo(legacyObjectFormula(locked, 7));

        DiplomacyState open = DiplomacyState.identity(3).withTeam(F1, 0).openRelations();
        long openHash = Hasher.finish(open.mixHash(Hasher.start(7)));
        assertThat(openHash).isNotEqualTo(legacyFormula(open, 7));
        assertThat(openHash).isNotEqualTo(Hasher.finish(locked.mixHash(Hasher.start(7))));
        Hasher openObject = new Hasher(7);
        open.hashInto(openObject);
        assertThat(Hasher.finish(open.mixHash(Hasher.start(7)))).isEqualTo(openObject.finish());
        assertThat(Hasher.finish(open.withStance(0, 2, NEUTRAL).mixHash(Hasher.start(7))))
                .as("a stance is part of the hash")
                .isNotEqualTo(openHash);
    }

    /** The contribution before MATCH-11: factions, lock, teams, then each seat's binding and grants. */
    private static long legacyFormula(DiplomacyState state, long seed) {
        var saved = state.snapshot();
        long h = Hasher.start(seed);
        h = Hasher.mix(Hasher.mix(h, saved.teams().size()), saved.teamsLocked() ? 1 : 0);
        for (int team : saved.teams()) h = Hasher.mix(h, team);
        for (int p = 0; p <= FactionSlot.MAX; p++) {
            int binding = -1;
            int grants = 0;
            for (var b : saved.bindings())
                if (b.player().value() == p) binding = b.faction().value();
            for (var g : saved.grants())
                if (g.recipient().value() == p) grants |= 1 << g.faction().value();
            h = Hasher.mix(Hasher.mix(h, binding), grants);
        }
        return Hasher.finish(h);
    }

    private static long legacyObjectFormula(DiplomacyState state, long seed) {
        var saved = state.snapshot();
        Hasher h = new Hasher(seed);
        h.putInt(saved.teams().size()).putBoolean(saved.teamsLocked());
        for (int team : saved.teams()) h.putInt(team);
        for (int p = 0; p <= FactionSlot.MAX; p++) {
            int binding = -1;
            int grants = 0;
            for (var b : saved.bindings())
                if (b.player().value() == p) binding = b.faction().value();
            for (var g : saved.grants())
                if (g.recipient().value() == p) grants |= 1 << g.faction().value();
            h.putInt(binding).putInt(grants);
        }
        return h.finish();
    }
}
