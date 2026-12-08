package dev.strategos.mod.server.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.Skirmishes;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/** MATCH-02: the options of {@code /strategos skirmish <map> [level=…] [visibility=…] …} make a setup of the defaults. */
class SkirmishOptionsTest {
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("strategos", "first_skirmish");

    @Test
    void noOptionsAreTheDefaultsOnTheGivenMap() {
        assertThat(MatchCommands.setup(MAP, "")).isEqualTo(SkirmishSetup.DEFAULTS);
        assertThat(MatchCommands.setup(MAP, "   ")).isEqualTo(SkirmishSetup.DEFAULTS);
    }

    @Test
    void eachOptionSetsItsFieldAndKeepsTheRest() {
        SkirmishSetup s = MatchCommands.setup(MAP, "level=hard visibility=revealed");
        assertThat(s.level()).isEqualTo(Level.HARD);
        assertThat(s.visibility()).isEqualTo(Visibility.REVEALED);
        assertThat(s.resources()).isEqualTo(StartResources.MAP);
        assertThat(s.populationCap()).isEqualTo(150);
        SkirmishSetup t = MatchCommands.setup(MAP, " resources=LOW  population=75 level=Easy ");
        assertThat(t.resources()).isEqualTo(StartResources.LOW);
        assertThat(t.populationCap()).isEqualTo(75);
        assertThat(t.level()).isEqualTo(Level.EASY);
        assertThat(t.map()).isEqualTo("strategos:first_skirmish");
    }

    @Test
    void dayNightIsOffByDefaultAndSetByOnOrOff() {
        assertThat(MatchCommands.setup(MAP, "").dayNight()).isFalse();
        assertThat(MatchCommands.setup(MAP, "daynight=on level=easy").dayNight())
                .isTrue();
        assertThat(MatchCommands.setup(MAP, "daynight=OFF").dayNight()).isFalse();
        assertThatThrownBy(() -> MatchCommands.setup(MAP, "daynight=maybe")).isInstanceOf(MatchRefusedException.class);
        assertThatThrownBy(() -> MatchCommands.setup(MAP, "daynight")).isInstanceOf(MatchRefusedException.class);
    }

    @Test
    void badOptionsAreRefusedNotThrownRaw() {
        for (String bad : new String[] {
            "level=insane",
            "visibility=",
            "level",
            "population=abc",
            "population=49",
            "population=201",
            "population=99999999999",
            "colour=red",
            "resources=lots",
            "civ=",
            "civ=Settlers",
            "civ=t:a,",
            "civ=t:a,,t:b"
        }) {
            assertThatThrownBy(() -> MatchCommands.setup(MAP, bad)).as(bad).isInstanceOf(MatchRefusedException.class);
        }
    }

    @Test
    void civIsOneIdForEverySlotOrOnePerSlot() {
        assertThat(MatchCommands.setup(MAP, "civ=t:lean").civs()).containsExactly(new CivId("t:lean"));
        SkirmishSetup two = MatchCommands.setup(MAP, "level=hard civ=strategos:default,t:lean");
        assertThat(two.civs()).containsExactly(CivId.DEFAULT, new CivId("t:lean"));
        assertThat(two.level()).isEqualTo(Level.HARD);
        assertThat(two.civ(1)).isEqualTo(new CivId("t:lean"));
        assertThat(MatchCommands.setup(MAP, "").civs()).isEqualTo(List.of());
    }

    @Test
    void areaOptionParsesAlongsideSkirmishOptions() {
        MatchCommands.SkirmishArgs args =
                MatchCommands.parseSkirmishArgs(MAP, "level=hard area=valley visibility=explored");
        assertThat(args.area()).isEqualTo("valley");
        assertThat(args.setup().level()).isEqualTo(Level.HARD);
        assertThat(args.setup().visibility()).isEqualTo(Visibility.EXPLORED);

        assertThatThrownBy(() -> MatchCommands.parseSkirmishArgs(MAP, "area="))
                .isInstanceOf(MatchRefusedException.class);
        assertThatThrownBy(() -> MatchCommands.parseSkirmishArgs(MAP, "area=a area=b"))
                .isInstanceOf(MatchRefusedException.class);
    }

    @Test
    void areaStartsPlacesHumanAtCommanderAndSpreadsAiInsideMask() {
        // L-shape mask in an 8x8 chunk box: cx < 2 || cz < 2.
        AreaShape shape = new AreaShape(10, 20, ChunkMask.of(8, 8, (cx, cz) -> cx < 2 || cz < 2));
        double playerX = 10 * 16 + 12.5;
        double playerZ = 20 * 16 + 12.5; // inside chunk (0, 0)

        List<StartSlot> starts = Skirmishes.areaStarts(
                shape, List.of(), 2, playerX, 68.0, playerZ, -64, 319, (x, z, ref) -> OptionalInt.empty());
        assertThat(starts).hasSize(2);
        assertThat(starts.get(0).x()).isEqualTo(12);
        assertThat(starts.get(0).z()).isEqualTo(12);
        // Farthest mask chunk from (12, 12) in L-shape is (7, 1) -> (120, 24) or (1, 7) -> (24, 120); cx=1,cz=7 vs
        // cx=7,cz=1: distances from (12,12) are (108^2+12^2)=11808 vs (12^2+108^2)=11808; tie broken by lowest
        // chunk index (cx=1, cz=7 -> 1*8+7=15 < 7*8+1=57)!
        assertThat(starts.get(1).x()).isEqualTo(1 * 16 + 8);
        assertThat(starts.get(1).z()).isEqualTo(7 * 16 + 8);
        assertThat(shape.mask().containsBlock(starts.get(1).x(), starts.get(1).z()))
                .isTrue();
    }

    @Test
    void areaStartsTakeEachAiYFromTheAreasFloorAndCheckManifestStartsAgainstSlotZero() {
        AreaShape shape = new AreaShape(0, 0, ChunkMask.full(8, 8));
        double playerX = 12.5;
        double playerZ = 12.5;
        // the floor rises with x: Y 70 at x 0, +1 every 8 blocks
        Skirmishes.Floors floors = (x, z, ref) -> OptionalInt.of(70 + x / 8);
        List<StartSlot> manifest = List.of(
                new StartSlot(0, 0, 0, 0f),
                new StartSlot(20, 0, 20, 0f), // within 64 blocks of slot 0: dropped
                new StartSlot(100, 0, 20, 45f)); // far: kept, with the floor's Y
        List<StartSlot> starts = Skirmishes.areaStarts(shape, manifest, 3, playerX, 68.0, playerZ, -64, 319, floors);

        assertThat(starts.get(0).y()).as("the commander's own Y").isEqualTo(68);
        StartSlot dropped = starts.get(1);
        assertThat(dropped.x())
                .as("a manifest start near slot 0 falls back to the spread")
                .isNotEqualTo(20);
        assertThat(dropped.y()).isEqualTo(70 + dropped.x() / 8);
        assertThat(starts.get(2).x()).isEqualTo(100);
        assertThat(starts.get(2).z()).isEqualTo(20);
        assertThat(starts.get(2).y()).isEqualTo(70 + 100 / 8);
    }

    @Test
    void areaStartsFallBackToTheCommandersYWhereTheAreaHasNoFloor() {
        AreaShape shape = new AreaShape(0, 0, ChunkMask.full(8, 8));
        List<StartSlot> starts = Skirmishes.areaStarts(
                shape, List.of(), 2, 12.5, 68.0, 12.5, -64, 319, (x, z, ref) -> OptionalInt.empty());
        assertThat(starts.get(1).y()).isEqualTo(68);
    }
}
