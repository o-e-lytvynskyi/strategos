package dev.strategos.core.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.journal.Journal;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.JournalPlayback;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.sim.journal.ReplayResult;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * DATA-03.4 and .5 (spec §2.8): a {@code ContentSwap} at a tick boundary gives units their new values from that tick
 * on; it is journaled, and the run replays from its journal, through the disk format, to the same hash; a set that
 * lacks a live unit's template is refused and the match keeps its set.
 */
class ContentSwapReplayTest {
    private static final FactionSlot F0 = new FactionSlot(0);

    @Test
    void aSwapCarryingTechsSurvivesTheJournalFormat() {
        SimHarness h = harness();
        TemplateSet withTechs = withWalkerSpeed(0.5);
        assertThat(withTechs.techs()).as("the swap carries the builtin techs").hasSize(32);
        h.schedule(h.tick() + 1, new ContentSwap(withTechs));
        h.runTicks(3);

        JournalExport read = JournalFormat.decode(
                JournalFormat.encode(new JournalExport(h.core().journal(), h.tick(), h.stateHash())));

        List<TemplateSet> swapped = new ArrayList<>();
        read.journal()
                .nonEmptyTicks()
                .forEach(tick -> tick.events().stream()
                        .filter(ContentSwap.class::isInstance)
                        .forEach(e -> swapped.add(((ContentSwap) e).set())));
        assertThat(swapped).hasSize(1);
        assertThat(swapped.get(0).version()).isEqualTo(withTechs.version());
        assertThat(swapped.get(0).techs()).isEqualTo(withTechs.techs());
    }

