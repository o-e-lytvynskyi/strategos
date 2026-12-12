package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.prod.Techs;
import dev.strategos.core.sim.vision.SharedSight;
import dev.strategos.core.sim.vision.VisionSystem;
import dev.strategos.core.testkit.ReplayRunner;
import dev.strategos.core.testkit.ReplayRunner.ReplayReport;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** MATCH-11: allies share sight at once ({@code start}) or only after one of them researches cartography. */
class SharedVisionTest {
    private static final FactionSlot A = new FactionSlot(0);
    private static final FactionSlot B = new FactionSlot(1);
    private static final TemplateId MARKET = new TemplateId("strategos:building/market");

    private static SimHarness match(boolean techVision, boolean open) {
        PlayRules play = new PlayRules(Victory.NONE, false, false, false).withTechVision(techVision);
        SimHarness h = SimHarness.builder()
                .size(256, 256)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 32, 1));
        DiplomacyState authority = DiplomacyState.identity(2).withTeam(B, 0);
        h.schedule(1, new DiplomacySetup((open ? authority.openRelations() : authority.lockTeams()).snapshot()));
        h.step();
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static VisionSystem vision(SimHarness h) {
        return Objects.requireNonNull(state(h).visionSystem());
    }

    /** Faction 0's scout and faction 1's far-off one; returns their handles. */
    private static int[] scouts(SimHarness h) {
        int a = h.spawn(A, new Vec2d(20, 20), 1, 0)[0];
        int b = h.spawn(B, new Vec2d(200, 200), 1, 0)[0];
        h.step();
        return new int[] {a, b};
    }

    /** Researches cartography at faction {@code owner}'s market through the command, to its end. */
    private static void research(SimHarness h, FactionSlot owner) {
        research(h, owner, false);
    }

    private static void research(SimHarness h, FactionSlot owner, boolean swapped) {
        PlayerSlot player = new PlayerSlot(owner.value());
        MatchState s = state(h);
        for (String r : new String[] {"food", "wood", "iron"}) {
            h.submit(PlayerSlot.ADMIN, new Grant(owner, r, 5_000));
        }
        if (!swapped) { // else the swapped cartography needs no Town, and nothing is set outside the journal
            s.progress().complete(owner.value(), new dev.strategos.core.shared.TechId("strategos:phase_town"));
            Techs.reapply(s, null);
        }
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(MARKET, owner, 100 + owner.value() * 40, 100, 0));
        h.step();
        int[] all = s.buildings().handles();
        int market = all[all.length - 1];
        h.submit(player, new Research(market, SharedSight.CARTOGRAPHY));
        h.step();
        assertThat(h.results().get(h.results().size() - 1).outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        for (int t = 0; t < 40 * 20 + 10 && !s.progress().researched(owner.value(), SharedSight.CARTOGRAPHY); t++) {
            h.step();
        }
        assertThat(s.progress().researched(owner.value(), SharedSight.CARTOGRAPHY))
                .isTrue();
        h.step();
    }

    @Test
    void onlyAfterTechnologyInALockedTeam() {
        SimHarness h = match(true, false);
        int[] scouts = scouts(h);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isFalse();
        assertThat(vision(h).visibility(1).isVisible(scouts[0])).isFalse();
        research(h, A);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isTrue();
        assertThat(vision(h).visibility(1).isVisible(scouts[0])).isTrue(); // one researcher shares both ways
    }

    @Test
    void theOtherSidesResearchSharesToo() {
        SimHarness h = match(true, false);
        int[] scouts = scouts(h);
        research(h, B);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isTrue();
        assertThat(vision(h).visibility(1).isVisible(scouts[0])).isTrue();
    }

    @Test
    void mutualAlliesOfAnOpenMatchWaitForItToo() {
        SimHarness h = match(true, true);
        int[] scouts = scouts(h);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isFalse();
        research(h, A);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isTrue();
        assertThat(vision(h).visibility(1).isVisible(scouts[0])).isTrue();
    }

    @Test
    void aStartMatchSharesFromTheFirstTick() {
        for (boolean open : new boolean[] {false, true}) {
            SimHarness h = match(false, open);
            int[] scouts = scouts(h);
            assertThat(vision(h).visibility(0).isVisible(scouts[1]))
                    .as("open %s", open)
                    .isTrue();
            assertThat(vision(h).visibility(1).isVisible(scouts[0]))
                    .as("open %s", open)
                    .isTrue();
        }
    }

    @Test
    void anEnemyIsNeverSharedEvenWithTheTechnology() {
        PlayRules play = new PlayRules(Victory.NONE, false, false, false).withTechVision(true);
        SimHarness h = SimHarness.builder()
                .size(256, 256)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(MatchRules.DEFAULTS.withPlay(play))
                .build();
        h.publishAll(VoxelFixtures.flat(256, 256, 32, 1));
        int[] scouts = scouts(h);
        research(h, A);
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isFalse();
    }

    @Test
    void aSavedAndRestoredTechnologyMatchKeepsTheSharedSightAndTheHash() {
        SimHarness live = match(true, false);
        int[] scouts = scouts(live);
        research(live, A);
        VoxelWorld world = VoxelFixtures.flat(256, 256, 32, 1);
        MatchSnapshot saved = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, live.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        Map<Long, byte[]> slices = new TreeMap<>();
        for (var page : saved.pages()) {
            slices.put(
                    page.slice(), world.slice(new PageCoord(page.x(), page.z())).encode());
        }
        SimHarness restored = SimHarness.restore(saved, TemplateSet.builtin(), slices::get);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        restored.step();
        live.step();
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertThat(state(restored).config().rules().play().techVision()).isTrue();
        assertThat(vision(restored).visibility(0).isVisible(scouts[1])).isTrue();
        assertThat(vision(restored).visibility(1).isVisible(scouts[0])).isTrue();
    }

    @Test
    void aTechnologyMatchReplaysFromItsJournalToTheSameHash() {
        SimHarness h = match(true, false);
        h.schedule(h.tick() + 1, new ContentSwap(cartographyAtOnce()));
        h.step();
        int[] scouts = scouts(h);
        research(h, B, true);
        ReplayReport report = ReplayRunner.check(h.core().journal(), TemplateSet.builtin(), h.stateHash());
        assertThat(report.ok()).as("%s", report.message()).isTrue();
        assertThat(vision(h).visibility(0).isVisible(scouts[1])).isTrue();
    }

    /** The built-in set whose cartography takes a second and needs no Town. */
    private static TemplateSet cartographyAtOnce() {
        TemplateSet b = TemplateSet.builtin();
        java.util.List<TemplateCompiler.Flat> flats = new java.util.ArrayList<>();
        for (UnitTemplate t : b.all()) {
            flats.add(new TemplateCompiler.Flat(
                    t.id(), t.netIndex(), b.flattened(t.id()).deepCopy()));
        }
        java.util.List<TemplateCompiler.TechFlat> techs = new java.util.ArrayList<>();
        for (TechDef t : b.techs()) {
            com.google.gson.JsonObject json = t.toJson();
            if (t.id().equals(SharedSight.CARTOGRAPHY)) {
                json.addProperty("time", 1);
                json.remove("requires");
            }
            techs.add(new TemplateCompiler.TechFlat(t.id(), t.netIndex(), json));
        }
        return TemplateCompiler.fromFlattened(flats, techs).set();
    }
}
