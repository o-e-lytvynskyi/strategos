package dev.strategos.mod.client;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** CMB-15: the catapult's arm is folded while packed, up once unpacked, and kicks only on a shot of an unpacked one. */
class CatapultPoseTest {
    @Test
    void theArmIsFoldedPackedAndRaisedUnpacked() {
        assertThat(CatapultPose.arm(0F, 0F)).isEqualTo(CatapultPose.FOLDED);
        assertThat(CatapultPose.arm(1F, 0F)).isEqualTo(CatapultPose.RAISED);
        assertThat(CatapultPose.arm(0.5F, 0F)).isBetween(CatapultPose.RAISED, CatapultPose.FOLDED);
        assertThat(CatapultPose.arm(-3F, 0F)).as("clamped").isEqualTo(CatapultPose.FOLDED);
        assertThat(CatapultPose.arm(9F, 0F)).as("clamped").isEqualTo(CatapultPose.RAISED);
    }

    @Test
    void aShotKicksTheRaisedArmAndLeavesAFoldedOneAlone() {
        assertThat(CatapultPose.arm(1F, 0.5F)).isEqualTo(CatapultPose.RAISED + CatapultPose.KICK);
        assertThat(CatapultPose.arm(1F, 1F))
                .as("the swing's end is back at rest")
                .isEqualTo(CatapultPose.RAISED, org.assertj.core.data.Offset.offset(1e-5F));
        assertThat(CatapultPose.arm(0F, 0.5F))
                .as("a packed catapult cannot fire")
                .isEqualTo(CatapultPose.FOLDED);
        assertThat(CatapultPose.arm(0.5F, 0.5F)).as("nor one half way").isEqualTo(CatapultPose.arm(0.5F, 0F));
    }
}