    @Test
    void aSwapAppliesFromItsTickAndReplays() {
        SimHarness h = harness();
        int unit = h.spawn(F0, new Vec2d(4.5, 16.5), 1, 0)[0];
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(60.5, 16.5)));
        h.runTicks(10);
        TemplateSet faster = withWalkerSpeed(0.5);
        long swapAt = h.tick() + 1;
        h.schedule(swapAt, new ContentSwap(faster));
        List<Double> steps = new ArrayList<>();
        for (int t = 0; t < 6; t++) {
            double x = x(h, unit);
            h.step();
            steps.add(x(h, unit) - x);
        }
        h.runTicks(40);

        assertThat(steps.get(0)).as("the swap's own tick").isCloseTo(0.5, within(1e-9));
        assertThat(steps).allSatisfy(s -> assertThat(s).isCloseTo(0.5, within(1e-9)));
        assertThat(h.queries().templates().version()).isEqualTo(faster.version());
        JournalExport export = new JournalExport(h.core().journal(), h.tick(), h.stateHash());
        JournalExport read = JournalFormat.decode(JournalFormat.encode(export));
        assertThat(read.journal().nonEmptyTicks())
                .anySatisfy(tick -> assertThat(tick.events()).hasAtLeastOneElementOfType(ContentSwap.class));
        ReplayResult replay = ReplayDriver.replay(read.journal(), TemplateSet.builtin());
        assertThat(replay.matches()).isTrue();
        assertThat(replay.finalHash()).isEqualTo(h.stateHash());
    }

    @Test
    void aSetWithoutALiveUnitsTemplateIsRefused() {
        SimHarness h = harness();
        int unit = h.spawn(F0, new Vec2d(4.5, 16.5), 1, 0)[0];
        h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(unit), new Vec2d(60.5, 16.5)));
        h.runTicks(5);
        TemplateSet without = only(TemplateSet.INFANTRY);
        h.schedule(h.tick() + 1, new ContentSwap(without));
        double x = x(h, unit);
        h.step();

        assertThat(h.queries().templates().version())
                .isEqualTo(TemplateSet.builtin().version());
        assertThat(x(h, unit) - x).as("the old speed").isCloseTo(0.25, within(1e-9));
    }

    @Test
    void seekingUsesTheContentActiveAtEachSegmentSnapshot() {
        SimHarness h = harness();
        TemplateSet builtin = TemplateSet.builtin();
        var custom = new TemplateId("test:reload_walker");
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())));
        }
        int next = builtin.all().stream().mapToInt(UnitTemplate::netIndex).max().orElseThrow() + 1;
        flats.add(new TemplateCompiler.Flat(custom, next, builtin.flattened(TemplateSet.DEBUG_WALKER)));
        var compiled = TemplateCompiler.fromFlattened(
                flats,
                builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList());
        assertThat(compiled.ok()).isTrue();

        int boundary = Journal.SEGMENT_TICKS;
        h.runTicks(boundary - 2);
        long before = h.stateHash();
        h.schedule(boundary - 1L, new ContentSwap(withWalkerSpeed(0.75)));
        h.schedule(boundary - 1L, new ContentSwap(compiled.set()));
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(custom, F0, new Vec2d(8, 8), 1, 0));
        h.step();
        long after = h.stateHash();
        // This swap is recorded but refused while the custom unit is alive.
        h.schedule(boundary, new ContentSwap(builtin));
        h.step();
        long atBoundary = h.stateHash();
        h.runTicks(3);
        assertThat(h.queries().templates().byId(custom)).isNotNull();

        Journal journal = JournalFormat.decode(
                        JournalFormat.encode(new JournalExport(h.core().journal(), h.tick(), h.stateHash())))
                .journal();
        assertThat(journal.segments()).hasSize(2);
        var withoutOpening = new Journal(
                journal.checkpointEvery(), List.of(journal.segments().getLast()));
        assertThatThrownBy(() -> ReplayDriver.seekToTick(withoutOpening, boundary, builtin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires template set");
        var linear = new JournalPlayback(journal, builtin, RuleCatalogue.DEFAULT);
        var direct = new JournalPlayback(journal, builtin, RuleCatalogue.DEFAULT);
        long[] ticks = {boundary - 2L, boundary - 1L, boundary, h.tick()};
        long[] hashes = {before, after, atBoundary, h.stateHash()};
        for (int i = 0; i < ticks.length; i++) {
            long tick = ticks[i];
            while (linear.tick() < tick) linear.step();
            direct.seekToTick(tick);
            var expected = linear.frame(1, true);
            var actual = direct.frame(1, true);
            assertThat(actual).usingRecursiveComparison().isEqualTo(expected);
            var sought = ReplayDriver.seekToTick(journal, tick, builtin);
            assertThat(sought.checkpointsMatched()).isTrue();
            assertThat(sought.snapshot().units()).hasSize(tick < boundary - 1L ? 0 : 1);
            assertThat(sought.stateHash()).isEqualTo(hashes[i]);
        }
    }

    /** The builtin set with the debug walker at {@code speed}, at the same net indices. */
    private static TemplateSet withWalkerSpeed(double speed) {
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : TemplateSet.builtin().all()) {
            JsonObject json = TemplateSet.builtin().flattened(t.id());
            assertThat(json).isNotNull();
            if (t.id().equals(TemplateSet.DEBUG_WALKER)) {
                json.getAsJsonObject("UnitMotion").addProperty("walkSpeed", speed);
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        TemplateCompiler.Result result = TemplateCompiler.fromFlattened(
                flats,
                TemplateSet.builtin().techs().stream()
                        .map(TemplateCompiler.TechFlat::of)
                        .toList());
        assertThat(result.ok()).isTrue();
        return result.set();
    }

    private static TemplateSet only(dev.strategos.core.shared.TemplateId id) {
        UnitTemplate t = TemplateSet.builtin().byId(id);
        assertThat(t).isNotNull();
        JsonObject json = TemplateSet.builtin().flattened(id);
        assertThat(json).isNotNull();
        return TemplateCompiler.fromFlattened(List.of(new TemplateCompiler.Flat(id, t.netIndex(), json)), List.of())
                .set();
    }

    private static double x(SimHarness h, int unit) {
        UnitView u = h.queries().unit(unit);
        assertThat(u).isNotNull();
        return u.x();
    }

    private static SimHarness harness() {
        SimHarness h = SimHarness.builder().size(64, 32).build();
        h.publishAll(VoxelFixtures.flat(64, 32, 16, 1));
        return h;
    }

    @Test
    void reloadKeepsLiveBuildingTemplate() {
        SimHarness h = harness();
        var house = new dev.strategos.core.shared.TemplateId("strategos:building/house");
        h.submit(PlayerSlot.ADMIN, new dev.strategos.core.protocol.SpawnBuilding(house, F0, 10, 10, 0));
        h.step();
        assertThat(h.queries().buildings()).hasSize(1);
        var before = h.queries().templates();
        h.schedule(h.tick() + 1, new ContentSwap(only(TemplateSet.DEBUG_WALKER)));
        h.step();
        assertThat(h.queries().templates().hash())
                .as("reject reload dropping a live building")
                .isEqualTo(before.hash());
        assertThat(h.queries().buildings()).hasSize(1);
    }

    @Test
    void customBuildingIdentitySurvivesNewSessionIndices() {
        TemplateSet builtin = TemplateSet.builtin();
        var house = new dev.strategos.core.shared.TemplateId("strategos:building/house");
        var existing = new dev.strategos.core.shared.TemplateId("test:z_house");
        var added = new dev.strategos.core.shared.TemplateId("test:a_house");
        List<TemplateCompiler.Flat> original = new ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            original.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), builtin.flattened(t.id())));
        }
        int next = builtin.all().stream().mapToInt(UnitTemplate::netIndex).max().orElseThrow() + 1;
        List<TemplateCompiler.Flat> oldFlats = new ArrayList<>(original);
        oldFlats.add(new TemplateCompiler.Flat(existing, next, builtin.flattened(house)));
        var techs = builtin.techs().stream().map(TemplateCompiler.TechFlat::of).toList();
        TemplateCompiler.Result oldSet = TemplateCompiler.fromFlattened(oldFlats, techs);
        assertThat(oldSet.ok()).isTrue();
        SimHarness h = SimHarness.builder().size(64, 32).templates(oldSet.set()).build();
        h.publishAll(VoxelFixtures.flat(64, 32, 16, 1));
        h.submit(PlayerSlot.ADMIN, new dev.strategos.core.protocol.SpawnBuilding(existing, F0, 10, 10, 0));
        h.step();
        assertThat(h.queries().buildings().getFirst().template()).isEqualTo(existing);
        List<TemplateCompiler.Flat> newFlats = new ArrayList<>(original);
        newFlats.add(new TemplateCompiler.Flat(added, next, builtin.flattened(house)));
        newFlats.add(new TemplateCompiler.Flat(existing, next + 1, builtin.flattened(house)));
        TemplateCompiler.Result newSet = TemplateCompiler.fromFlattened(newFlats, techs);
        assertThat(newSet.ok()).isTrue();
        SimHarness restored = SimHarness.restore(h.core().snapshot(), newSet.set());
        assertThat(restored.queries().buildings().getFirst().template())
                .as("saved building identity across fresh session index assignment")
                .isEqualTo(existing);
    }
}
