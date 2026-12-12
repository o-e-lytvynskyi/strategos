package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.AbilityId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommandCodecTest {
    private static final Codec<Command> CODEC = CommandKinds.DEFAULT.codec();

    /** One command of every kind the default catalogue lists. */
    static List<Command> samples() {
        return List.of(
                new Move(UnitSet.of(3, 1, 2), new Vec2d(12.5, 8.5), QueueMode.REPLACE, 0),
                new Stop(UnitSet.of(5)),
                new SpawnUnits(TemplateSet.DEBUG_WALKER, new FactionSlot(1), new Vec2d(4, 8), 8, 2.0),
                new Attack(UnitSet.of(4, 6), 0x300007, QueueMode.QUEUE),
                new AttackMove(UnitSet.of(2), new Vec2d(30.25, 9), QueueMode.PUSH_FRONT),
                new Follow(UnitSet.of(1, 9), QueueMode.REPLACE),
                new Grant(new FactionSlot(1), "wood", 250),
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), -3, 40, 2),
                new Gather(UnitSet.of(7, 8), 12, -5, 300, QueueMode.QUEUE),
                new PlaceBuilding(
                        new TemplateId("strategos:building/house"), 40, 7, 1, UnitSet.of(2, 3), QueueMode.REPLACE),
                new Train(0x80003, new TemplateId("strategos:unit/worker")),
                new CancelTrain(0x80003, 4),
                new SetRally(UnitSet.of(0x80003, 0x80004), 30, 70, -2),
                new Reseed(0x80003),
                new Resign(new FactionSlot(1)),
                new RuleChange("victory", "civic_centre"),
                new AnnounceWave(40, -12, 600),
                new SetAi(new FactionSlot(1), "first_loop", "{}"),
                Build.replace(UnitSet.of(1, 2), 524_289),
                new CancelBuilding(524_290),
                new Demolish(524_291),
                new SetAutoReseed(524_293, true),
                new TrainBatch(524_292, new TemplateId("strategos:unit/infantry"), 5),
                new SpawnDeposit(new TemplateId("strategos:building/iron_mine"), 10, 12),
                new SetStance(UnitSet.of(3, 4), Stance.STAND_GROUND),
                new Garrison(UnitSet.of(3, 4), 0x80003),
                new Ungarrison(0x80003, UnitSet.of(3, 4)),
                new RingBell(0x80003),
                new AllClear(0x80003),
                new AttackSpread(UnitSet.of(3, 4), 0x300007, QueueMode.QUEUE),
                new Research(524_294, new TechId("strategos:gather_wood_1")),
                new SetControl(new PlayerSlot(2), true),
                new Capture(UnitSet.of(3, 4), 0x300007),
                new UpgradeBuilding(524_295),
                new PlaceWall(
                        new TemplateId("strategos:building/palisade"),
                        10,
                        -20,
                        42,
                        -20,
                        List.of(1, 5),
                        UnitSet.of(3, 4)),
                new UseAbility(UnitSet.of(1, 9), new AbilityId("heal"), Target.unit(0x300007), QueueMode.PUSH_FRONT),
                new Patrol(UnitSet.of(2, 6), List.of(new Vec2d(1.5, 2), new Vec2d(-30, 8.25)), QueueMode.QUEUE),
                new Guard(UnitSet.of(5), 0x80003, QueueMode.PUSH_FRONT),
                new FormationMove(UnitSet.of(2, 6), new Vec2d(40.5, -2), FormationShape.LINE, QueueMode.REPLACE),
                new DeleteUnits(UnitSet.of(3, 8, 1)),
                new SpawnTreasure(new TemplateId("strategos:treasure/iron_cache"), 17, -23, 255),
                new AttackGround(UnitSet.of(2, 4), 10, 64, -12, QueueMode.REPLACE),
                new PickUp(UnitSet.of(2, 4), 3, QueueMode.QUEUE),
                new SpawnRelics(List.of(new SpawnRelics.Cell(12, -7), new SpawnRelics.Cell(40, 90)), 3),
                new SpawnSites(List.of(new SpawnSites.Cell(25, 33), new SpawnSites.Cell(70, 4)), 2),
                new Barter(new FactionSlot(1), 2, 0, 5),
                Trade.replace(UnitSet.of(0x100005, 0x100007), 0x200003),
                new SetRelation(new FactionSlot(1), new FactionSlot(0), SetRelation.NEUTRAL),
                new Tribute(new FactionSlot(1), new FactionSlot(0), 3, 500),
                new SpawnShoals(List.of(new SpawnShoals.Cell(25, 1, 33), new SpawnShoals.Cell(70, 0, 4)), 400),
                new Load(UnitSet.of(0x100005, 0x100007), 0x100009),
                new Unload(0x100009, 40, -3),
                new InstallScenario("{}"));
    }

    @Test
    void everyKindRoundTripsThroughJson() {
        assertThat(samples())
                .extracting(CommandKinds.DEFAULT::of)
                .containsExactlyElementsOf(CommandKinds.DEFAULT.all());
        for (Command command : samples()) {
            JsonElement json = CODEC.encodeStart(JsonOps.INSTANCE, command).getOrThrow();
            assertThat(json.getAsJsonObject().get("kind").getAsString())
                    .isEqualTo(CommandKinds.DEFAULT.of(command).id());
            assertThat(CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(command);
        }
    }

    /** UNIT-10: each shape of target is written and read as JSON; a point and none carry no handle. */
    @Test
    void anAbilityCommandRoundTripsThroughJsonWithEveryTargetShape() {
        for (Target target : List.of(Target.none(), Target.point(10.5, -3), Target.unit(0x300007))) {
            Command use = new UseAbility(UnitSet.of(3, 4), new AbilityId("charge"), target, QueueMode.QUEUE);
            JsonElement json = CODEC.encodeStart(JsonOps.INSTANCE, use).getOrThrow();
            assertThat(json.getAsJsonObject().get("kind").getAsString()).isEqualTo("strategos:use_ability");
            assertThat(CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(use);
        }
        JsonElement bad = JsonParser.parseString("{\"kind\":\"strategos:use_ability\",\"units\":[1],"
                + "\"ability\":\"Not An Id\",\"target\":{\"kind\":\"none\"},\"mode\":\"replace\"}");
        assertThat(CODEC.parse(JsonOps.INSTANCE, bad).error()).isPresent();
        JsonElement badTarget = JsonParser.parseString("{\"kind\":\"strategos:use_ability\",\"units\":[1],"
                + "\"ability\":\"charge\",\"target\":{\"kind\":\"sideways\"},\"mode\":\"replace\"}");
        assertThat(CODEC.parse(JsonOps.INSTANCE, badTarget).error()).isPresent();
    }

    @Test
    void readsTheWireFormat() {
        JsonElement json = JsonParser.parseString(
                "{\"kind\":\"strategos:move\",\"units\":[2,1],\"target\":{\"x\":1.5,\"z\":2.0},\"mode\":\"replace\",\"formation\":0}");
        assertThat(CODEC.parse(JsonOps.INSTANCE, json).getOrThrow())
                .isEqualTo(Move.replace(UnitSet.of(1, 2), new Vec2d(1.5, 2.0)));
    }

    /** ORD-05: an attack written before the force flag reads as not forced, in JSON and on the wire, and hashes the same. */
    @Test
    void anAttackWithoutTheForceFlagReadsAsNotForced() {
        JsonElement json =
                JsonParser.parseString("{\"kind\":\"strategos:attack\",\"units\":[1],\"target\":7,\"mode\":\"queue\"}");
        assertThat(CODEC.parse(JsonOps.INSTANCE, json).getOrThrow())
                .isEqualTo(new Attack(UnitSet.of(1), 7, QueueMode.QUEUE));
        Attack plain = new Attack(UnitSet.of(1), 7, QueueMode.QUEUE);
        Attack forced = new Attack(UnitSet.of(1), 7, QueueMode.QUEUE, true);
        byte[] bytes = WireCodec.encode(CommandKinds.DEFAULT.wireCodec(), plain);
        byte[] bytesForced = WireCodec.encode(CommandKinds.DEFAULT.wireCodec(), forced);
        assertThat(bytesForced).hasSameSizeAs(bytes);
        assertThat(bytes[bytes.length - 1]).as("the mode byte as before").isEqualTo((byte) 1);
        assertThat(WireCodec.decode(CommandKinds.DEFAULT.wireCodec(), bytesForced))
                .isEqualTo(forced);
        assertThat(WireCodec.decode(CommandKinds.DEFAULT.wireCodec(), bytes)).isEqualTo(plain);
        assertThat(CODEC.encodeStart(JsonOps.INSTANCE, forced)
                        .getOrThrow()
                        .getAsJsonObject()
                        .get("force"))
                .isNotNull();
        assertThat(forced).isNotEqualTo(plain);
    }

    @Test
    void anUnknownKindFailsNamingIt() {
        JsonElement json = JsonParser.parseString("{\"kind\":\"strategos:fly\",\"units\":[1]}");
        DataResult<Command> result = CODEC.parse(JsonOps.INSTANCE, json);
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("strategos:fly");
    }

    @Test
    void anUnknownQueueModeFailsNamingIt() {
        JsonElement json = JsonParser.parseString(
                "{\"kind\":\"strategos:move\",\"units\":[1],\"target\":{\"x\":0,\"z\":0},\"mode\":\"later\",\"formation\":0}");
        DataResult<Command> result = CODEC.parse(JsonOps.INSTANCE, json);
        assertThat(result.error()).isPresent();
        assertThat(result.error().get().message()).contains("later");
    }

    @Test
    void everyFormationShapeRoundTripsThroughStringCodec() {
        for (FormationShape shape : FormationShape.values()) {
            Command move = new FormationMove(UnitSet.of(2, 6), new Vec2d(40.5, -2), shape, QueueMode.REPLACE);
            JsonElement json = CODEC.encodeStart(JsonOps.INSTANCE, move).getOrThrow();
            assertThat(json.getAsJsonObject().get("shape").getAsString()).isEqualTo(shape.id());
            assertThat(CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).isEqualTo(move);
        }
        JsonElement bad = JsonParser.parseString(
                "{\"kind\":\"strategos:formation_move\",\"units\":[1],\"target\":{\"x\":0,\"z\":0},\"shape\":\"wedge\",\"mode\":\"replace\"}");
        assertThat(CODEC.parse(JsonOps.INSTANCE, bad).error()).isPresent();
    }
}
