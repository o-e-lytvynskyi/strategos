package dev.strategos.core.sim.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

final class HeightFieldTest {
    @Test
    void copiesColumnsAndKeepsTheirCoordinates() {
        int[] tops = {1, 2, 3, 4, 5, 6};
        HeightField field = new HeightField(2, 3, 10, tops);
        tops[0] = 9;
        assertThat(field.width()).isEqualTo(2);
        assertThat(field.depth()).isEqualTo(3);
        assertThat(field.height()).isEqualTo(10);
        assertThat(field.groundTop(0, 0)).isEqualTo(1);
        assertThat(field.groundTop(1, 0)).isEqualTo(2);
        assertThat(field.groundTop(0, 2)).isEqualTo(5);
        assertThat(field.groundTop(1, 2)).isEqualTo(6);
    }

    @Test
    void rejectsInvalidDimensionsColumnCountAndMissingHeadroom() {
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(0, 1, 8, new int[0]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, -1, 8, new int[0]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(513, 1, 8, new int[513]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, 513, 8, new int[513]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, 1, 3, new int[1]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, 1, 129, new int[1]));
        assertThat(new HeightField(1, 1, 128, new int[] {124}).height()).isEqualTo(128);
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(2, 2, 8, new int[3]));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, 1, 8, new int[] {-1}));
        assertThatIllegalArgumentException().isThrownBy(() -> new HeightField(1, 1, 8, new int[] {5}));
        assertThat(new HeightField(1, 1, 8, new int[] {4}).groundTop(0, 0)).isEqualTo(4);
    }

    @Test
    void checksEachCoordinateInsteadOfAliasingTheNextRow() {
        HeightField field = new HeightField(2, 3, 8, new int[6]);
        assertThatThrownBy(() -> field.groundTop(-1, 1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> field.groundTop(2, 0)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> field.groundTop(0, -1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> field.groundTop(0, 3)).isInstanceOf(IndexOutOfBoundsException.class);
    }
}
