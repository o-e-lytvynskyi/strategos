package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.content.StartSlot;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

final class PlayerLayoutsTest {
    @Test
    void everyLayoutFitsAllSupportedArenasWithLevelClearanceAndDistinctStarts() {
        for (int size : new int[] {256, 384, 512}) {
            int[] tops = new int[size * size];
            Arrays.fill(tops, 7);
            HeightField field = new HeightField(size, size, 16, tops);
            for (int players : new int[] {2, 4}) {
                MapGenerationRequest request =
                        new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, size, -1, players);
                for (PlayerLayouts.Pattern pattern : PlayerLayouts.Pattern.values()) {
                    List<StartSlot> starts = PlayerLayouts.create(request, pattern, field);
                    assertThat(starts).hasSize(players);
                    assertThat(new HashSet<>(starts)).hasSize(players);
                    assertThat(PlayerLayouts.create(request, pattern, field)).isEqualTo(starts);
                    for (StartSlot start : starts) {
                        assertThat(start.x())
                                .isBetween(PlayerLayouts.CLEARANCE_RADIUS, size - 1 - PlayerLayouts.CLEARANCE_RADIUS);
                        assertThat(start.z())
                                .isBetween(PlayerLayouts.CLEARANCE_RADIUS, size - 1 - PlayerLayouts.CLEARANCE_RADIUS);
                        assertThat(start.y()).isEqualTo(8);
                        assertThat(starts)
                                .anyMatch(other ->
                                        other.x() == size - 1 - start.x() && other.z() == size - 1 - start.z());
                        for (StartSlot other : starts) {
                            if (!start.equals(other)) {
                                assertThat(Math.abs(start.x() - other.x()) > 2 * PlayerLayouts.CLEARANCE_RADIUS
                                                || Math.abs(start.z() - other.z()) > 2 * PlayerLayouts.CLEARANCE_RADIUS)
                                        .isTrue();
                            }
                        }
                    }
                    assertThatThrownBy(() -> starts.add(new StartSlot(0, 0, 0, 0)))
                            .isInstanceOf(UnsupportedOperationException.class);
                }
            }
        }
    }

    @Test
    void riverBanksAndOpposingLinesHaveDifferentOrientation() {
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.RIVER, 256, 0, 2);
        HeightField field = new HeightField(256, 256, 16, new int[256 * 256]);
        List<StartSlot> river = PlayerLayouts.create(request, PlayerLayouts.Pattern.RIVER, field);
        List<StartSlot> lines = PlayerLayouts.create(request, PlayerLayouts.Pattern.LINES, field);
        assertThat(river.get(0).x()).isLessThan(river.get(1).x());
        assertThat(Math.abs(river.get(0).z() - river.get(1).z())).isLessThanOrEqualTo(1);
        assertThat(lines.get(0).z()).isLessThan(lines.get(1).z());
        assertThat(Math.abs(lines.get(0).x() - lines.get(1).x())).isLessThanOrEqualTo(1);
    }

    @Test
    void rejectsMismatchedTerrainAndUnevenGroundAwayFromTheStartCenter() {
        MapGenerationRequest request = new MapGenerationRequest(MapGenerationRequest.Script.MAINLAND, 256, 0, 2);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PlayerLayouts.create(
                        request, PlayerLayouts.Pattern.CIRCLE, new HeightField(128, 256, 16, new int[128 * 256])));
        int[] tops = new int[256 * 256];
        HeightField flat = new HeightField(256, 256, 16, tops);
        StartSlot first = PlayerLayouts.create(request, PlayerLayouts.Pattern.CIRCLE, flat)
                .getFirst();
        tops[(first.z() + PlayerLayouts.CLEARANCE_RADIUS) * 256 + first.x() + PlayerLayouts.CLEARANCE_RADIUS] = 1;
        HeightField uneven = new HeightField(256, 256, 16, tops);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PlayerLayouts.create(request, PlayerLayouts.Pattern.CIRCLE, uneven));
    }
}
