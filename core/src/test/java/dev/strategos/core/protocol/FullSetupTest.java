package dev.strategos.core.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.protocol.FullSetup.AiChoice;
import dev.strategos.core.protocol.FullSetup.MapKind;
import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.MapGeneratorVersion;
import dev.strategos.core.shared.Victory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FullSetupTest {
    private static final List<Integer> TEAMS = List.of(0, 1, 1, 3);
    private static final List<AiChoice> AI = List.of(
            new AiChoice(Level.HARD, Optional.of("aggressive")),
            new AiChoice(Level.EASY, Optional.of("defensive")),
            new AiChoice(Level.NORMAL, Optional.empty()));

    @Test
    void eachMapSizeVictoryAndSeedRoundTrips() {
        SkirmishSetup base = base(List.of(new CivId("test:human"), CivId.DEFAULT, new CivId("test:ai"), CivId.DEFAULT));
        for (MapKind kind : MapKind.values()) {
            for (int size : new int[] {256, 384, 512}) {
                List<Victory> victories = List.of(
                        Victory.NONE,
                        Victory.CONQUEST,
                        Victory.CIVIC_CENTRE,
                        Victory.WONDER,
                        Victory.REGICIDE,
                        Victory.RELICS,
                        Victory.of(Victory.Flag.CONQUEST, Victory.Flag.WONDER),
                        Victory.of(Victory.Flag.CONQUEST, Victory.Flag.REGICIDE),
                        Victory.of(Victory.Flag.CONQUEST, Victory.Flag.WONDER, Victory.Flag.REGICIDE));
                for (Victory victory : victories) {
                    for (long seed : new long[] {0, -1, 1L << 45, Long.MIN_VALUE, Long.MAX_VALUE}) {
                        assertRoundTrips(new FullSetup(base, kind, size, seed, 4, victory, TEAMS, AI));
                    }
                }
            }
        }
        assertRoundTrips(FullSetup.DEFAULTS);
        assertThat(FullSetup.DEFAULTS.size()).isEqualTo(384);
        assertThat(FullSetup.DEFAULTS.generatorVersion()).isEqualTo(MapGeneratorVersion.CURRENT);
        assertThat(FullSetup.DEFAULTS.ai()).containsExactly(new AiChoice(Level.NORMAL, Optional.empty()));
        for (List<CivId> civs :
                List.of(List.<CivId>of(), List.of(CivId.DEFAULT), List.of(CivId.DEFAULT, CivId.DEFAULT))) {
            for (String id : List.of("balanced", "aggressive", "defensive", "economic")) {
                assertRoundTrips(new FullSetup(
                        base(civs),
                        MapKind.MAINLAND,
                        256,
                        42,
                        2,
                        Victory.CIVIC_CENTRE,
                        List.of(0, 1),
                        List.of(new AiChoice(Level.EASY, Optional.of(id)))));
            }
        }
    }

    @Test
    void everyLevelAndPersonalityCombinationKeepsItsVersionOneCodes() {
        List<Level> levels = List.of(Level.EASY, Level.NORMAL, Level.HARD, Level.VERY_EASY, Level.VERY_HARD);
        List<String> personalities = List.of("", "balanced", "aggressive", "defensive", "economic");
        assertThat(FullSetup.personalityIds()).containsExactlyElementsOf(personalities.subList(1, 5));
        for (int level = 0; level < levels.size(); level++) {
            for (int personality = 0; personality < personalities.size(); personality++) {
                AiChoice choice = new AiChoice(
                        levels.get(level),
                        Optional.of(personalities.get(personality)).filter(id -> !id.isEmpty()));
                var setup = new FullSetup(
                        base(List.of()), MapKind.AUTHORED, 384, 0, 2, Victory.NONE, List.of(0, 1), List.of(choice));
                byte[] bytes = assertRoundTrips(setup);
                assertThat(bytes[0]).isEqualTo((byte) 1);
                assertThat(bytes[bytes.length - 2]).isEqualTo((byte) level);
                assertThat(bytes[bytes.length - 1]).isEqualTo((byte) personality);
            }
        }
    }

    @Test
    void listsAreOrderedImmutableAndIsolateEachSlot() {
        List<Integer> mutableTeams = new ArrayList<>(TEAMS);
        List<AiChoice> mutableAi = new ArrayList<>(AI);
        FullSetup setup =
                new FullSetup(base(List.of()), MapKind.RIVER, 384, 12, 4, Victory.NONE, mutableTeams, mutableAi);
        Collections.reverse(mutableTeams);
        Collections.reverse(mutableAi);
        assertThat(setup.teams()).containsExactlyElementsOf(TEAMS);
        assertThat(setup.ai()).containsExactlyElementsOf(AI);
        assertThatThrownBy(() -> setup.teams().set(0, 1)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> setup.ai().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsInvalidSlotsAndMapByteLengths() {
        for (int count : new int[] {-1, 0, 1, 3, 5, Integer.MAX_VALUE}) {
            assertThatThrownBy(() ->
                            new FullSetup(base(List.of()), MapKind.FOREST, 512, 12, count, Victory.CONQUEST, TEAMS, AI))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (int size : new int[] {-1, 0, 255, 257, 513}) {
            assertThatThrownBy(() ->
                            new FullSetup(base(List.of()), MapKind.FOREST, size, 12, 4, Victory.CONQUEST, TEAMS, AI))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (List<Integer> teams : List.of(List.of(0, 1), List.of(-1, 1, 2, 3), List.of(0, 1, 2, 4))) {
            assertThatThrownBy(() ->
                            new FullSetup(base(List.of()), MapKind.FOREST, 512, 12, 4, Victory.CONQUEST, teams, AI))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new FullSetup(
                        base(List.of()), MapKind.FOREST, 512, 12, 4, Victory.CONQUEST, TEAMS, AI.subList(0, 2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FullSetup(
                        base(List.of(CivId.DEFAULT, CivId.DEFAULT)),
                        MapKind.FOREST,
                        512,
                        12,
                        4,
                        Victory.CONQUEST,
                        TEAMS,
                        AI))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiChoice(Level.HARD, Optional.of("unknown")))
                .isInstanceOf(IllegalArgumentException.class);
        for (String map : List.of("no_namespace", "X:path", "x:", "x:no space", "x:é", "x:" + (char) 0xD800)) {
            SkirmishSetup invalid = new SkirmishSetup(map, Level.HARD, StartResources.HIGH, 200, Visibility.REVEALED);
            assertThatThrownBy(() -> new FullSetup(invalid, MapKind.FOREST, 512, 12, 4, Victory.CONQUEST, TEAMS, AI))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsUnsupportedGeneratorVersions() {
        for (int version : new int[] {-1, 0, 1, MapGeneratorVersion.CURRENT + 1, 256}) {
            assertThatThrownBy(() -> new FullSetup(
                            base(List.of()), MapKind.FOREST, 512, 12, version, 4, Victory.CONQUEST, TEAMS, AI))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("generator version");
        }
    }

    @Test
    void authoredMapsPreserveUnusedGeneratorVersionsWithinTheWireByte() {
        for (int version : new int[] {0, 255}) {
            FullSetup authored =
                    new FullSetup(base(List.of()), MapKind.AUTHORED, 384, 12, version, 4, Victory.CONQUEST, TEAMS, AI);
            assertRoundTrips(authored);
        }
        for (int version : new int[] {-1, 256}) {
            assertThatThrownBy(() -> new FullSetup(
                            base(List.of()), MapKind.AUTHORED, 384, 12, version, 4, Victory.CONQUEST, TEAMS, AI))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("generator version");
        }
    }

    @Test
    void packetBoundFitsTheMaximumAndRejectsEveryTruncation() {
        CivId maxCiv = new CivId("x:" + "c".repeat(CivId.MAX_BYTES - 2));
        SkirmishSetup base = new SkirmishSetup(
                "x:" + "p".repeat(126),
                Level.HARD,
                StartResources.HIGH,
                200,
                Visibility.REVEALED,
                Collections.nCopies(4, maxCiv),
                true,
                true);
        FullSetup setup = new FullSetup(base, MapKind.FOREST, 512, Long.MIN_VALUE, 4, Victory.NONE, TEAMS, AI);
        byte[] encoded = assertRoundTrips(setup);
        assertThat(encoded).hasSize(FullSetup.WIRE.maxSize());
        assertThat(encoded.length).isLessThan(4096);
        for (int length = 0; length < encoded.length; length++) {
            assertRejected(Arrays.copyOf(encoded, length));
        }
        assertRejected(new byte[FullSetup.WIRE.maxSize() + 1]);
        byte[] defaults = WireCodec.encode(FullSetup.WIRE, FullSetup.DEFAULTS);
        assertRejected(Arrays.copyOf(defaults, defaults.length + 1));
    }

    @Test
    void rejectsUnknownCodesExcessiveLengthsAndWrongCountsInTheRealCodec() {
        byte[] valid = new WireWriter()
                .writeByte(1)
                .writeByte(1)
                .writeByte(0)
                .writeLong(42)
                .writeByte(MapGeneratorVersion.CURRENT)
                .writeByte(2)
                .writeByte(0)
                .writeString("x:y", 128)
                .writeByte(1)
                .writeByte(2)
                .writeVarInt(100)
                .writeByte(2)
                .writeBoolean(false)
                .writeByte(0)
                .writeByte(2)
                .writeByte(0)
                .writeByte(1)
                .writeByte(1)
                .writeByte(2)
                .writeByte(0)
                .toByteArray();
        assertThat(WireCodec.decode(FullSetup.WIRE, valid))
                .isEqualTo(new FullSetup(
                        new SkirmishSetup("x:y", Level.NORMAL, StartResources.HIGH, 100, Visibility.REVEALED),
                        MapKind.MAINLAND,
                        256,
                        42,
                        2,
                        Victory.CONQUEST,
                        List.of(0, 1),
                        List.of(new AiChoice(Level.HARD, Optional.empty()))));
        byte[] withHero = valid.clone();
        withHero[22] = 2;
        assertThat(WireCodec.decode(FullSetup.WIRE, withHero).base().commanderHero())
                .isTrue();
        assertThat(WireCodec.decode(FullSetup.WIRE, withHero).base().dayNight()).isFalse();
        byte[] combined = valid.clone();
        combined[13] = (byte) 0x85; // CONQUEST | WONDER
        assertThat(WireCodec.decode(FullSetup.WIRE, combined).victory())
                .isEqualTo(Victory.of(Victory.Flag.CONQUEST, Victory.Flag.WONDER));
        byte[] legacyWonder = valid.clone();
        legacyWonder[13] = 3;
        assertThat(WireCodec.decode(FullSetup.WIRE, legacyWonder).victory()).isEqualTo(Victory.WONDER);
        byte[] legacyRegicide = valid.clone();
        legacyRegicide[13] = 4;
        assertThat(WireCodec.decode(FullSetup.WIRE, legacyRegicide).victory()).isEqualTo(Victory.REGICIDE);
        byte[] legacyRelics = valid.clone();
        legacyRelics[13] = 5;
        assertThat(WireCodec.decode(FullSetup.WIRE, legacyRelics).victory()).isEqualTo(Victory.RELICS);
        byte[] legacySites = valid.clone();
        legacySites[13] = 6;
        assertThat(WireCodec.decode(FullSetup.WIRE, legacySites).victory()).isEqualTo(Victory.SITES);
        byte[][] changes = {
            {0, 2}, // version
            {1, 5}, // map kind
            {2, 3}, // size code
            {11, 0}, // generator version
            {11, 1}, // legacy generator version
            {12, 3}, // player count
            {13, 7}, // victory
            {13, (byte) 0x80}, // empty victory flag mask must use NONE (2)
            {13, (byte) 0x81}, // single-flag victory must use legacy code (0..6)
            {14, (byte) 0x81, 1}, // 129-byte map (varint)
            {15, (byte) 0xFF}, // malformed UTF-8 in map
            {15, 'X'}, // invalid resource id
            {18, 99}, // base level
            {19, 3}, // starting resources
            {20, 49}, // population
            {21, 3}, // visibility
            {22, 16}, // setup flags (day-night | commander-hero | open diplomacy | shared vision)
            {23, 4}, // civilisation count exceeds the two slots
            {23, 1, 49}, // 49-byte civilisation id
            {24, 4}, // team count
            {25, 2}, // team id
            {27, 2}, // computer count
            {28, 99}, // computer level
            {29, 5}, // personality
        };
        for (byte[] change : changes) {
            byte[] malformed = valid.clone();
            System.arraycopy(change, 1, malformed, change[0], change.length - 1);
            assertRejected(malformed);
        }
    }

    private static SkirmishSetup base(List<CivId> civs) {
        return new SkirmishSetup(
                SkirmishSetup.TEAM_SKIRMISH, Level.HARD, StartResources.HIGH, 200, Visibility.REVEALED, civs, true);
    }

    private static byte[] assertRoundTrips(FullSetup setup) {
        byte[] encoded = WireCodec.encode(FullSetup.WIRE, setup);
        assertThat(WireCodec.decode(FullSetup.WIRE, encoded)).isEqualTo(setup);
        return encoded;
    }

    private static void assertRejected(byte[] bytes) {
        assertThatThrownBy(() -> WireCodec.decode(FullSetup.WIRE, bytes)).isInstanceOf(WireException.class);
    }
}
