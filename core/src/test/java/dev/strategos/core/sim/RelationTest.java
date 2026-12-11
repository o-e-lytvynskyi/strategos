package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.AttackSpread;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.SetRelation;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.vision.VisionGrid;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * MATCH-11 (M14 T18), the relations of an open match in the real kernel: neutral is never fired on without war, a
 * declaration of war is one side's, coalitions are mutual allies, and locked or legacy matches keep their rules.
 */
class RelationTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final PlayerSlot P0 = new PlayerSlot(0);
    private static final PlayerSlot P1 = new PlayerSlot(1);
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);

    /** Two or three factions on their own teams, open or locked, on flat ground. */
    private static SimHarness match(int factions, boolean open) {
        SimHarness h = SimHarness.builder()
                .size(96, 64)
                .yBand(0, 31, 1)
                .factions(factions)
                .build();
        h.publishAll(VoxelFixtures.flat(96, 64, 32, 1));
        DiplomacyState authority = DiplomacyState.identity(factions);
        h.schedule(1, new DiplomacySetup((open ? authority.openRelations() : authority.lockTeams()).snapshot()));
        h.step();
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static CommandResult run(SimHarness h, PlayerSlot issuer, Command command) {
        h.submit(issuer, command);
        h.step();
        return h.results().getLast();
    }

    private static int infantry(SimHarness h, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, faction, new Vec2d(x, z), 1, 0));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static void relate(SimHarness h, int from, int to, int stance) {
        CommandResult result =
                run(h, new PlayerSlot(from), new SetRelation(new FactionSlot(from), new FactionSlot(to), stance));
        assertThat(result.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
    }

    private static boolean fought(SimHarness h, int from) {
        return h.events(UnitHurt.class).size() > from;
    }

    @Test
    void anOpenSetupBuildsTheMatrixFromTheLobbyTeamsAndLeavesTeamsUnlocked() {
        SimHarness h = SimHarness.builder().size(96, 64).factions(4).build();
        DiplomacyState lobby = DiplomacyState.identity(4)
                .withTeam(F1, 0)
                .withTeam(new FactionSlot(3), 2)
                .openRelations();
        h.schedule(1, new DiplomacySetup(lobby.snapshot()));
        h.step();
        DiplomacyState d = state(h).diplomacy();
        assertThat(d.teamsLocked()).isFalse();
        assertThat(d.hasRelations()).isTrue();
        assertThat(d.alliedFactions(0, 1)).isTrue();
        assertThat(d.hostile(0, 2)).isTrue();
        assertThat(d.hostile(1, 3)).isTrue();
        assertThat(d).isEqualTo(lobby);
        assertThat(h.queries().diplomacy().hostile(0, 2)).isTrue();
    }

    @Test
    void aNeutralUnitIsNeverAutoTargetedAndAWarDeclarationStartsTheFight() {
        SimHarness h = match(2, true);
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 33.5, 30.5);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        assertThat(state(h).diplomacy().neutral(0, 1)).isTrue();
        int hurt = h.events(UnitHurt.class).size();
        h.runTicks(400);
        assertThat(fought(h, hurt))
                .as("neither side takes the other up on its own")
                .isFalse();
        assertThat(state(h).entities().isAlive(a)).isTrue();
        assertThat(state(h).entities().isAlive(b)).isTrue();

        relate(h, 0, 1, DiplomacyState.ENEMY); // one side's declaration is enough
        assertThat(state(h).diplomacy().hostile(1, 0)).isTrue();
        h.runTicks(400);
        assertThat(fought(h, hurt)).as("the war is on").isTrue();
        h.assertInvariants();
    }

    @Test
    void anExplicitAttackOnANeutralIsRefusedForceOrNotUntilItsSideDeclaresWar() {
        SimHarness h = match(2, true);
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 38.5, 30.5);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        for (boolean force : new boolean[] {false, true}) {
            CommandResult refused = run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.REPLACE, force));
            assertThat(refused.outcome()).isEqualTo(CommandOutcome.REJECTED);
            assertThat(refused.firstReason()).isEqualTo(RejectReason.NOT_HOSTILE);
        }
        CommandResult spread = run(h, P0, new AttackSpread(UnitSet.of(a), b, QueueMode.REPLACE));
        assertThat(spread.firstReason()).isEqualTo(RejectReason.NOT_HOSTILE);
        assertThat(state(h).orders().size(Handle.index(a))).isZero();

        relate(h, 0, 1, DiplomacyState.ENEMY);
        CommandResult attack = run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.REPLACE, false));
        assertThat(attack.outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(state(h).orders().size(Handle.index(a))).isEqualTo(1);
    }

    @Test
    void aNeutralBuildingIsNeitherAttackedNorCapturedWithoutWar() {
        SimHarness h = match(2, true);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F1, 40, 30, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        int centre = handles[handles.length - 1];
        int a = infantry(h, F0, 30.5, 30.5);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        assertThat(run(h, P0, new Attack(UnitSet.of(a), centre, QueueMode.REPLACE, false))
                        .firstReason())
                .isEqualTo(RejectReason.NOT_HOSTILE);
        assertThat(run(h, P0, new dev.strategos.core.protocol.Capture(UnitSet.of(a), centre))
                        .firstReason())
                .isEqualTo(RejectReason.NOT_HOSTILE);
        relate(h, 0, 1, DiplomacyState.ENEMY);
        assertThat(run(h, P0, new dev.strategos.core.protocol.Capture(UnitSet.of(a), centre))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
    }

    @Test
    void aTownCentreDoesNotShootANeutralUntilWar() {
        SimHarness h = match(2, true);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F1, 40, 30, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        int centre = handles[handles.length - 1];
        infantry(h, F0, 54.5, 35.5);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        h.runTicks(200);
        assertThat(h.events(ShotFired.class).stream().filter(e -> e.shooter() == centre))
                .as("a neutral in range is never aimed at")
                .isEmpty();
        relate(h, 1, 0, DiplomacyState.ENEMY);
        h.runTicks(200);
        assertThat(h.events(ShotFired.class).stream().filter(e -> e.shooter() == centre))
                .as("war: the centre shoots")
                .isNotEmpty();
    }

    @Test
    void makingPeaceStopsTheFightersOrdersAndAnAllianceRefusesFriendlyFire() {
        SimHarness h = match(2, true);
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 32.5, 30.5);
        assertThat(run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.REPLACE, false))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(state(h).orders().size(Handle.index(a))).isEqualTo(1);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        assertThat(state(h).diplomacy().hostile(0, 1)).as("F1 still says ENEMY").isTrue();
        relate(h, 1, 0, DiplomacyState.ALLY);
        relate(h, 0, 1, DiplomacyState.ALLY);
        assertThat(state(h).diplomacy().alliedFactions(0, 1)).isTrue();
        assertThat(state(h).orders().size(Handle.index(a)))
                .as("the attack was stopped")
                .isZero();
        double before = state(h).health().damage(Handle.index(b));
        state(h).queueDamage(Damage.of(b, a, dev.strategos.core.sim.combat.DamageType.HACK, 10));
        h.step();
        assertThat(state(h).health().damage(Handle.index(b))).isEqualTo(before);
        assertThat(run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.REPLACE, true))
                        .firstReason())
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
    }

    private static final class Coalition {
        final SimHarness h;

        Coalition() {
            h = SimHarness.builder()
                    .size(96, 96)
                    .yBand(0, 31, 1)
                    .factions(4)
                    .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.CONQUEST, false, false, false)))
                    .build();
            h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
            DiplomacyState teams = DiplomacyState.identity(4)
                    .withTeam(F1, 0)
                    .withTeam(new FactionSlot(3), 2)
                    .openRelations();
            h.schedule(1, new DiplomacySetup(teams.snapshot()));
            for (int f = 0; f < 4; f++) {
                h.submit(
                        PlayerSlot.ADMIN,
                        new SpawnBuilding(CENTRE, new FactionSlot(f), 4 + (f % 2) * 56, 4 + (f / 2) * 56, 0));
            }
            h.runTicks(20);
            for (int f = 0; f < 4; f++) {
                h.spawn(new FactionSlot(f), new Vec2d(18 + (f % 2) * 56, 18 + (f / 2) * 56), 1, 0);
            }
            h.runTicks(20);
            assertThat(h.events(MatchEnded.class)).isEmpty();
        }

        void eliminate(int... factions) {
            MatchState s = state(h);
            for (int faction : factions) {
                for (int building : s.buildings().handles()) {
                    if (s.buildings().faction(building) == faction) {
                        s.queueDamage(Damage.lethal(building, Handle.NONE));
                    }
                }
                for (int i = 0; i < s.entities().highWater(); i++) {
                    if (s.entities().aliveAt(i) && s.identity().faction(i) == faction) {
                        s.queueDamage(Damage.lethal(s.entities().handleAt(i), Handle.NONE));
                    }
                }
            }
            h.runTicks(20);
        }
    }

    @Test
    void mutualAlliesStandingWinTogetherInAnOpenMatch() {
        Coalition c = new Coalition();
        c.eliminate(2, 3);
        assertThat(state(c.h).outcome().winners()).containsExactly(0, 1);
        assertThat(c.h.events(MatchEnded.class)).hasSize(1);
    }

    @Test
    void anAllyThatWentNeutralIsNoCoalitionPartner() {
        Coalition c = new Coalition();
        relate(c.h, 1, 0, DiplomacyState.NEUTRAL);
        c.eliminate(2, 3);
        assertThat(c.h.events(MatchEnded.class))
                .as("two standing sides that are not allied")
                .isEmpty();
        c.eliminate(1);
        assertThat(state(c.h).outcome().winners()).containsExactly(0);
    }

    @Test
    void setRelationIsRefusedWhileLockedOrLegacyAndForBadFactionsAndStrangers() {
        for (SimHarness h :
                List.of(match(3, false), SimHarness.builder().factions(3).build())) {
            CommandResult r = run(h, P0, new SetRelation(F0, F1, SetRelation.NEUTRAL));
            assertThat(r.outcome()).isEqualTo(CommandOutcome.REJECTED);
            assertThat(r.firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        }
        SimHarness h = match(3, true);
        DiplomacyState before = state(h).diplomacy();
        record Refusal(PlayerSlot issuer, SetRelation command, RejectReason reason) {}
        for (Refusal refusal : List.of(
                new Refusal(P0, new SetRelation(F0, F0, SetRelation.NEUTRAL), RejectReason.INVALID_ARGUMENT),
                new Refusal(
                        P0,
                        new SetRelation(F0, new FactionSlot(3), SetRelation.NEUTRAL),
                        RejectReason.INVALID_ARGUMENT), // Gaia
                new Refusal(
                        P0, new SetRelation(F0, new FactionSlot(9), SetRelation.ENEMY), RejectReason.INVALID_ARGUMENT),
                new Refusal(
                        P0, new SetRelation(new FactionSlot(9), F0, SetRelation.ENEMY), RejectReason.INVALID_ARGUMENT),
                new Refusal(P1, new SetRelation(F0, F1, SetRelation.ALLY), RejectReason.NOT_OWNER),
                new Refusal(new PlayerSlot(5), new SetRelation(F0, F1, SetRelation.ALLY), RejectReason.NOT_OWNER))) {
            CommandResult r = run(h, refusal.issuer(), refusal.command());
            assertThat(r.outcome()).as(refusal.toString()).isEqualTo(CommandOutcome.REJECTED);
            assertThat(r.firstReason()).as(refusal.toString()).isEqualTo(refusal.reason());
            assertThat(state(h).diplomacy()).isSameAs(before);
        }
        assertThat(h.events(Notice.class).stream().filter(n -> n.kind() == NoticeKind.RELATION))
                .isEmpty();
    }

    @Test
    void aDeclarationTakesEffectAtOnceTellsBothFactionsAndAnAdminMayMakeOne() {
        SimHarness h = match(3, true);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        assertThat(state(h).diplomacy().stance(0, 1)).isEqualTo(DiplomacyState.NEUTRAL);
        assertThat(state(h).diplomacy().stance(1, 0))
                .as("only the issuer's own stance")
                .isEqualTo(DiplomacyState.ENEMY);
        assertThat(h.events(Notice.class).stream().filter(n -> n.kind() == NoticeKind.RELATION))
                .extracting(n -> n.faction().value() + "=" + n.detail())
                .containsExactly("0=0:1:1", "1=0:1:1");
        assertThat(run(h, PlayerSlot.ADMIN, new SetRelation(F2, F0, SetRelation.ALLY))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(state(h).diplomacy().stance(2, 0)).isEqualTo(DiplomacyState.ALLY);
        int notices = h.events(Notice.class).size();
        assertThat(run(h, P0, new SetRelation(F0, F1, SetRelation.NEUTRAL)).outcome())
                .as("no change is accepted and silent")
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(h.events(Notice.class)).hasSize(notices);
    }

    @Test
    void aGrantBetweenFactionsThatStopBeingAlliesEndsWithTheAlliance() {
        SimHarness h = SimHarness.builder().size(96, 64).factions(2).build();
        DiplomacyState authority = DiplomacyState.identity(2).withTeam(F1, 0).openRelations();
        h.schedule(1, new DiplomacySetup(authority.snapshot()));
        h.step();
        assertThat(run(h, P0, new dev.strategos.core.protocol.SetControl(P1, true))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(h.queries().diplomacy().controls(P1, F0)).isTrue();
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        assertThat(h.queries().diplomacy().controls(P1, F0)).isFalse();
        assertThat(h.queries().diplomacy().controls(P0, F0)).isTrue();
    }

    @Test
    void alliesShareSightOnlyWhileTheyAreMutualAllies() {
        SimHarness h = SimHarness.builder().size(384, 384).factions(3).build();
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(3)
                        .withTeam(F1, 0)
                        .openRelations()
                        .snapshot()));
        h.spawn(F0, new Vec2d(36, 36), 1, 0);
        h.spawn(F1, new Vec2d(120, 120), 1, 0);
        var vision = Objects.requireNonNull(state(h).visionSystem());
        int cell = VisionGrid.cellOf(120);
        assertThat(vision.grid(0).count(cell, cell))
                .as("an ally's sight is shared")
                .isPositive();
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        h.step();
        assertThat(vision.grid(0).count(cell, cell)).as("a neutral's is not").isZero();
        assertThat(vision.grid(0).isExplored(cell, cell))
                .as("what was explored stays")
                .isTrue();
    }

    @Test
    void relationsSurviveSaveRestoreAndReplayAndAMalformedMatrixIsRefused() {
        SimHarness h = match(3, true);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 2, 0, DiplomacyState.ALLY);
        infantry(h, F0, 30.5, 30.5);
        infantry(h, F1, 33.5, 30.5);
        h.runTicks(60);
        JsonObject json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(decoded.diplomacy().hasRelations()).isTrue();
        SimHarness restored = SimHarness.restore(decoded, TemplateSet.builtin());
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        assertThat(restored.queries().diplomacy().neutral(0, 1)).isFalse(); // 1 still says ENEMY: hostile
        assertThat(restored.queries().diplomacy().hostile(0, 1)).isTrue();
        h.runTicks(40);
        restored.runTicks(40);
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        assertThat(h.replay().matches())
                .as("the journal, tag 13 and SET_RELATION included, replays")
                .isTrue();

        JsonObject broken = json.deepCopy();
        broken.getAsJsonObject("play")
                .getAsJsonObject("diplomacy")
                .getAsJsonArray("relations")
                .set(1, new com.google.gson.JsonPrimitive(9));
        assertThat(MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, broken), Migrations.production())
                        .result())
                .isEmpty();
    }

    @Test
    void aLockedMatchSavesWithoutRelationsAndKeepsAllItsRules() {
        SimHarness h = match(3, false);
        JsonObject json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        assertThat(json.getAsJsonObject("play").getAsJsonObject("diplomacy").has("relations"))
                .isFalse();
        assertThat(state(h).diplomacy().hasRelations()).isFalse();
        assertThat(state(h).diplomacy().neutral(0, 1)).isFalse();
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 38.5, 30.5);
        assertThat(run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.REPLACE, false))
                        .outcome())
                .as("a locked match's enemy is attacked as before")
                .isEqualTo(CommandOutcome.ACCEPTED);
        SimHarness legacy = SimHarness.builder().size(96, 64).factions(3).build();
        assertThat(state(legacy).diplomacy().isLegacyIdentity()).isTrue();
        assertThat(state(legacy).allies().hostile(0, 1)).isTrue();
        assertThat(state(legacy).allies().allied(0, 0)).isTrue();
    }

    private static SimHarness allies(int factions) {
        SimHarness h = SimHarness.builder()
                .size(96, 64)
                .yBand(0, 31, 1)
                .factions(factions)
                .build();
        h.publishAll(VoxelFixtures.flat(96, 64, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(factions)
                        .withTeam(F1, 0)
                        .openRelations()
                        .snapshot()));
        h.step();
        return h;
    }

    private static int centre(SimHarness h, FactionSlot owner, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, owner, x, z, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        return handles[handles.length - 1];
    }

    @Test
    void unitsGarrisonedInAFormerAlliesBuildingsAreReleasedAtOnceInBothDirectionsAndTheSaveRestores() {
        SimHarness h = allies(2);
        MatchState s = state(h);
        int centreOfOne = centre(h, F1, 40, 30);
        int centreOfZero = centre(h, F0, 10, 30);
        int[] doorOne = dev.strategos.core.sim.garrison.Garrisons.door(s, centreOfOne);
        int[] doorZero = dev.strategos.core.sim.garrison.Garrisons.door(s, centreOfZero);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.WORKER, F0, new Vec2d(doorOne[0] + 0.5, doorOne[1] + 6.5), 1, 0));
        int guest = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.WORKER, F1, new Vec2d(doorZero[0] + 0.5, doorZero[1] + 6.5), 1, 0));
        int other = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
        h.submit(P0, new dev.strategos.core.protocol.Garrison(UnitSet.of(guest), centreOfOne));
        h.submit(P1, new dev.strategos.core.protocol.Garrison(UnitSet.of(other), centreOfZero));
        assertThat(h.runUntil(
                        () -> s.garrison().count(centreOfOne) == 1
                                && s.garrison().count(centreOfZero) == 1,
                        900))
                .isTrue();

        relate(h, 1, 0, DiplomacyState.NEUTRAL);

        assertThat(s.garrison().count(centreOfOne)).as("the guest is out").isZero();
        assertThat(s.garrison().count(centreOfZero))
                .as("and so is the other, the other way")
                .isZero();
        assertThat(s.entities().isAlive(guest)).isTrue();
        assertThat(s.garrison().inside(Handle.index(guest))).isFalse();
        h.runTicks(20);
        h.assertInvariants();
        JsonObject json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        assertThat(SimHarness.restore(decoded, TemplateSet.builtin()).stateHash())
                .isEqualTo(h.stateHash());
    }

    @Test
    void aQueuedAttackBehindAMoveIsStoppedByTheCeasefireAndTheMoveStays() {
        SimHarness h = match(2, true);
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 38.5, 30.5);
        run(h, P0, Move.replace(UnitSet.of(a), new Vec2d(20.5, 30.5)));
        assertThat(run(h, P0, new Attack(UnitSet.of(a), b, QueueMode.QUEUE, false))
                        .outcome())
                .isEqualTo(CommandOutcome.ACCEPTED);
        MatchState s = state(h);
        int i = Handle.index(a);
        assertThat(s.orders().size(i)).isEqualTo(2);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        assertThat(s.orders().size(i)).isEqualTo(1);
        assertThat(s.orders().kind(i)).isEqualTo(dev.strategos.core.sim.order.OrderKind.MOVE);
    }

    @Test
    void anAttributedHitOnANeutralIsRefusedLikeOneOnAnAllyButAHostileOneLands() {
        SimHarness h = match(3, true);
        int a = infantry(h, F0, 30.5, 30.5);
        int b = infantry(h, F1, 60.5, 10.5);
        int c = infantry(h, F2, 10.5, 50.5);
        MatchState s = state(h);
        relate(h, 0, 1, DiplomacyState.NEUTRAL);
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        relate(h, 0, 2, DiplomacyState.ALLY);
        relate(h, 2, 0, DiplomacyState.ALLY);
        double neutral = s.health().damage(Handle.index(b));
        double ally = s.health().damage(Handle.index(c));
        s.queueDamage(Damage.of(b, a, dev.strategos.core.sim.combat.DamageType.HACK, 10));
        s.queueDamage(Damage.of(c, a, dev.strategos.core.sim.combat.DamageType.HACK, 10));
        h.step();
        assertThat(s.health().damage(Handle.index(b))).isEqualTo(neutral);
        assertThat(s.health().damage(Handle.index(c))).isEqualTo(ally);
        relate(h, 0, 1, DiplomacyState.ENEMY);
        s.queueDamage(Damage.of(b, a, dev.strategos.core.sim.combat.DamageType.HACK, 10));
        h.step();
        assertThat(s.health().damage(Handle.index(b))).isGreaterThan(neutral);
    }

    @Test
    void setRelationIsRefusedOnceTheMatchHasEnded() {
        Coalition c = new Coalition();
        c.eliminate(1, 2, 3);
        assertThat(state(c.h).outcome().ended()).isTrue();
        DiplomacyState before = state(c.h).diplomacy();
        CommandResult r = run(c.h, P0, new SetRelation(F0, F1, SetRelation.NEUTRAL));
        assertThat(r.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(state(c.h).diplomacy()).isSameAs(before);
    }

    @Test
    void aCoalitionIsPairwiseAlliedAndWinByHoldTakesTheLargestSetOfThem() {
        // A-B and A-C allied, B-C at war: not one coalition
        DiplomacyState d = DiplomacyState.identity(4).openRelations();
        for (int[] pair : new int[][] {{0, 1}, {0, 2}}) {
            d = d.withStance(pair[0], pair[1], DiplomacyState.ALLY).withStance(pair[1], pair[0], DiplomacyState.ALLY);
        }
        assertThat(d.pairwiseAllied(0b0111)).isFalse();
        assertThat(d.pairwiseAllied(0b0011)).isTrue();
        assertThat(d.pairwiseAllied(0b0101)).isTrue();
        assertThat(d.pairwiseAllied(0b0001)).isTrue();
        assertThat(d.largestCoalition(0, 0b1110)).as("lowest indices on a tie").isEqualTo(0b0010);
        d = d.withStance(1, 2, DiplomacyState.ALLY).withStance(2, 1, DiplomacyState.ALLY);
        assertThat(d.largestCoalition(0, 0b1110)).isEqualTo(0b0110);
        assertThat(d.largestCoalition(3, 0b0111))
                .as("nobody is the holder's ally")
                .isZero();
    }

    @Test
    void standingFactionsThatAreNotOnePairwiseAlliedSetDoNotEndTheMatch() {
        SimHarness h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .factions(4)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.CONQUEST, false, false, false)))
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        DiplomacyState d = DiplomacyState.identity(4)
                .withTeam(F1, 0)
                .withTeam(F2, 0)
                .withTeam(new FactionSlot(3), 3)
                .openRelations();
        d = d.withStance(1, 2, DiplomacyState.ENEMY); // A-B, A-C allied, B-C at war
        h.schedule(1, new DiplomacySetup(d.snapshot()));
        for (int f = 0; f < 4; f++) {
            h.submit(
                    PlayerSlot.ADMIN,
                    new SpawnBuilding(CENTRE, new FactionSlot(f), 4 + (f % 2) * 56, 4 + (f / 2) * 56, 0));
        }
        h.runTicks(40);
        for (int f = 0; f < 4; f++) h.spawn(new FactionSlot(f), new Vec2d(18 + (f % 2) * 56, 18 + (f / 2) * 56), 1, 0);
        h.runTicks(20);
        MatchState s = state(h);
        for (int faction : new int[] {3}) {
            for (int building : s.buildings().handles()) {
                if (s.buildings().faction(building) == faction) s.queueDamage(Damage.lethal(building, Handle.NONE));
            }
            for (int i = 0; i < s.entities().highWater(); i++) {
                if (s.entities().aliveAt(i) && s.identity().faction(i) == faction) {
                    s.queueDamage(Damage.lethal(s.entities().handleAt(i), Handle.NONE));
                }
            }
        }
        h.runTicks(20);
        assertThat(h.events(MatchEnded.class))
                .as("A, B and C stand, B and C at war")
                .isEmpty();
    }

    @Test
    void anAiReadsItsHostilityFromTheMatrixSoItFightsBackAtADeclaredEnemy() {
        SimHarness h = allies(3);
        relate(h, 2, 0, DiplomacyState.ENEMY); // faction 2 declares war on faction 0
        var ai = new dev.strategos.core.sim.ai.AiView(
                h.core().queries(),
                0,
                new dev.strategos.core.sim.ai.AiBudget(dev.strategos.core.sim.ai.AiBudget.CAP),
                (faction, wave) -> 0,
                dev.strategos.core.sim.replicate.BuildingMemory.empty(),
                false);
        assertThat(ai.hostileFaction(2))
                .as("faction 0's AI answers the declaration")
                .isTrue();
        assertThat(ai.hostileFaction(1)).isFalse();
        assertThat(ai.hasAlliedFaction()).isTrue();
        relate(h, 1, 0, DiplomacyState.NEUTRAL);
        var after = new dev.strategos.core.sim.ai.AiView(
                h.core().queries(),
                0,
                new dev.strategos.core.sim.ai.AiBudget(dev.strategos.core.sim.ai.AiBudget.CAP),
                (faction, wave) -> 0,
                dev.strategos.core.sim.replicate.BuildingMemory.empty(),
                false);
        assertThat(after.hostileFaction(1)).as("a neutral is no enemy").isFalse();
        assertThat(after.hasAlliedFaction()).as("and no ally").isFalse();
    }
}
