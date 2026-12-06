package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SetAi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.WaveAnnounced;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.testkit.SimHarness;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AI-04.1 in L1 (M11 AI-12 extends it to the other plan types): a wave is announced at its muster's start naming a leave tick at least 30 seconds ahead; it musters at
 * a camp at least 40 blocks from the base's centre, marked by cosmetic blocks that come down when the wave leaves.
 */
class WaveTest {
    private record Placed(long tick, WorldEffect effect) {}

    @Test
    void announcedThirtySecondsAhead() {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 0, 20, 20, 6);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "wave", BattleBotTest.script(4, 0, "{}")));
        List<WaveAnnounced> announced = new ArrayList<>();
        long announcedAt = -1;
        long leftAt = -1;
        long waves = 0;
        List<Placed> blocks = new ArrayList<>();
        while (h.tick() < 1_500 && leftAt < 0) {
            TickOutputs out = h.step();
            for (var e : out.events()) {
                if (e instanceof WaveAnnounced w) {
                    announced.add(w);
                    announcedAt = h.tick();
                }
                if (e instanceof WorldEffect w) {
                    blocks.add(new Placed(h.tick(), w));
                }
            }
            if (BattleBotTest.bot(h).waves() > waves) {
                waves = BattleBotTest.bot(h).waves();
                leftAt = h.tick();
            }
        }
        assertThat(announced).as("one announcement").hasSize(1);
        WaveAnnounced w = announced.get(0);
        assertThat(w.leaves() - announcedAt)
                .as("ticks of warning: 30 seconds (the protocol's floor is lower, for the raid on Hard)")
                .isGreaterThanOrEqualTo(600);
        assertThat(leftAt).as("it left when announced, within a think").isBetween(w.leaves() - 1, w.leaves() + 20);
        assertThat(Math.hypot(w.x() - 13.5, w.z() - 13.5))
                .as("blocks from the centre")
                .isGreaterThanOrEqualTo(40);

        // the camp: a campfire between two banners, raised with the announcement
        List<Placed> fire = blocks.stream()
                .filter(p -> p.effect().state().startsWith("minecraft:campfire"))
                .toList();
        assertThat(fire).hasSize(1);
        assertThat(fire.get(0).tick()).isEqualTo(announcedAt);
        assertThat(blocks.stream().filter(p -> p.effect().state().contains("banner")))
                .as("two banners")
                .hasSize(2);
        assertThat(fire.get(0).effect().x()).isEqualTo(w.x());
        assertThat(fire.get(0).effect().z()).isEqualTo(w.z());
        // and taken down once it left
        long down = blocks.stream()
                .filter(p -> p.effect().removes()
                        && p.effect().x() == w.x()
                        && p.effect().z() == w.z())
                .mapToLong(Placed::tick)
                .findFirst()
                .orElse(-1);
        assertThat(down).as("the campfire's removal").isGreaterThanOrEqualTo(leftAt);
        assertThat(down - leftAt).isLessThanOrEqualTo(2);
    }

    /** The bot's script with the plans {@code plans} (and {@code early} soldiers past the reserve) added. */
    private static String withPlans(String plans, int early, int min) {
        String s = BattleBotTest.script(min, 0, "{}");
        return s.substring(0, s.length() - 1) + ",\"early\":" + early + ",\"plans\":" + plans + "}";
    }

    /** The ticks of warning of the first announcement of a bot with {@code script} and an exposed enemy storehouse. */
    private static long warning(String script) {
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnBuilding(
                        new dev.strategos.core.shared.TemplateId("strategos:building/storehouse"),
                        new FactionSlot(1),
                        60,
                        100,
                        0));
        h.step();
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 0, 20, 20, 8);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "plans", script));
        while (h.tick() < 3_000) {
            for (var e : h.step().events()) {
                if (e instanceof WaveAnnounced w) {
                    return w.leaves() - h.tick();
                }
            }
        }
        return -1;
    }

    @Test
    void aRaidOrARushOnEasyOrNormalIsAnnouncedThirtySecondsAheadToo() {
        String raid = "{\"raid\":{\"min\":4,\"max\":6,\"announce\":15,\"every\":10,\"retreat\":0.8},\"warn\":30}";
        String rush = "{\"rush\":{\"retreat\":0.5},\"warn\":45}";
        assertThat(warning(withPlans(raid, 0, 1_000))).as("a raid at Normal").isGreaterThanOrEqualTo(600);
        assertThat(warning(withPlans(rush, 1, 4)))
                .as("a rush, the first wave, with a level's promise above its 30 s")
                .isGreaterThanOrEqualTo(900);
        assertThat(warning(withPlans(raid.replace(",\"warn\":30", ""), 0, 1_000)))
                .as("a raid at Hard keeps its 15 seconds")
                .isBetween(300L, 599L);
    }

    @Test
    void aRaidsCampStandsThroughItsTelegraphAndComesDownWhenItLeaves() {
        String raid = "{\"raid\":{\"min\":4,\"max\":6,\"announce\":15,\"every\":10,\"retreat\":0.8}}";
        SimHarness h = BattleBotTest.ground(TemplateSet.builtin());
        h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnBuilding(
                        new dev.strategos.core.shared.TemplateId("strategos:building/storehouse"),
                        new FactionSlot(1),
                        60,
                        100,
                        0));
        h.step();
        BattleBotTest.spawn(h, BattleBotTest.SPEAR, 0, 20, 20, 8);
        h.submit(PlayerSlot.ADMIN, new SetAi(new FactionSlot(0), "plans", withPlans(raid, 0, 1_000)));
        WaveAnnounced announced = null;
        long raisedAt = -1;
        long downAt = -1;
        while (h.tick() < 4_000 && downAt < 0) {
            for (var e : h.step().events()) {
                if (e instanceof WaveAnnounced w && announced == null) {
                    announced = w;
                }
                if (e instanceof WorldEffect w && w.state().startsWith("minecraft:campfire")) {
                    raisedAt = h.tick();
                }
                if (e instanceof WorldEffect w
                        && w.removes()
                        && announced != null
                        && w.x() == announced.x()
                        && w.z() == announced.z()) {
                    downAt = h.tick();
                }
            }
        }
        assertThat(announced).as("the raid was announced").isNotNull();
        assertThat(raisedAt).as("its camp raised").isPositive();
        assertThat(downAt)
                .as("the camp stands until the raid leaves, not one tick")
                .isGreaterThanOrEqualTo(announced.leaves() - 1);
        assertThat(downAt - announced.leaves())
                .as("and comes down once it has left")
                .isLessThanOrEqualTo(40);
    }
}
