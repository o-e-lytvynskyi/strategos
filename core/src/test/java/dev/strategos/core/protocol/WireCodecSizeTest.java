package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.AbilityId;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CommandEnvelope;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * NET-01.2 for the commands and the payload records, CORE-11 for the journal's envelopes: exact sizes, round trips,
 * bounds and each payload within its cap (spec section 2.7).
 */
class WireCodecSizeTest {
    private static final WireCodec<Command> COMMANDS = CommandKinds.DEFAULT.wireCodec();

    @Test
    void encodesToTheExactSizesOfTheFormat() {
        Move one = Move.replace(UnitSet.of(5), new Vec2d(1, 2));
        assertThat(size(Move.WIRE, one))
                .as("count, handle, two doubles, mode, formation")
                .isEqualTo(20);

        int[] run = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(run, i -> i + 1);
        assertThat(size(Move.WIRE, Move.replace(UnitSet.of(run), new Vec2d(1, 2))))
                .as("300 consecutive handles: a 2-byte count, then one byte each")
                .isEqualTo(320);
        assertThat(size(Stop.WIRE, new Stop(UnitSet.of(5)))).isEqualTo(2);
        assertThat(size(
                        SpawnUnits.WIRE,
                        new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(0), new Vec2d(16, 16), 2, 4.0)))
                .as("a 27-byte id with its length, faction, centre, count, spread")
                .isEqualTo(54);
        assertThat(size(CommandEnvelope.WIRE, new CommandEnvelope(PlayerSlot.ADMIN, 1, 0, one)))
                .as("issuer, sequence, tick, two-byte wire id and the move")
                .isEqualTo(25);
    }

    @Test
    void theLargestCommandsStayWithinTheirBound() {
        int[] spread = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(spread, i -> Integer.MIN_VALUE + i * 14_000_000);
        Move widest = new Move(UnitSet.of(spread), new Vec2d(-1e300, 1e300), QueueMode.PUSH_FRONT, Integer.MIN_VALUE);
        assertThat(size(Move.WIRE, widest)).isLessThanOrEqualTo(Move.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
        int widestKind = CommandKinds.DEFAULT.all().stream()
                .mapToInt(k -> k.wire().maxSize())
                .max()
                .orElseThrow();
        assertThat(COMMANDS.maxSize()).isEqualTo(2 + widestKind);
        assertThat(widestKind)
                .as("SetAi (admin only, once a match, never in a player's batch) is the widest kind by far: its script")
                .isEqualTo(SetAi.WIRE.maxSize());
        assertThat(SetAi.WIRE.maxSize())
                .as("a faction slot, two lengths, the profile's and the script's bytes (AI-14: 12,000)")
                .isEqualTo(WireCodecs.FACTION_SLOT.maxSize() + 2 * 5 + SetAi.PROFILE_BYTES + 12_000);
        int widestBatched = CommandKinds.DEFAULT.all().stream()
                .filter(k -> k.type() != SetAi.class)
                .mapToInt(k -> k.wire().maxSize())
                .max()
                .orElseThrow();
        assertThat(2 + widestBatched + (CommandEnvelope.WIRE.maxSize() - COMMANDS.maxSize()))
                .as("every command a player sends fits the batch")
                .isLessThan(Limits.BATCH_BYTES);
    }

    @Test
    void theFullSetupBoundStillFitsFourSlotsAtEitherEndOfTheLadder() {
        var base = new SkirmishSetup(
                "x:" + "p".repeat(126),
                SkirmishSetup.Level.VERY_HARD,
                SkirmishSetup.StartResources.HIGH,
                200,
                SkirmishSetup.Visibility.REVEALED,
                Collections.nCopies(4, new CivId("x:" + "c".repeat(CivId.MAX_BYTES - 2))),
                true);
        var setup = new FullSetup(
                base,
                FullSetup.MapKind.HIGHLANDS,
                512,
                Long.MIN_VALUE,
                4,
                Victory.CONQUEST,
                List.of(0, 1, 2, 3),
                List.of(
                        new FullSetup.AiChoice(SkirmishSetup.Level.VERY_HARD, Optional.of("economic")),
                        new FullSetup.AiChoice(SkirmishSetup.Level.VERY_EASY, Optional.of("balanced")),
                        new FullSetup.AiChoice(SkirmishSetup.Level.NORMAL, Optional.empty())));
        assertThat(size(FullSetup.WIRE, setup)).isEqualTo(FullSetup.WIRE.maxSize());
        assertThat(roundTrip(FullSetup.WIRE, setup)).isEqualTo(setup);
    }

    @Test
    void randomCommandsRoundTripWithinTheirBounds() {
        SplittableRandom rng = new SplittableRandom(7);
        for (int i = 0; i < 1_000; i++) {
            int[] handles = new int[rng.nextInt(UnitSet.MAX_SIZE + 1)];
            for (int h = 0; h < handles.length; h++) {
                handles[h] = (int) rng.nextLong();
            }
            UnitSet units = UnitSet.of(handles);
            Command command = switch (i % 3) {
                case 0 ->
                    new Move(
                            units,
                            new Vec2d(rng.nextDouble() * 512, rng.nextDouble() * 512),
                            QueueMode.values()[rng.nextInt(3)],
                            rng.nextInt(16));
                case 1 -> new Stop(units);
                default ->
                    new SpawnUnits(
                            TemplateSet.DEBUG_WALKER,
                            new FactionSlot(rng.nextInt(FactionSlot.MAX + 1)),
                            new Vec2d(rng.nextDouble() * 512, rng.nextDouble() * 512),
                            rng.nextInt(300),
                            rng.nextDouble() * 8);
            };
            CommandEnvelope envelope = new CommandEnvelope(new PlayerSlot(rng.nextInt(17) - 1), i, i * 3L, command);
            byte[] bytes = WireCodec.encode(CommandEnvelope.WIRE, envelope);
            assertThat(bytes.length).isLessThanOrEqualTo(CommandEnvelope.WIRE.maxSize());
            assertThat(WireCodec.decode(CommandEnvelope.WIRE, bytes)).isEqualTo(envelope);
        }
    }

    /** UNIT-10: the ability command is wire id 36, as small as its target, and its decoder refuses what it cannot read. */
    @Test
    void useAbilityIsWireId36WithTheSizesOfItsFields() {
        UseAbility none = UseAbility.replace(UnitSet.of(5), new AbilityId("charge"), Target.none());
        UseAbility point =
                new UseAbility(UnitSet.of(5), new AbilityId("charge"), Target.point(1, 2), QueueMode.PUSH_FRONT);
        UseAbility unit =
                new UseAbility(UnitSet.of(5), new AbilityId("charge"), Target.unit(0x300007), QueueMode.QUEUE);
        assertThat(CommandKinds.DEFAULT.of(none).wireId()).isEqualTo(36);
        assertThat(CommandKinds.DEFAULT.of(none).adminOnly()).isFalse();
        assertThat(size(UseAbility.WIRE, none))
                .as("count and handle 2, id 7, kind 1, mode 1")
                .isEqualTo(11);
        assertThat(size(UseAbility.WIRE, point)).as("a point adds two doubles").isEqualTo(27);
        assertThat(size(UseAbility.WIRE, unit))
                .as("a unit adds a 4-byte handle")
                .isEqualTo(15);
        for (UseAbility use : List.of(none, point, unit)) {
            assertThat(roundTrip(COMMANDS, use)).isEqualTo(use);
            assertThat(size(COMMANDS, use)).isLessThanOrEqualTo(COMMANDS.maxSize());
        }
        int[] many = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(many, i -> Integer.MIN_VALUE + i * 14_000_000);
        UseAbility widest = new UseAbility(
                UnitSet.of(many),
                new AbilityId("a".repeat(Limits.ID_BYTES)),
                Target.point(-1e300, 1e300),
                QueueMode.PUSH_FRONT);
        assertThat(size(UseAbility.WIRE, widest)).isLessThanOrEqualTo(UseAbility.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
        assertThat(UseAbility.WIRE.maxSize())
                .as("a command in a batch of 32 stays inside the batch's bytes")
                .isLessThan(Limits.BATCH_BYTES);
        byte[] nan = WireCodec.encode(
                COMMANDS,
                new UseAbility(UnitSet.of(5), new AbilityId("a"), Target.point(Double.NaN, 1), QueueMode.QUEUE));
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, nan)).isInstanceOf(WireException.class);
        byte[] badKind = WireCodec.encode(COMMANDS, none);
        badKind[badKind.length - 2] = 9; // the target's kind byte
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, badKind))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("target kind");
    }

    /** ORD-06: the formation command is wire id 39 (after 37 Patrol and 38 Guard, before 40 DeleteUnits), as small as its fields, and refuses a bad shape. */
    @Test
    void formationMoveIsWireId39WithTheSizesOfItsFields() {
        FormationMove box = FormationMove.replace(UnitSet.of(5), new Vec2d(1, 2), FormationShape.BOX);
        FormationMove line =
                new FormationMove(UnitSet.of(5, 6), new Vec2d(-1.5, 2), FormationShape.LINE, QueueMode.QUEUE);
        FormationMove staggered = FormationMove.replace(UnitSet.of(5), new Vec2d(1, 2), FormationShape.STAGGERED);
        FormationMove flank =
                new FormationMove(UnitSet.of(5, 6), new Vec2d(-1.5, 2), FormationShape.FLANK, QueueMode.QUEUE);
        assertThat(CommandKinds.DEFAULT.of(box).wireId()).isEqualTo(39);
        assertThat(CommandKinds.DEFAULT.of(box).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(53)).isNull();
        assertThat(size(FormationMove.WIRE, box))
                .as("count and handle 2, point 16, shape 1, mode 1")
                .isEqualTo(20);
        assertThat(size(FormationMove.WIRE, line)).as("one more handle, 1 byte").isEqualTo(21);
        byte[] boxBytes = WireCodec.encode(FormationMove.WIRE, box);
        byte[] lineBytes = WireCodec.encode(FormationMove.WIRE, line);
        assertThat(boxBytes[boxBytes.length - 2]).isEqualTo((byte) 0);
        assertThat(lineBytes[lineBytes.length - 2]).isEqualTo((byte) 1);
        assertThat(FormationShape.BOX.code()).isEqualTo(0);
        assertThat(FormationShape.LINE.code()).isEqualTo(1);
        assertThat(FormationShape.STAGGERED.code()).isEqualTo(2);
        assertThat(FormationShape.FLANK.code()).isEqualTo(3);
        for (FormationShape shape : FormationShape.values()) {
            assertThat(FormationShape.ofCode(shape.code())).isSameAs(shape);
            assertThat(roundTrip(FormationShape.WIRE, shape)).isSameAs(shape);
        }
        for (FormationMove move : List.of(box, line, staggered, flank)) {
            assertThat(roundTrip(COMMANDS, move)).isEqualTo(move);
            assertThat(size(COMMANDS, move)).isLessThanOrEqualTo(COMMANDS.maxSize());
        }
        int[] many = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(many, i -> Integer.MIN_VALUE + i * 14_000_000);
        FormationMove widest = new FormationMove(
                UnitSet.of(many), new Vec2d(-1e300, 1e300), FormationShape.LINE, QueueMode.PUSH_FRONT);
        assertThat(size(FormationMove.WIRE, widest)).isLessThanOrEqualTo(FormationMove.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
        assertThat(FormationMove.WIRE.maxSize())
                .as("a command in a batch of 32 stays inside the batch's bytes")
                .isLessThan(Limits.BATCH_BYTES);
        assertThatThrownBy(() -> FormationShape.ofCode(4)).isInstanceOf(IllegalArgumentException.class);
        byte[] nextShape = WireCodec.encode(COMMANDS, box);
        nextShape[nextShape.length - 2] = 4; // the first code no shape has
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, nextShape)).isInstanceOf(WireException.class);
        byte[] badShape = WireCodec.encode(COMMANDS, box);
        badShape[badShape.length - 2] = 7; // the shape byte, before the mode's
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, badShape))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("formation shape");
    }

    /** ORD-07: patrol is wire id 37 and guard 38, each as small as its fields, and a patrol past its points' cap does not decode. */
    @Test
    void patrolAndGuardAreWireIds37And38WithTheSizesOfTheirFields() {
        Patrol one = Patrol.replace(UnitSet.of(5), List.of(new Vec2d(1, 2)));
        Patrol two = new Patrol(UnitSet.of(5, 6), List.of(new Vec2d(1, 2), new Vec2d(-3.5, 9)), QueueMode.QUEUE);
        Guard guard = Guard.replace(UnitSet.of(5), 0x80007);
        assertThat(CommandKinds.DEFAULT.of(one).wireId()).isEqualTo(37);
        assertThat(CommandKinds.DEFAULT.of(guard).wireId()).isEqualTo(38);
        assertThat(CommandKinds.DEFAULT.of(one).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.of(guard).adminOnly()).isFalse();
        assertThat(size(Patrol.WIRE, one))
                .as("count and handle 2, points 1, one point 16, mode 1")
                .isEqualTo(20);
        assertThat(size(Patrol.WIRE, two)).as("a handle and a point more").isEqualTo(37);
        assertThat(size(Guard.WIRE, guard))
                .as("count and handle 2, charge 3 as a varint, mode 1")
                .isEqualTo(6);
        for (Command command : List.<Command>of(one, two, guard)) {
            assertThat(roundTrip(COMMANDS, command)).isEqualTo(command);
            assertThat(size(COMMANDS, command)).isLessThanOrEqualTo(COMMANDS.maxSize());
        }
        int[] many = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(many, i -> Integer.MIN_VALUE + i * 14_000_000);
        List<Vec2d> points = new java.util.ArrayList<>();
        for (int k = 0; k < Patrol.MAX_POINTS; k++) {
            points.add(new Vec2d(-1e300, 1e300));
        }
        Patrol widest = new Patrol(UnitSet.of(many), points, QueueMode.PUSH_FRONT);
        assertThat(size(Patrol.WIRE, widest)).isLessThanOrEqualTo(Patrol.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
        Guard farthest = new Guard(UnitSet.of(many), Integer.MAX_VALUE, QueueMode.PUSH_FRONT);
        assertThat(size(Guard.WIRE, farthest)).isLessThanOrEqualTo(Guard.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, farthest)).isEqualTo(farthest);
        assertThat(Patrol.WIRE.maxSize())
                .as("a command in a batch of 32 stays inside the batch's bytes")
                .isLessThan(Limits.BATCH_BYTES);
        points.add(new Vec2d(0, 0));
        byte[] tooMany = WireCodec.encode(COMMANDS, new Patrol(UnitSet.of(5), points, QueueMode.REPLACE));
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, tooMany)).isInstanceOf(WireException.class);
    }

    /** UI-17: delete is wire id 40, as small as its unit set, and never admin only. */
    @Test
    void deleteUnitsIsWireId40WithTheSizeOfItsUnitSet() {
        DeleteUnits one = new DeleteUnits(UnitSet.of(5));
        DeleteUnits two = new DeleteUnits(UnitSet.of(5, 6));
        assertThat(CommandKinds.DEFAULT.of(one).wireId()).isEqualTo(40);
        assertThat(CommandKinds.DEFAULT.of(one).adminOnly()).isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(40)).isSameAs(CommandKinds.DELETE_UNITS);
        assertThat(size(DeleteUnits.WIRE, one)).as("count and handle, 2 bytes").isEqualTo(2);
        assertThat(size(DeleteUnits.WIRE, two)).as("one more handle, 1 byte").isEqualTo(3);
        for (DeleteUnits delete : List.of(one, two)) {
            assertThat(roundTrip(COMMANDS, delete)).isEqualTo(delete);
            assertThat(size(COMMANDS, delete)).isLessThanOrEqualTo(COMMANDS.maxSize());
        }
        int[] many = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(many, i -> Integer.MIN_VALUE + i * 14_000_000);
        DeleteUnits widest = new DeleteUnits(UnitSet.of(many));
        assertThat(size(DeleteUnits.WIRE, widest)).isLessThanOrEqualTo(DeleteUnits.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
    }

    @Test
    void treasureUsesABoundedAdminWireId() {
        var cmd = new SpawnTreasure(
                new dev.strategos.core.shared.TemplateId("strategos:treasure/iron_cache"),
                Integer.MIN_VALUE,
                Integer.MIN_VALUE,
                Integer.MIN_VALUE);
        assertThat(CommandKinds.DEFAULT.of(cmd).wireId()).isEqualTo(41);
        assertThat(CommandKinds.DEFAULT.of(cmd).adminOnly()).isTrue();
        assertThat(size(SpawnTreasure.WIRE, cmd)).isLessThanOrEqualTo(SpawnTreasure.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, cmd)).isEqualTo(cmd);
        byte[] bytes = WireCodec.encode(COMMANDS, cmd);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
    }

    @Test
    void attackGroundUsesWireId42() {
        var cmd = new AttackGround(UnitSet.of(1, 5), -10, 64, 25, QueueMode.QUEUE);
        assertThat(CommandKinds.DEFAULT.of(cmd).wireId()).isEqualTo(42);
        assertThat(CommandKinds.DEFAULT.of(cmd).adminOnly()).isFalse();
        assertThat(size(AttackGround.WIRE, cmd)).isLessThanOrEqualTo(AttackGround.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, cmd)).isEqualTo(cmd);
        byte[] bytes = WireCodec.encode(COMMANDS, cmd);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                .isInstanceOf(WireException.class);
    }

    @Test
    void pickUpUsesWireId43SpawnRelicsAdminWireId44AndSpawnSitesAdminWireId45() {
        var pick = new PickUp(UnitSet.of(1, 5), 3, QueueMode.QUEUE);
        assertThat(CommandKinds.DEFAULT.of(pick).wireId()).isEqualTo(43);
        assertThat(CommandKinds.DEFAULT.of(pick).adminOnly()).isFalse();
        assertThat(size(PickUp.WIRE, pick)).isLessThanOrEqualTo(PickUp.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, pick)).isEqualTo(pick);
        var spawn = new SpawnRelics(List.of(new SpawnRelics.Cell(-4, 60), new SpawnRelics.Cell(90, 2)), 3);
        assertThat(CommandKinds.DEFAULT.of(spawn).wireId()).isEqualTo(44);
        assertThat(CommandKinds.DEFAULT.of(spawn).adminOnly()).isTrue();
        assertThat(size(SpawnRelics.WIRE, spawn)).isLessThanOrEqualTo(SpawnRelics.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, spawn)).isEqualTo(spawn);
        for (var cmd : List.of(pick, spawn)) {
            byte[] bytes = WireCodec.encode(COMMANDS, cmd);
            assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(bytes, bytes.length - 1)))
                    .isInstanceOf(WireException.class);
        }
        var sites = new SpawnSites(List.of(new SpawnSites.Cell(25, 33), new SpawnSites.Cell(70, 4)), 2);
        assertThat(CommandKinds.DEFAULT.of(sites).wireId()).isEqualTo(45);
        assertThat(CommandKinds.DEFAULT.of(sites).adminOnly()).isTrue();
        assertThat(size(SpawnSites.WIRE, sites)).isLessThanOrEqualTo(SpawnSites.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, sites)).isEqualTo(sites);
        byte[] siteBytes = WireCodec.encode(COMMANDS, sites);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(siteBytes, siteBytes.length - 1)))
                .isInstanceOf(WireException.class);
        var shoals = new SpawnShoals(List.of(new SpawnShoals.Cell(25, 1, 33), new SpawnShoals.Cell(70, -2, 4)), 400);
        assertThat(CommandKinds.DEFAULT.of(shoals).wireId()).isEqualTo(50);
        assertThat(CommandKinds.DEFAULT.of(shoals).adminOnly()).isTrue();
        assertThat(size(SpawnShoals.WIRE, shoals)).isLessThanOrEqualTo(SpawnShoals.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, shoals)).isEqualTo(shoals);
        byte[] shoalBytes = WireCodec.encode(COMMANDS, shoals);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(shoalBytes, shoalBytes.length - 1)))
                .isInstanceOf(WireException.class);
        var load = new Load(UnitSet.of(5, 6, 7), 0x100009);
        assertThat(CommandKinds.DEFAULT.of(load).wireId()).isEqualTo(51);
        assertThat(CommandKinds.DEFAULT.of(load).adminOnly()).isFalse();
        assertThat(size(Load.WIRE, load)).isLessThanOrEqualTo(Load.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, load)).isEqualTo(load);
        var unload = new Unload(0x100009, 40, -3);
        assertThat(CommandKinds.DEFAULT.of(unload).wireId()).isEqualTo(52);
        assertThat(CommandKinds.DEFAULT.of(unload).adminOnly()).isFalse();
        assertThat(size(Unload.WIRE, unload)).isLessThanOrEqualTo(Unload.WIRE.maxSize());
        assertThat(roundTrip(COMMANDS, unload)).isEqualTo(unload);
        byte[] unloadBytes = WireCodec.encode(COMMANDS, unload);
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(unloadBytes, unloadBytes.length - 1)))
                .isInstanceOf(WireException.class);
        var relicState = new RelicState(
                4,
                100,
                List.of(
                        new RelicState.Entry(0, RelicState.GROUND, 0, 12.5f, 4, 9.5f),
                        new RelicState.Entry(1, RelicState.CARRIED, 0x80003, 3, 4, 5)));
        assertThat(size(RelicState.WIRE, relicState)).isLessThanOrEqualTo(RelicState.WIRE.maxSize());
        assertThat(roundTrip(RelicState.WIRE, relicState)).isEqualTo(relicState);
    }

    @Test
    void theCatalogueNumbersItsKindsOnce() {
        assertThat(CommandKinds.DEFAULT.fingerprint())
                .isEqualTo(
                        "strategos:move=1,strategos:stop=2,strategos:spawn_units=3,"
                                + "strategos:attack=4,strategos:attack_move=5,strategos:follow=6,strategos:grant=7,"
                                + "strategos:spawn_building=8,strategos:gather=9,strategos:place_building=10,strategos:train=11,"
                                + "strategos:cancel_train=12,strategos:set_rally=13,strategos:reseed=14,strategos:resign=15,strategos:rule_change=16,strategos:announce_wave=17,strategos:set_ai=18,strategos:build=19,strategos:cancel_building=20,strategos:demolish=21,strategos:set_auto_reseed=22,strategos:train_batch=23,strategos:spawn_deposit=24,strategos:set_stance=25,strategos:garrison=26,strategos:ungarrison=27,strategos:ring_bell=28,strategos:all_clear=29,strategos:attack_spread=30,strategos:research=31,strategos:set_control=32,strategos:capture=33,strategos:upgrade_building=34,strategos:place_wall=35,strategos:use_ability=36,strategos:patrol=37,strategos:guard=38,strategos:formation_move=39,strategos:delete_units=40,strategos:spawn_treasure=41,strategos:attack_ground=42,strategos:pick_up=43,strategos:spawn_relics=44,strategos:spawn_sites=45,strategos:barter=46,strategos:trade=47,strategos:set_relation=48,strategos:tribute=49,strategos:spawn_shoals=50,strategos:load=51,strategos:unload=52");
        assertThat(CommandKinds.DEFAULT.reads("strategos:move=1,strategos:stop=2,strategos:spawn_units=3"))
                .as("M1's journals read")
                .isTrue();
        assertThat(CommandKinds.DEFAULT.reads("strategos:move=1,strategos:attack=2"))
                .isFalse();
        assertThat(CommandKinds.DEFAULT.reads("strategos:move=1,strategos:fly=6"))
                .isFalse();
        assertThat(CommandKinds.DEFAULT.byWireId(2)).isSameAs(CommandKinds.STOP);
        assertThatThrownBy(() -> new CommandKinds(java.util.List.of(
                        CommandKinds.MOVE,
                        new CommandKind<>("strategos:other", 1, Stop.class, Stop.CODEC, Stop.WIRE, false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("wire id 1 listed twice");
    }

    @Test
    void refusesUnknownIdsTruncationsAndNonFinitePositions() {
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, new byte[] {0, 99}))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("unknown command wire id 99");
        byte[] move = WireCodec.encode(COMMANDS, Move.replace(UnitSet.of(5), new Vec2d(1, 2)));
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, Arrays.copyOf(move, move.length - 1)))
                .isInstanceOf(WireException.class);
        byte[] nan = WireCodec.encode(COMMANDS, Move.replace(UnitSet.of(5), new Vec2d(Double.NaN, 2)));
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, nan))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("non-finite");
        byte[] repeated = new WireWriter()
                .writeShort(2)
                .writeVarInt(2)
                .writeZigZag(5)
                .writeVarLong(0)
                .toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(COMMANDS, repeated))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("out of order or repeated");
    }

    @Test
    void thePayloadRecordsEncodeToTheExactSizesOfTheFormat() {
        Move one = Move.replace(UnitSet.of(5), new Vec2d(1, 2));
        assertThat(size(CommandBatch.WIRE, new CommandBatch(7, java.util.List.of(one))))
                .as("sequence, count, wire id and the move")
                .isEqualTo(1 + 1 + 2 + 20);
        assertThat(size(MatchStateMsg.WIRE, new MatchStateMsg(3, MatchStateMsg.Lifecycle.RUNNING, 1_200)))
                .as("id, lifecycle, the tick as a zigzag varint")
                .isEqualTo(1 + 1 + 2);
        assertThat(size(FeedbackMsg.WIRE, new Feedback(70_000, CommandOutcome.PARTIAL, RejectReason.NOT_OWNER, 3, 5)))
                .as("kind, sequence, outcome, reason, accepted, total, no missing amounts")
                .isEqualTo(1 + 3 + 1 + 1 + 1 + 1 + 1);
        assertThat(size(FeedbackMsg.WIRE, new NoticeMsg(NoticeKind.STUCK, 0x1234_5678, "boxed in")))
                .as("kind, notice kind, handle, text with its length")
                .isEqualTo(1 + 1 + 4 + 1 + 8);
        assertThat(size(MatchJoin.WIRE, new MatchJoin(1, 100, -60, -200, 48, 48, -64, 319, 2, new PlayerSlot(1), "{}")))
                .as("id, origin, size, band, factions, slot, rules, bounded initial authority")
                .isEqualTo(1 + 2 + 1 + 2 + 1 + 1 + 1 + 2 + 1 + 1 + 3 + 7);
    }

    /** CIV-01: each faction's civilisation id is appended to {@code match_join}, absent when all play the default. */
    @Test
    void matchJoinCarriesTheCivilisationsAppendedAndOldBytesStillRead() {
        MatchJoin withCivs = new MatchJoin(
                1,
                100,
                -60,
                -200,
                48,
                48,
                -64,
                319,
                2,
                new PlayerSlot(1),
                "{}",
                List.of("t:lean", "strategos:default"));
        assertThat(size(MatchJoin.WIRE, withCivs))
                .as("the base, M7's authority, the count, a length and the bytes of each id")
                .isEqualTo(1
                        + 2
                        + 1
                        + 2
                        + 1
                        + 1
                        + 1
                        + 2
                        + 1
                        + 1
                        + 3
                        + size(PlayerAuthority.WIRE, withCivs.authority())
                        + 1
                        + (1 + 6)
                        + (1 + 17));
        assertThat(roundTrip(MatchJoin.WIRE, withCivs)).isEqualTo(withCivs);
        MatchJoin plain = new MatchJoin(1, 100, -60, -200, 48, 48, -64, 319, 2, new PlayerSlot(1), "{}");
        assertThat(plain.civs()).isEmpty();
        assertThat(roundTrip(MatchJoin.WIRE, plain))
                .as("bytes from before civilisations")
                .isEqualTo(plain);
        assertThat(plain.civ(0)).isEqualTo(dev.strategos.core.shared.CivId.DEFAULT);
        assertThat(withCivs.civ(0).value()).isEqualTo("t:lean");

        byte[] bytes = WireCodec.encode(
                MatchJoin.WIRE,
                new MatchJoin(
                        1,
                        100,
                        -60,
                        -200,
                        48,
                        48,
                        -64,
                        319,
                        2,
                        new PlayerSlot(1),
                        "{}",
                        List.of("NOT AN ID", "t:lean")));
        assertThat(WireCodec.decode(MatchJoin.WIRE, bytes).civs())
                .as("an entry that is no id reads as the default; the join still decodes")
                .containsExactly("strategos:default", "t:lean");
    }

    /** TECH-03, row 5: {@code looks} are appended to {@code match_state}, a byte a faction, after any results. */
    @Test
    void matchStateCarriesTheFactionTiersAppended() {
        List<FactionLook> looks = List.of(new FactionLook(1, 0), new FactionLook(0, 1), FactionLook.BASE);
        MatchStateMsg running = new MatchStateMsg(3, MatchStateMsg.Lifecycle.RUNNING, 1_200, null, looks);
        assertThat(size(MatchStateMsg.WIRE, running))
                .as("id, lifecycle, tick, the count and a byte per faction")
                .isEqualTo(1 + 1 + 2 + 1 + 3);
        assertThat(roundTrip(MatchStateMsg.WIRE, running).looks()).isEqualTo(looks);
        byte[] older =
                WireCodec.encode(MatchStateMsg.WIRE, new MatchStateMsg(3, MatchStateMsg.Lifecycle.RUNNING, 1_200));
        assertThat(WireCodec.decode(MatchStateMsg.WIRE, older).looks())
                .as("a message of the form before the field reads as no looks")
                .isEmpty();
        assertThat(Arrays.copyOf(WireCodec.encode(MatchStateMsg.WIRE, running), older.length))
                .as("the tiers come after the form that went before")
                .isEqualTo(older);
        MatchResults results = new MatchResults(1, 500, List.of());
        MatchStateMsg ended = new MatchStateMsg(3, MatchStateMsg.Lifecycle.ENDED, 600, results, looks);
        assertThat(roundTrip(MatchStateMsg.WIRE, ended)).isEqualTo(ended);
        MatchStateMsg noResults = new MatchStateMsg(3, MatchStateMsg.Lifecycle.ENDED, 600, null, looks);
        assertThat(roundTrip(MatchStateMsg.WIRE, noResults).looks())
                .as("the reader could not tell them from results, so they are not written")
                .isEmpty();
        List<FactionLook> most = new ArrayList<>();
        for (int k = 0; k < MatchStateMsg.MAX_FACTIONS; k++) {
            most.add(new FactionLook(15, 15));
        }
        MatchStateMsg widest =
                new MatchStateMsg(Integer.MAX_VALUE, MatchStateMsg.Lifecycle.RUNNING, Long.MAX_VALUE, null, most);
        assertThat(roundTrip(MatchStateMsg.WIRE, widest)).isEqualTo(widest);
        assertThat(size(MatchStateMsg.WIRE, widest)).isLessThanOrEqualTo(MatchStateMsg.WIRE.maxSize());
        assertThatThrownBy(() -> new FactionLook(16, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePayloadRecordsStayWithinTheirCaps() {
        assertThat(CommandBatch.WIRE.maxSize()).as("commands").isEqualTo(4 * 1024);
        assertThat(MatchJoin.WIRE.maxSize()).as("match_join").isLessThanOrEqualTo(4 * 1024);
        assertThat(SkirmishSetup.WIRE.maxSize())
                .as("skirmish: the map, the options, up to 16 civilisation ids (CIV-01), the day-and-night byte"
                        + " (MATCH-16)")
                .isEqualTo(3 + 128 + 1 + 1 + 5 + 1 + 1 + 16 * (1 + 48) + 1);
        assertThat(MatchStateMsg.WIRE.maxSize())
                .as("match_state")
                .isLessThanOrEqualTo(1056); // results 1024, looks 21 (TECH-03)
        assertThat(FeedbackMsg.WIRE.maxSize()).as("feedback").isLessThanOrEqualTo(1024);
        assertThat(TerritoryUpdate.WIRE.maxSize()).as("territory").isEqualTo(8192);

        MatchJoin widest = new MatchJoin(
                Integer.MAX_VALUE,
                Integer.MIN_VALUE,
                Integer.MIN_VALUE,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MIN_VALUE,
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                new PlayerSlot(15),
                "r".repeat(MatchJoin.RULES_BYTES),
                new PlayerAuthority(
                        Integer.MAX_VALUE,
                        new PlayerSlot(15),
                        Long.MAX_VALUE,
                        15,
                        0xBFFF,
                        0xBFFF,
                        0x4000,
                        true,
                        0x5555,
                        0xAAAA),
                java.util.Collections.nCopies(
                        dev.strategos.core.sim.MatchConfig.MAX_FACTIONS, "a:" + "c".repeat(MatchJoin.CIV_BYTES - 2)));
        assertThat(size(MatchJoin.WIRE, widest)).isEqualTo(MatchJoin.WIRE.maxSize());
        PlayerAuthority lockedWidest =
                new PlayerAuthority(Integer.MAX_VALUE, new PlayerSlot(15), Long.MAX_VALUE, 15, 0xBFFF, 0xBFFF, 0x4000);
        assertThat(size(PlayerAuthority.WIRE, lockedWidest))
                .as("a locked authority's widest form: its old 25 bytes")
                .isEqualTo(25)
                .isEqualTo(PlayerAuthority.WIRE.maxSize() - 6);
        assertThat(roundTrip(MatchJoin.WIRE, widest)).isEqualTo(widest);
        NoticeMsg longest = new NoticeMsg(NoticeKind.ORDER_FAILED, -1, "d".repeat(NoticeMsg.DETAIL_BYTES));
        assertThat(size(FeedbackMsg.WIRE, longest)).isEqualTo(FeedbackMsg.WIRE.maxSize());
        assertThat(roundTrip(FeedbackMsg.WIRE, longest)).isEqualTo(longest);
        Feedback all =
                new Feedback(Integer.MAX_VALUE, CommandOutcome.REJECTED, null, Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertThat(roundTrip(FeedbackMsg.WIRE, all)).isEqualTo(all);
        MatchStateMsg late = new MatchStateMsg(Integer.MAX_VALUE, MatchStateMsg.Lifecycle.DISPOSED, Long.MAX_VALUE);
        assertThat(size(MatchStateMsg.WIRE, late))
                .as("without results")
                .isLessThanOrEqualTo(MatchStateMsg.WIRE.maxSize());
        assertThat(roundTrip(MatchStateMsg.WIRE, late)).isEqualTo(late);
        MatchStateMsg ended = new MatchStateMsg(
                Integer.MAX_VALUE,
                MatchStateMsg.Lifecycle.ENDED,
                Long.MAX_VALUE,
                new dev.strategos.core.protocol.MatchResults(-1, Long.MAX_VALUE, java.util.List.of()));
        assertThat(size(MatchStateMsg.WIRE, ended))
                .as("with empty results")
                .isLessThanOrEqualTo(MatchStateMsg.WIRE.maxSize());
        assertThat(roundTrip(MatchStateMsg.WIRE, ended)).isEqualTo(ended);
    }

    /** UNIT-10, CMB-11: the widest {@code unit_detail}, every optional part of every unit at its largest, fits its cap. */
    @Test
    void theWidestUnitDetailFitsItsCap() {
        List<UnitDetail.Order> orders = java.util.Collections.nCopies(
                UnitDetail.MAX_ORDERS, new UnitDetail.Order(Integer.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE));
        List<UnitDetail.Cooldown> resting = java.util.Collections.nCopies(
                UnitDetail.MAX_COOLDOWNS, new UnitDetail.Cooldown(Integer.MAX_VALUE, Integer.MAX_VALUE));
        UnitDetail.Unit widest = new UnitDetail.Unit(
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                255,
                Float.MAX_VALUE,
                Float.MAX_VALUE,
                Float.MAX_VALUE,
                orders,
                Integer.MAX_VALUE - 1,
                Long.MAX_VALUE,
                Integer.MAX_VALUE,
                255,
                resting,
                new UnitDetail.Standing(Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE),
                UnitDetail.MAX_CARGO);
        UnitDetail full = new UnitDetail(
                Integer.MAX_VALUE, Long.MAX_VALUE, java.util.Collections.nCopies(UiQuery.MAX_HANDLES, widest));
        assertThat(size(UnitDetail.WIRE, full)).isLessThanOrEqualTo(UnitDetail.WIRE.maxSize());
        assertThat(roundTrip(UnitDetail.WIRE, full)).isEqualTo(full);
    }

    @Test
    void aBatchHoldsOneToThirtyTwoCommandsInFourKilobytes() {
        Move one = Move.replace(UnitSet.of(5), new Vec2d(1, 2));
        java.util.List<Command> full = java.util.Collections.nCopies(Limits.BATCH_COMMANDS, one);
        assertThat(roundTrip(CommandBatch.WIRE, new CommandBatch(0, full)).commands())
                .hasSize(32);
        assertThatThrownBy(() -> new CommandBatch(0, java.util.List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CommandBatch(-1, java.util.List.of(one)))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] tooMany = new WireWriter().writeVarInt(0).writeVarInt(33).toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(CommandBatch.WIRE, tooMany)).isInstanceOf(WireException.class);
        byte[] none = new WireWriter().writeVarInt(0).writeVarInt(0).toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(CommandBatch.WIRE, none)).isInstanceOf(WireException.class);
        assertThatThrownBy(() -> WireCodec.decode(CommandBatch.WIRE, new byte[Limits.BATCH_BYTES + 1]))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("above the bound");
        int[] run = new int[UnitSet.MAX_SIZE];
        Arrays.setAll(run, i -> i + 1);
        java.util.List<Command> heavy =
                java.util.Collections.nCopies(Limits.BATCH_COMMANDS, Move.replace(UnitSet.of(run), new Vec2d(1, 2)));
        assertThatThrownBy(() -> WireCodec.encode(CommandBatch.WIRE, new CommandBatch(0, heavy)))
                .as("32 moves of 300 units do not fit a batch: the client splits them")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theDebugRecordsEncodeToTheExactSizesOfTheFormat() {
        assertThat(size(DebugSubscribe.WIRE, new DebugSubscribe(DebugLayer.ALL, 32)))
                .as("layers, radius")
                .isEqualTo(2);
        DebugFeedMsg.Origin origin = new DebugFeedMsg.Origin(100, -60, -200);
        DebugFeedMsg.Point a = new DebugFeedMsg.Point(160, 16, 160);
        DebugFeedMsg.Point b = new DebugFeedMsg.Point(320, 16, 160);
        DebugFeedMsg.Cells page = new DebugFeedMsg.Cells(origin, 3, 4, List.of(new DebugFeedMsg.Cell(17, 32, 0)));
        assertThat(size(DebugFeedMsg.WIRE, new DebugFeedMsg(DebugLayer.SURFACES, 1_200, page)))
                .as("layer, stamp, origin, page, count, one surface")
                .isEqualTo(1 + 2 + 5 + 2 + 1 + 3);
        DebugFeedMsg.Paths paths = new DebugFeedMsg.Paths(
                origin, List.of(new DebugFeedMsg.PathLine(0x0100_0005, 0, false, List.of(a, b))));
        assertThat(size(DebugFeedMsg.WIRE, new DebugFeedMsg(DebugLayer.PATHS, 1_200, paths)))
                .as("layer, stamp, origin, count, handle, status, flag, two points")
                .isEqualTo(1 + 2 + 5 + 1 + 4 + 1 + 1 + 1 + 5 + 5);
        DebugFeedMsg.Marks marks =
                new DebugFeedMsg.Marks(origin, List.of(new DebugFeedMsg.Mark(0x0100_0005, a, 1, 0, 0)));
        assertThat(size(DebugFeedMsg.WIRE, new DebugFeedMsg(DebugLayer.UNITS, 1_200, marks)))
                .as("layer, stamp, origin, count, handle, point, tier, stuck, rung")
                .isEqualTo(1 + 2 + 5 + 1 + 4 + 5 + 1 + 1 + 1);
        DebugFeedMsg.Panel panel = new DebugFeedMsg.Panel(
                1, 1_200, 2, 0, 3, 1, 2, 0, 0, 0, 40, 30, 2, 5_000, List.of(new DebugFeedMsg.Timing("step", 120_000)));
        assertThat(size(DebugFeedMsg.WIRE, new DebugFeedMsg(DebugLayer.PANEL, 1_200, panel)))
                .as("layer, stamp, fourteen numbers, a count and one timing")
                .isEqualTo(1 + 2 + (1 + 2 + 11 + 2) + 1 + (1 + 4 + 3));
    }

    @Test
    void theDebugRecordsStayWithinTheirCaps() {
        assertThat(DebugSubscribe.WIRE.maxSize()).as("debug_subscribe").isLessThanOrEqualTo(64);
        assertThat(DebugFeedMsg.WIRE.maxSize()).as("debug_feed").isLessThanOrEqualTo(64 * 1024);
        DebugSubscribe all = new DebugSubscribe(DebugLayer.ALL, DebugSubscribe.MAX_RADIUS);
        assertThat(size(DebugSubscribe.WIRE, all)).isEqualTo(DebugSubscribe.WIRE.maxSize());
        assertThat(roundTrip(DebugSubscribe.WIRE, all)).isEqualTo(all);

        DebugFeedMsg.Origin far = new DebugFeedMsg.Origin(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
        int edge = -DebugFeedMsg.COORD_LIMIT;
        DebugFeedMsg.Point corner = new DebugFeedMsg.Point(edge, edge, edge);
        DebugFeedMsg.Cells cells = new DebugFeedMsg.Cells(
                far,
                DebugFeedMsg.MAX_PAGE,
                DebugFeedMsg.MAX_PAGE,
                java.util.Collections.nCopies(
                        DebugFeedMsg.MAX_CELLS, new DebugFeedMsg.Cell(255, DebugFeedMsg.MAX_FLOOR, Integer.MAX_VALUE)));
        DebugFeedMsg.Paths paths = new DebugFeedMsg.Paths(
                far,
                java.util.Collections.nCopies(
                        DebugFeedMsg.MAX_LINES,
                        new DebugFeedMsg.PathLine(
                                -1, 3, true, java.util.Collections.nCopies(DebugFeedMsg.MAX_POINTS, corner))));
        DebugFeedMsg.Marks marks = new DebugFeedMsg.Marks(
                far,
                java.util.Collections.nCopies(
                        DebugFeedMsg.MAX_MARKS, new DebugFeedMsg.Mark(-1, corner, 255, Integer.MAX_VALUE, 255)));
        long most = Long.MAX_VALUE;
        int many = Integer.MAX_VALUE;
        DebugFeedMsg.Panel panel = new DebugFeedMsg.Panel(
                many,
                most,
                many,
                many,
                most,
                most,
                most,
                most,
                most,
                most,
                most,
                many,
                most,
                most,
                java.util.Collections.nCopies(
                        DebugFeedMsg.MAX_TIMINGS, new DebugFeedMsg.Timing("t".repeat(DebugFeedMsg.NAME_BYTES), most)));

        assertWidest(new DebugFeedMsg(DebugLayer.COMPONENTS, most, cells), DebugFeedMsg.CELLS);
        assertWidest(new DebugFeedMsg(DebugLayer.PATHS, most, paths), DebugFeedMsg.PATHS);
        assertWidest(new DebugFeedMsg(DebugLayer.UNITS, most, marks), DebugFeedMsg.MARKS);
        assertWidest(new DebugFeedMsg(DebugLayer.PANEL, most, panel), DebugFeedMsg.PANEL);
        assertThat(DebugFeedMsg.WIRE.maxSize()).isEqualTo(1 + 9 + DebugFeedMsg.PATHS.maxSize());
    }

    @Test
    void theDebugRecordsRefuseWhatTheyCannotHold() {
        assertThatThrownBy(() -> new DebugSubscribe(DebugLayer.ALL + 1, 32))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DebugSubscribe(DebugLayer.ALL, DebugSubscribe.MAX_RADIUS + 1))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] narrow = new WireWriter().writeVarInt(1).writeVarInt(2).toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(DebugSubscribe.WIRE, narrow))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("radius 2");
        byte[] unknown = new WireWriter().writeByte(9).writeVarLong(0).toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(DebugFeedMsg.WIRE, unknown))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("unknown debug layer 9");
        byte[] beyond = new WireWriter()
                .writeByte(DebugLayer.PATHS.code())
                .writeVarLong(0)
                .writeZigZag(0)
                .writeZigZag(0)
                .writeZigZag(0)
                .writeVarInt(1)
                .writeInt(5)
                .writeByte(0)
                .writeBoolean(false)
                .writeVarInt(1)
                .writeZigZag(DebugFeedMsg.COORD_LIMIT)
                .writeZigZag(0)
                .writeZigZag(0)
                .toByteArray();
        assertThatThrownBy(() -> WireCodec.decode(DebugFeedMsg.WIRE, beyond))
                .isInstanceOf(WireException.class)
                .hasMessageContaining("too far");
        DebugFeedMsg.Marks none = new DebugFeedMsg.Marks(new DebugFeedMsg.Origin(0, 0, 0), List.of());
        assertThatThrownBy(() -> new DebugFeedMsg(DebugLayer.PANEL, 0, none))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot carry");
    }

    @Test
    void aFactionStateRoundTripsWithinItsCap() {
        List<Long> amounts = new ArrayList<>();
        List<Integer> workers = new ArrayList<>();
        for (int r = 0; r < FactionState.MAX_RESOURCES; r++) {
            amounts.add(Long.MAX_VALUE - r);
            workers.add(Integer.MAX_VALUE - r);
        }
        FactionState widest = new FactionState(
                Integer.MAX_VALUE, 7, Long.MAX_VALUE, amounts, amounts, amounts, 150, 200, 99, workers);
        assertThat(size(FactionState.WIRE, widest)).isLessThanOrEqualTo(FactionState.WIRE.maxSize());
        assertThat(roundTrip(FactionState.WIRE, widest)).isEqualTo(widest);

        FactionState opening = new FactionState(
                1,
                0,
                400,
                List.of(300_000L, 200_000L, 0L, 0L),
                List.of(0L, 0L, 0L, 0L),
                List.of(0L, 0L, 0L, 0L),
                5,
                20,
                0,
                List.of(0, 0, 0, 0));
        assertThat(size(FactionState.WIRE, opening))
                .as("a usual state is a few dozen bytes")
                .isLessThan(40);
        assertThat(roundTrip(FactionState.WIRE, opening)).isEqualTo(opening);
    }

    @Test
    void aFactionStateWithResearchRoundTripsWithinItsCap() {
        List<Long> amounts = new ArrayList<>();
        List<Integer> workers = new ArrayList<>();
        for (int r = 0; r < FactionState.MAX_RESOURCES; r++) {
            amounts.add(Long.MAX_VALUE - r);
            workers.add(Integer.MAX_VALUE - r);
        }
        List<Integer> researched = new ArrayList<>();
        for (int k = 0; k < FactionState.MAX_RESEARCHED; k++) {
            researched.add(Integer.MAX_VALUE - k); // the widest varints
        }
        FactionState widest = new FactionState(
                Integer.MAX_VALUE,
                7,
                Long.MAX_VALUE,
                amounts,
                amounts,
                amounts,
                150,
                200,
                99,
                workers,
                researched,
                255);
        assertThat(size(FactionState.WIRE, widest)).isLessThanOrEqualTo(FactionState.WIRE.maxSize());
        assertThat(roundTrip(FactionState.WIRE, widest)).isEqualTo(widest);

        FactionState some = new FactionState(
                1, 0, 400, List.of(1L), List.of(0L), List.of(0L), 5, 20, 0, List.of(0), List.of(3, 0, 12), 1);
        assertThat(roundTrip(FactionState.WIRE, some)).isEqualTo(some);
        assertThat(roundTrip(FactionState.WIRE, some).researched())
                .as("in the order researched")
                .containsExactly(3, 0, 12);
        assertThat(some.sameAs(
                        new FactionState(1, 0, 999, List.of(1L), List.of(0L), List.of(0L), 5, 20, 0, List.of(0))))
                .as("research and phase count as a change")
                .isFalse();
    }

    @Test
    void aFactionStateEndsWithItsTechCountItsPhaseAndItsPriceCount() {
        FactionState old = new FactionState(
                1, 0, 400, List.of(300_000L), List.of(0L), List.of(0L), 5, 20, 0, List.of(0), List.of(), 2);
        assertThat(old.researched()).isEmpty();
        assertThat(old.prices()).isEmpty();
        byte[] bytes = WireCodec.encode(FactionState.WIRE, old);
        // the old layout ends with idle workers; then the tech count, the phase byte and the price count
        assertThat(bytes[bytes.length - 3]).as("no techs").isZero();
        assertThat(bytes[bytes.length - 2]).as("phase 2").isEqualTo((byte) 2);
        assertThat(bytes[bytes.length - 1]).as("no prices").isZero();
        assertThat(WireCodec.decode(FactionState.WIRE, bytes)).isEqualTo(old);

        FactionState priced = new FactionState(
                1,
                0,
                400,
                List.of(300_000L),
                List.of(0L),
                List.of(0L),
                5,
                20,
                0,
                List.of(0),
                List.of(),
                2,
                List.of(980));
        byte[] with = WireCodec.encode(FactionState.WIRE, priced);
        assertThat(with[with.length - 4]).as("phase 2 still").isEqualTo((byte) 2);
        assertThat(with[with.length - 3]).as("one price").isEqualTo((byte) 1);
        assertThat(with[with.length - 2])
                .as("980, low seven bits and the continuation")
                .isEqualTo((byte) 0xD4);
        assertThat(with[with.length - 1]).as("980, the rest").isEqualTo((byte) 0x07);
        assertThat(WireCodec.decode(FactionState.WIRE, with)).isEqualTo(priced);

        List<Integer> many = new ArrayList<>();
        for (int k = 0; k <= FactionState.MAX_RESEARCHED; k++) {
            many.add(k);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new FactionState(
                        1, 0, 400, List.of(1L), List.of(0L), List.of(0L), 5, 20, 0, List.of(0), many, 0))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new FactionState(
                        1, 0, 400, List.of(1L), List.of(0L), List.of(0L), 5, 20, 0, List.of(0), List.of(), 256))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRefusalForWantOfResourcesCarriesTheMissingAmounts() {
        List<Long> missing = new ArrayList<>();
        for (int r = 0; r < Feedback.MAX_MISSING; r++) {
            missing.add(Long.MAX_VALUE);
        }
        Feedback widest = new Feedback(
                Integer.MAX_VALUE, CommandOutcome.REJECTED, RejectReason.NOT_ENOUGH_RESOURCES, 0, 300, missing);
        assertThat(size(FeedbackMsg.WIRE, widest)).isLessThanOrEqualTo(FeedbackMsg.WIRE.maxSize());
        assertThat(roundTrip(FeedbackMsg.WIRE, widest)).isEqualTo(widest);
        Feedback some = new Feedback(
                4, CommandOutcome.REJECTED, RejectReason.NOT_ENOUGH_RESOURCES, 0, 1, List.of(0L, 35_000L, 0L, 0L));
        assertThat(roundTrip(FeedbackMsg.WIRE, some)).isEqualTo(some);
    }

    @Test
    void aGatherRoundTripsWithinItsSize() {
        Gather widest = new Gather(
                UnitSet.of(java.util.stream.IntStream.range(0, UnitSet.MAX_SIZE)
                        .map(k -> Integer.MAX_VALUE - k)
                        .toArray()),
                Integer.MIN_VALUE,
                Integer.MAX_VALUE,
                Integer.MIN_VALUE,
                QueueMode.PUSH_FRONT);
        assertThat(roundTrip(COMMANDS, widest)).isEqualTo(widest);
        assertThat(size(Gather.WIRE, widest)).isLessThanOrEqualTo(Gather.WIRE.maxSize());
    }

    @Test
    void aGrantRoundTrips() {
        Grant grant = new Grant(new FactionSlot(3), "stone", Grant.MAX);
        assertThat(roundTrip(COMMANDS, grant)).isEqualTo(grant);
        assertThat(size(Grant.WIRE, grant)).isLessThanOrEqualTo(Grant.WIRE.maxSize());
    }

    private static <P extends DebugFeedMsg.Payload> void assertWidest(DebugFeedMsg widest, WireCodec<P> payload) {
        assertThat(size(DebugFeedMsg.WIRE, widest))
                .as("the widest %s", widest.layer())
                .isEqualTo(1 + 9 + payload.maxSize());
        assertThat(roundTrip(DebugFeedMsg.WIRE, widest)).isEqualTo(widest);
    }

    /** CAM-05: a mode switch round-trips at its fixed size. */
    @Test
    void aModeSwitchRoundTripsAtItsSize() {
        ModeSwitch down = new ModeSwitch(true, -120.5, 3_000.25);
        assertThat(size(ModeSwitch.WIRE, down)).isEqualTo(ModeSwitch.WIRE.maxSize());
        assertThat(roundTrip(ModeSwitch.WIRE, down)).isEqualTo(down);
        assertThat(roundTrip(ModeSwitch.WIRE, ModeSwitch.BACK)).isEqualTo(ModeSwitch.BACK);
    }

    @Test
    void anFxBatchRoundTripsWithinItsCap() {
        Fx one = new Fx(7, List.of(Fx.Event.at(FxKind.UNIT_HIT, 12.5, -3.25, 200)));
        assertThat(size(Fx.WIRE, one)).isEqualTo(1 + 1 + 1 + 2 + 1 + 2);
        assertThat(roundTrip(Fx.WIRE, one)).isEqualTo(one);
        Fx.Event widest =
                new Fx.Event(FxKind.BLOCK_BREAK, Fx.MAX_EIGHTHS, Integer.MIN_VALUE, Fx.MAX_EIGHTHS, Integer.MIN_VALUE);
        Fx full = new Fx(Integer.MAX_VALUE, java.util.Collections.nCopies(Fx.MAX_EVENTS, widest));
        assertThat(size(Fx.WIRE, full)).isEqualTo(5 + 1 + Fx.MAX_EVENTS * 15); // the widest old event
        assertThat(roundTrip(Fx.WIRE, full)).isEqualTo(full);
        assertThatThrownBy(() -> new Fx(1, java.util.Collections.nCopies(Fx.MAX_EVENTS + 1, widest)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Fx.Event(FxKind.UNIT_HIT, -1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Fx.Event(FxKind.UNIT_HIT, 0, 0, 0, 3))
                .as("a unit's event carries no datum")
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** CMB-04: a shot event carries its arc's other end and flight time; the worst case is its own payload. */
    @Test
    void aShotEventRoundTripsAndTheWorstSixtyFourFitTheMaxSize() {
        Fx.Event shot = Fx.Event.shot(FxKind.SHOT_LAUNCH, 12.5, 66.25, 200, 30.125, 64, 210.5, 7);
        Fx one = new Fx(7, List.of(shot));
        assertThat(roundTrip(Fx.WIRE, one)).isEqualTo(one);
        assertThat(size(Fx.WIRE, one)).isEqualTo(1 + 1 + 1 + 2 + 2 + 2 + 2 + 2 + 2 + 1); // both ys are two-byte zigzags
        Fx.Event widest = new Fx.Event(
                FxKind.SHOT_LAUNCH,
                Fx.MAX_EIGHTHS,
                Integer.MIN_VALUE,
                Fx.MAX_EIGHTHS,
                0,
                Fx.MAX_EIGHTHS,
                Integer.MIN_VALUE,
                Fx.MAX_EIGHTHS,
                Fx.MAX_FLIGHT_TICKS,
                Fx.MAX_SPLASH_BLOCKS);
        Fx full = new Fx(Integer.MAX_VALUE, java.util.Collections.nCopies(Fx.MAX_EVENTS, widest));
        assertThat(size(Fx.WIRE, full)).isEqualTo(Fx.WIRE.maxSize()).isEqualTo(5 + 1 + Fx.MAX_EVENTS * 24);
        assertThat(roundTrip(Fx.WIRE, full)).isEqualTo(full);
        assertThat(Fx.Event.shot(FxKind.SHOT_IMPACT, -3, 0, 99999, 0, 0, 0, 1))
                .extracting(Fx.Event::x8, Fx.Event::z8)
                .containsExactly(0, Fx.MAX_EIGHTHS);
    }

    /** CMB-15: a launch carries its splash radius in blocks, 0 for every arrow, and an arrow's bytes stay as they were. */
    @Test
    void aLaunchCarriesItsSplashRadiusAndAnArrowCostsNoMoreThanBefore() {
        Fx.Event arrow = Fx.Event.shot(FxKind.SHOT_LAUNCH, 12.5, 66.25, 200, 30.125, 64, 210.5, 7);
        Fx.Event boulder = Fx.Event.shot(FxKind.SHOT_LAUNCH, 12.5, 66.25, 200, 30.125, 64, 210.5, 7, 3);
        assertThat(arrow.splash()).isZero();
        assertThat(boulder.splash()).isEqualTo(3);
        Fx both = new Fx(7, List.of(arrow, boulder));
        assertThat(roundTrip(Fx.WIRE, both)).isEqualTo(both);
        assertThat(roundTrip(Fx.WIRE, both).events().get(1).splash()).isEqualTo(3);
        assertThat(size(Fx.WIRE, new Fx(7, List.of(boulder)))).isEqualTo(size(Fx.WIRE, new Fx(7, List.of(arrow))) + 1);
        assertThat(roundTrip(
                                Fx.WIRE,
                                new Fx(7, List.of(Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, 8191, 255))))
                        .events()
                        .get(0))
                .extracting(Fx.Event::flightTicks, Fx.Event::splash)
                .containsExactly(8191, 255);
        assertThatThrownBy(() -> Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, 5, Fx.MAX_SPLASH_BLOCKS + 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fx.Event.shot(FxKind.SHOT_IMPACT, 1, 1, 1, 2, 2, 2, 5, 3))
                .as("only a launch carries it")
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** CMB-15: a short-flight arrow is the pre-M14 bytes (the same length); a bare splash flag is malformed. */
    @Test
    void aShortArrowKeepsItsPreM14BytesAndABareSplashFlagIsMalformed() {
        Fx arrow = new Fx(7, List.of(Fx.Event.shot(FxKind.SHOT_LAUNCH, 12.5, 66.25, 200, 30.125, 64, 210.5, 7)));
        byte[] bytes = WireCodec.encode(Fx.WIRE, arrow);
        // the pre-M14 length: header 3, origin 6, target 6, the flight in one byte (still one under 64 ticks)
        assertThat(bytes).hasSize(3 + 6 + 6 + 1);
        assertThat(bytes[bytes.length - 1])
                .as("flight 7 shifted past the clear flag")
                .isEqualTo((byte) 14);
        byte[] bare = bytes.clone();
        bare[bare.length - 1] = 15; // flight 7 with the flag and no splash after it
        byte[] flagged = Arrays.copyOf(bare, bare.length + 1); // a splash of 0 after the flag
        assertThatThrownBy(() -> WireCodec.decode(Fx.WIRE, flagged)).isInstanceOf(WireException.class);
    }

    @Test
    void shotEventsRejectBadFlightsAndOldKindsRejectPaths() {
        assertThatThrownBy(() -> Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, Fx.MAX_FLIGHT_TICKS + 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, Fx.MAX_FLIGHT_TICKS)
                        .flightTicks())
                .isEqualTo(16_383);
        assertThatThrownBy(() -> new Fx.Event(FxKind.UNIT_HIT, 0, 0, 0, 0, 1, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Fx.Event(FxKind.BLOCK_BREAK, 0, 0, 0, 5, 0, 0, 0, 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Fx.Event(FxKind.SHOT_IMPACT, 0, 0, 0, 1, 0, 0, 0, 3))
                .as("a shot carries no datum")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Fx.Event(FxKind.SHOT_IMPACT, 0, 0, 0, 0, Fx.MAX_EIGHTHS + 1, 0, 0, 3))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] bad =
                WireCodec.encode(Fx.WIRE, new Fx(1, List.of(Fx.Event.shot(FxKind.SHOT_LAUNCH, 1, 1, 1, 2, 2, 2, 1))));
        bad[bad.length - 1] = 0; // flight 0
        assertThatThrownBy(() -> WireCodec.decode(Fx.WIRE, bad)).isInstanceOf(RuntimeException.class);
        assertThat(WireCodec.encode(WireCodecs.FX_KIND, FxKind.SHOT_LAUNCH)).containsExactly(6);
        assertThat(WireCodec.encode(WireCodecs.FX_KIND, FxKind.SHOT_IMPACT)).containsExactly(7);
        assertThat(WireCodec.encode(WireCodecs.FX_KIND, FxKind.BELL)).containsExactly(8);
        assertThat(FxKind.BELL.carriesData() || FxKind.BELL.carriesPath()).isFalse();
        for (FxKind kind : FxKind.values()) {
            assertThat(roundTrip(WireCodecs.FX_KIND, kind)).isEqualTo(kind);
            assertThat(kind.carriesPath()).isEqualTo(kind == FxKind.SHOT_LAUNCH || kind == FxKind.SHOT_IMPACT);
            assertThat(kind.carriesPath() && kind.carriesData()).isFalse();
        }
        assertThatThrownBy(() -> WireCodec.decode(WireCodecs.FX_KIND, new byte[] {9}))
                .isInstanceOf(RuntimeException.class);
    }

    /**
     * AUD-04.2: the writer's whole budget in one tick, 64 placements of states with ids past the vanilla registry's, at
     * the far edge of a 512-block space, is one payload of at most {@value #FX_TICK_CAP} bytes.
     */
    @Test
    void aSixtyFourPlacementTickFitsTheFxCap() {
        List<Fx.Event> placed = new java.util.ArrayList<>();
        for (int k = 0; k < Fx.MAX_EVENTS; k++) {
            placed.add(Fx.Event.block(FxKind.BLOCK_PLACE, 511 - k % 8, 319, 511 - k / 8, 90_000 + k));
        }
        Fx tick = new Fx(1_000, placed);
        assertThat(size(Fx.WIRE, tick)).isLessThanOrEqualTo(FX_TICK_CAP);
        assertThat(roundTrip(Fx.WIRE, tick)).isEqualTo(tick);
        Fx crack = new Fx(1, List.of(Fx.Event.block(FxKind.BLOCK_CRACK, 3, 70, 4, -1)));
        assertThat(roundTrip(Fx.WIRE, crack)).isEqualTo(crack);
        assertThat(size(Fx.WIRE, crack)).isEqualTo(1 + 1 + 1 + 2 + 2 + 2 + 1);
    }

    /** AUD-04.2's cap for one tick's world fx to one viewer: 64 placements in under a kilobyte. */
    private static final int FX_TICK_CAP = 1_000;

    /** CMB-10: a building with an open capture carries a byte per faction; the widest state stays within its cap. */
    @Test
    void aBuildingStateWithCaptureSharesRoundTripsWithinItsCap() {
        List<Integer> queue = List.of(6, 6, 6, 6, 6, 6, 6, 6);
        List<Integer> shares = new ArrayList<>(Collections.nCopies(BuildingState.MAX_CAPTURE_FACTIONS - 1, 255));
        shares.add(1);
        List<BuildingState.Entry> widest = new ArrayList<>();
        for (int k = 0; k < BuildingState.MAX_BUILDINGS; k++) {
            widest.add(new BuildingState.Entry(
                    Integer.MAX_VALUE - k,
                    Integer.MAX_VALUE,
                    Integer.MAX_VALUE,
                    Integer.MIN_VALUE,
                    Integer.MIN_VALUE,
                    3,
                    Integer.MIN_VALUE,
                    15,
                    Integer.MAX_VALUE,
                    255,
                    true,
                    queue,
                    true,
                    Integer.MIN_VALUE,
                    Integer.MIN_VALUE,
                    Integer.MAX_VALUE,
                    Integer.MAX_VALUE - 1,
                    Integer.MAX_VALUE,
                    true,
                    Collections.nCopies(queue.size(), TrainBatch.MOST),
                    shares));
        }
        BuildingState state = new BuildingState(Integer.MAX_VALUE, Long.MAX_VALUE, widest);
        byte[] bytes = WireCodec.encode(BuildingState.WIRE, state);
        assertThat(WireCodec.decode(BuildingState.WIRE, bytes)).isEqualTo(state);
        assertThat(bytes.length).isLessThanOrEqualTo(BuildingState.WIRE.maxSize());
        assertThat(BuildingState.WIRE.maxSize())
                .as("building_state's cap: the old 115 bytes an entry and a count and 16 shares")
                .isEqualTo(5 + 10 + 2 + BuildingState.MAX_BUILDINGS * (115 + 1 + BuildingState.MAX_CAPTURE_FACTIONS));
    }

    @Test
    void aBuildingWithoutACaptureCostsNoByteMore() {
        BuildingState.Entry plain = new BuildingState.Entry(
                1, 2, 0, 3, 4, 0, 5, 2, 0, 255, false, List.of(), false, 0, 0, 0, -1, 0, false, List.of());
        BuildingState.Entry taken = new BuildingState.Entry(
                1,
                2,
                0,
                3,
                4,
                0,
                5,
                2,
                0,
                255,
                false,
                List.of(),
                false,
                0,
                0,
                0,
                -1,
                0,
                false,
                List.of(),
                List.of(140, 115));
        int without = WireCodec.encode(BuildingState.WIRE, new BuildingState(1, 1, List.of(plain))).length;
        byte[] with = WireCodec.encode(BuildingState.WIRE, new BuildingState(1, 1, List.of(taken)));
        assertThat(with.length).as("a count and a byte a faction").isEqualTo(without + 3);
        assertThat(WireCodec.decode(BuildingState.WIRE, with).buildings().get(0).captureShare(1))
                .isEqualTo(115);
    }

    @Test
    void captureSharesThatCannotBeWrittenOnlyOneWayAreRefused() {
        assertThatThrownBy(() -> new BuildingState.Entry(
                        1,
                        2,
                        0,
                        3,
                        4,
                        0,
                        5,
                        2,
                        0,
                        255,
                        false,
                        List.of(),
                        false,
                        0,
                        0,
                        0,
                        -1,
                        0,
                        false,
                        List.of(),
                        List.of(255, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BuildingState.Entry(
                        1,
                        2,
                        0,
                        3,
                        4,
                        0,
                        5,
                        2,
                        0,
                        255,
                        false,
                        List.of(),
                        false,
                        0,
                        0,
                        0,
                        -1,
                        0,
                        false,
                        List.of(),
                        List.of(256)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static <T> int size(WireCodec<T> codec, T value) {
        return WireCodec.encode(codec, value).length;
    }

    private static <T> T roundTrip(WireCodec<T> codec, T value) {
        return WireCodec.decode(codec, WireCodec.encode(codec, value));
    }
}
