package dev.strategos.mod.server.body;

import static org.assertj.core.api.Assertions.assertThat;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.junit.jupiter.api.Test;

/** CORE-09 (M13 §2.6): the duplicate-handle scan behind {@link BodyInvariant#onePerHandle}. */
class BodyInvariantTest {
    @Test
    void distinctHandlesAreNoDuplicates() {
        assertThat(BodyInvariant.duplicates(IntArrayList.of(3, 1, 2))).isEmpty();
        assertThat(BodyInvariant.duplicates(new IntArrayList())).isEmpty();
    }

    @Test
    void aRepeatedHandleIsReportedOnceAscending() {
        assertThat(BodyInvariant.duplicates(IntArrayList.of(7, 2, 7, 5, 2, 7))).containsExactly(2, 7);
    }

    @Test
    void checksAreOffUntilATestEnablesThem() {
        assertThat(BodyInvariant.checksEnabled()).isFalse();
    }
}
