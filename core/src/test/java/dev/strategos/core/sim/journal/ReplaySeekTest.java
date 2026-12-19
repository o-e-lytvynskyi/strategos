package dev.strategos.core.sim.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.protocol.Attack;
import dev.strategos.core.protocol.Build;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchQueries.PageState;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.Placing;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.nav.BlockClass;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.PageSummary;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.ReplayRunner;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import it.unimi.dsi.fastutil.ints.IntList;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReplaySeekTest {
    @Test
    void checkpointsAndImplicitTicksMatchLinearReplayIncludingEmptyTail() {
        var templates = TemplateSet.builtin();
        var config = new MatchConfig(new MatchId(1), 9, new MatchBounds(32, 32, 0, 16, 1), 2, MatchRules.DEFAULTS);
        var core = MatchCore.create(config, templates, CorePorts.of(() -> 0L));
        var journalWriter = new JournalWriter(core.snapshot(), 10, 600, 60);
        List<Long> hashes = new ArrayList<>();
        hashes.add(core.stateHash());
        for (int tick = 1; tick <= 180; tick++) {
            TickInputs inputs = TickInputs.empty(tick);
            core.step(inputs);
            journalWriter.record(inputs);
            long hash = core.stateHash();
            hashes.add(hash);
            if (tick % 10 == 0) journalWriter.checkpoint(tick, hash);
            if (journalWriter.segmentDue()) journalWriter.startSegment(core.snapshot());
        }
        Journal journal = journalWriter.view();
        assertThat(journal.segments().getLast().startTick()).isEqualTo(journal.lastTick());
        assertThat(ReplayDriver.replay(journal, templates).matches()).isTrue();
        for (int tick = 0; tick <= 180; tick++) {
            SeekResult seek = ReplayDriver.seekToTick(journal, tick, templates);
            assertThat(seek.checkpointsMatched()).as("tick %s", tick).isTrue();
            assertThat(seek.stateHash()).as("tick %s", tick).isEqualTo(hashes.get(tick));
            assertThat(seek.tick()).isEqualTo(tick);
            assertThat(seek.snapshot().tick()).isEqualTo(tick);
            assertThat(seek.segmentIndex()).isEqualTo(tick / 60);
            assertThat(seek.stepsReplayed()).isEqualTo(tick % 60);
        }
    }

    @Test
    void seeksFromAnActiveCheckpointAcrossPlacementAfterAFoggedTerrainEdit() {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var h = SimHarness.builder()
                .templates(templates)
                .rules(rules)
                .size(64, 64)
                .yBand(0, 31, 1)
                .build();
        var flat = VoxelFixtures.flat(64, 64, 32, 1);
        var faction = new FactionSlot(0);
        var centre = new TemplateId("strategos:building/civic_centre");
        var house = new TemplateId("strategos:building/house");
        h.publishAll(flat);
        h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(centre, faction, 8, 8, 0));
        h.spawn(new FactionSlot(1), new Vec2d(56, 56), 1, 0);
        assertThat(h.runUntil(() -> h.queries().territoryOwner(36, 36) == 0, 40))
                .isTrue();
        assertThat(h.queries().visibleCell(0, 36, 36)).isFalse();

        var state = KernelAccess.state(h.core());
        assertThat(Placing.world(state, -1).floor(36, 36)).isEqualTo(1);
        flat.fill(32, 1, 32, 47, 2, 47, VoxelFixtures.SOLID);
        h.publishAll(flat);
        h.runTicks(Math.toIntExact(Journal.SEGMENT_TICKS - h.tick()));
        assertThat(Placing.world(state, -1).floor(36, 36)).isEqualTo(3);
        var beforePlacement = h.core().snapshot();
        assertThat(beforePlacement.baselinePages()).isNotEmpty();
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, beforePlacement);
        assertThat(encoded.getAsJsonObject()
                        .getAsJsonArray("baselinePages")
                        .get(0)
                        .getAsJsonObject()
                        .has("waterFloors"))
                .isFalse();
        var migrations = Migrations.production();
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), migrations)
                .getOrThrow();
        assertThat(decoded.baselinePages()).isEqualTo(beforePlacement.baselinePages());
        var checkpoint = h.core().journal().segments().getLast();
        assertThat(checkpoint.startTick()).isEqualTo(Journal.SEGMENT_TICKS);
        var restored = SimHarness.restore(decoded, templates, checkpoint::slice);
        assertThat(restored.core().snapshot().baselinePages()).isEqualTo(beforePlacement.baselinePages());
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        var openingStock = h.queries().treasury(faction).stock();

        encoded.getAsJsonObject().remove("baselinePages");
        var legacy = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), migrations)
                .getOrThrow();
        assertThat(legacy.baselinePages()).isEmpty();
        assertThat(SimHarness.restore(legacy, templates, checkpoint::slice).stateHash())
                .isNotEqualTo(h.stateHash());

        var place = new PlaceBuilding(house, 36, 36, 0, UnitSet.of(), QueueMode.REPLACE);
        for (SimHarness run : List.of(h, restored)) {
            var runState = KernelAccess.state(run.core());
            assertThat(run.queries().visibleCell(0, 36, 36)).isFalse();
            assertThat(Placing.world(runState, 0).floor(36, 36)).isEqualTo(1);
            assertThat(Placing.world(runState, -1).floor(36, 36)).isEqualTo(3);
            run.submit(new PlayerSlot(0), place);
            run.runTicks(Journal.DEFAULT_CHECKPOINT_EVERY);
            assertThat(run.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
            assertThat(run.queries().buildings()).anySatisfy(building -> {
                assertThat(building.template()).isEqualTo(house);
                assertThat(building.state()).isEqualTo(BuildingStore.FOUNDATION);
                assertThat(building.baseY()).isZero();
            });
        }
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        var journal = h.core().journal();
        var replay = ReplayDriver.replay(journal, templates);
        assertThat(replay.matches()).isTrue();
        assertThat(replay.finalHash()).isEqualTo(h.stateHash());
        var sought = ReplayDriver.seekToTick(journal, h.tick(), templates);
        assertThat(sought.segmentIndex()).isEqualTo(1);
        assertThat(sought.stepsReplayed()).isEqualTo(Journal.DEFAULT_CHECKPOINT_EVERY);
        assertThat(sought.checkpointsMatched()).isTrue();
        assertThat(sought.stateHash()).isEqualTo(h.stateHash());
        assertThat(sought.snapshot().buildings()).isEqualTo(h.core().snapshot().buildings());

        for (SimHarness run : List.of(h, restored)) {
            int site = run.queries().buildings().stream()
                    .filter(building -> building.template().equals(house))
                    .findFirst()
                    .orElseThrow()
                    .handle();
            run.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.WORKER, faction, new Vec2d(35.5, 37.5), 1, 0));
            int builder = run.step().events().stream()
                    .filter(UnitCreated.class::isInstance)
                    .map(UnitCreated.class::cast)
                    .findFirst()
                    .orElseThrow()
                    .handle();
            run.submit(new PlayerSlot(0), new Build(UnitSet.of(builder), site, QueueMode.REPLACE));
            run.step();
            assertThat(run.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
            assertThat(run.runUntil(() -> run.queries().buildings().stream().noneMatch(b -> b.handle() == site), 40))
                    .as("the scouted uniform rise invalidates the stored foundation height")
                    .isTrue();
            assertThat(run.queries().treasury(faction).stock()).isEqualTo(openingStock);
            assertThat(Placing.world(KernelAccess.state(run.core()), -1).floor(36, 36))
                    .isEqualTo(3);
        }
        assertThat(restored.stateHash()).isEqualTo(h.stateHash());
        var saved = JournalFormat.decode(
                JournalFormat.encode(new JournalExport(h.core().journal(), h.tick(), h.stateHash())));
        assertThat(saved.journal().legacyReplay()).isFalse();
        var afterScouting = ReplayDriver.seekToTick(saved.journal(), h.tick(), templates);
        assertThat(afterScouting.checkpointsMatched()).isTrue();
        assertThat(afterScouting.stateHash()).isEqualTo(h.stateHash());
        assertThat(afterScouting.snapshot().buildings())
                .isEqualTo(h.core().snapshot().buildings());
    }

    @Test
    void evictionKeepsOnlyEditedTerrainBaselinesAcrossASeekBoundary() {
        var templates = TemplateSet.builtin();
        var mask = ChunkMask.of(9, 8, (x, z) -> true);
        var bounds = new MatchBounds(144, 128, 0, 15, 1, mask);
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var live = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var resident = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var flat = VoxelFixtures.flat(144, 128, 16, 1);
        var runs = List.of(live, resident);
        for (SimHarness run : runs) {
            run.runTicks(Journal.SEGMENT_TICKS - 100);
            run.publishAll(flat);
            run.step();
            assertThat(run.core().snapshot().baselinePages()).isEmpty();
        }

        flat.fill(24, 1, 10, 28, 2, 14, VoxelFixtures.SOLID);
        for (SimHarness run : runs) {
            run.publishAll(flat);
            run.step();
        }
        var original = resident.core().snapshot().baselinePages();
        assertThat(original)
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isEqualTo(1));

        live.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "64"));
        for (SimHarness run : runs) run.step();
        assertThat(live.queries().pageState(0)).isEqualTo(PageState.SUMMARY);
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        assertThat(resident.queries().pageState(1)).isEqualTo(PageState.RESIDENT);
        assertThat(live.core().snapshot().baselinePages()).isEqualTo(original);
        assertThat(live.core().snapshot().evictedFloors()).isEmpty();

        // Rehydrate and touch the same pages in both matches to align the residency clocks hashed by
        // StateHasher.
        live.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", Integer.toString(rules.residentPages())));
        live.publishAll(flat);
        for (SimHarness run : runs) {
            for (int page = 0; page < 8; page++) {
                run.submit(
                        PlayerSlot.ADMIN,
                        new SpawnUnits(TemplateSet.WORKER, new FactionSlot(0), new Vec2d(page * 16 + 4, 4), 1, 0));
            }
            run.runTicks(Math.toIntExact(Journal.SEGMENT_TICKS + Journal.DEFAULT_CHECKPOINT_EVERY - run.tick()));
        }
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.RESIDENT);
        assertThat(live.core().snapshot().baselinePages()).isEqualTo(original);
        assertThat(live.core().snapshot().evictedFloors()).isEmpty();
        assertThat(live.stateHash()).isEqualTo(resident.stateHash());

        var journal = live.core().journal();
        var early =
                ReplayDriver.seekToTick(journal, Journal.SEGMENT_TICKS - Journal.DEFAULT_CHECKPOINT_EVERY, templates);
        var seek = ReplayDriver.seekToTick(journal, live.tick(), templates);
        assertThat(early.segmentIndex()).isZero();
        assertThat(early.checkpointsMatched()).isTrue();
        assertThat(early.snapshot().baselinePages()).isEqualTo(original);
        assertThat(seek.segmentIndex()).isEqualTo(1);
        assertThat(seek.checkpointsMatched()).isTrue();
        assertThat(seek.snapshot().baselinePages()).isEqualTo(original);
        assertThat(seek.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void evictedLandAndWaterAffectOnlyModernHashes() {
        var templates = TemplateSet.builtin();
        var empty = SimHarness.builder().templates(templates).build().core().snapshot();
        var modern = MatchCore.restoreReplay(
                empty, templates, RuleCatalogue.DEFAULT, CorePorts.of(() -> 0L), SliceSource.NONE, false);
        var legacy = MatchCore.restoreReplay(
                empty, templates, RuleCatalogue.DEFAULT, CorePorts.of(() -> 0L), SliceSource.NONE, true);
        long clean = modern.stateHash();
        long historical = legacy.stateHash();
        KernelAccess.restoreEvictedFloors(modern, List.of());
        assertThat(modern.stateHash()).isEqualTo(clean);

        int[] heights = new int[SurfacePage.COLUMNS];
        Arrays.fill(heights, 16);
        var land = IntList.of(heights);
        KernelAccess.restoreEvictedFloors(modern, List.of(new MatchSnapshot.BaselinePage(0, land, IntList.of())));
        long dry = modern.stateHash();
        assertThat(dry).isNotEqualTo(clean);
        KernelAccess.restoreEvictedFloors(modern, List.of(new MatchSnapshot.BaselinePage(0, land, land)));
        long wet = modern.stateHash();
        assertThat(wet).isNotEqualTo(dry);
        assertThat(modern.stateHash()).isEqualTo(wet);

        int[] changed = heights.clone();
        changed[SurfacePage.COLUMNS - 1] = 32;
        var raised = new MatchSnapshot.BaselinePage(0, IntList.of(changed), land);
        KernelAccess.restoreEvictedFloors(modern, List.of(raised));
        long higher = modern.stateHash();
        assertThat(higher).isNotEqualTo(wet);
        var flooded = new MatchSnapshot.BaselinePage(0, raised.floors(), IntList.of(changed));
        KernelAccess.restoreEvictedFloors(modern, List.of(flooded));
        assertThat(modern.stateHash()).isNotEqualTo(higher);
        KernelAccess.restoreEvictedFloors(legacy, List.of(flooded));
        assertThat(legacy.stateHash()).isEqualTo(historical);
    }

    private static MatchSnapshot decodeSnapshot(JsonObject json) {
        return MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
    }

    @Test
    void matchingLegacyBindingsStillRequireTheRecordedMovementCheckpoints() {
        var original = workerSet(TemplateSet.WORKER, 0.1);
        var faster = workerSet(TemplateSet.WORKER, 0.3);
        var other = workerSet(new TemplateId("strategos:unit/other"), 0.1);
        var run = SimHarness.builder().templates(original).build();
        int[] units = run.spawn(new FactionSlot(0), new Vec2d(4, 4), 1, 0);
        run.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(units), new Vec2d(24, 4)));
        run.runTicks(19);
        var recorded = run.core().journal();
        // Unit-only snapshots normally omit the binding table. Supply the table an older writer
        // recorded.
        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, recorded.start()).getAsJsonObject();
        var bindings = new JsonArray();
        var binding = new JsonObject();
        binding.addProperty("index", 0);
        binding.addProperty("id", TemplateSet.WORKER.value());
        bindings.add(binding);
        json.add("templateBindings", bindings);
        var start = decodeSnapshot(json);
        assertThat(start.templateBindings()).containsExactly(new MatchSnapshot.TemplateBinding(0, TemplateSet.WORKER));
        assertThat(faster.hash()).isNotEqualTo(original.hash());
        var segment = new Journal.Segment(
                start, run.tick(), recorded.nonEmptyTicks(), recorded.checkpointTicks(), recorded.checkpointHashes());
        var legacy = new Journal(Journal.DEFAULT_CHECKPOINT_EVERY, List.of(segment), true);
        var modern = new Journal(Journal.DEFAULT_CHECKPOINT_EVERY, List.of(segment));
        assertThat(recorded.checkpointTicks()).containsExactly(run.tick());
        assertThat(ReplayDriver.seekToTick(legacy, run.tick(), original).checkpointsMatched())
                .isTrue();
        assertThat(ReplayDriver.seekToTick(legacy, run.tick(), faster).checkpointsMatched())
                .isFalse();
        assertThatThrownBy(() -> ReplayDriver.seekToTick(modern, run.tick(), faster))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires template set");
        assertThatThrownBy(() -> ReplayDriver.seekToTick(legacy, run.tick(), other))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires template set");
    }

    private static TemplateSet workerSet(TemplateId id, double speed) {
        return new TemplateSet(List.of(new UnitTemplate(id, 0, "minecraft:villager", speed, 0.6f, 1.8f)));
    }

    @Test
    void cleanEvictionAndSliceRestoreKeepBothFloorMapsEmpty() {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var bounds = new MatchBounds(144, 128, 0, 15, 1, ChunkMask.of(9, 8, (x, z) -> true));
        var live = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(144, 128, 16, 1);
        live.publishAll(world);
        live.step();
        live.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "64"));
        live.step();
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        assertThat(live.core().snapshot().baselinePages()).isEmpty();

        var slices = live.core().journal().segments().getLast();
        var resumed = SimHarness.restore(live.core().snapshot(), templates, slices::slice, (page, mobility) -> {
            var summary = live.queries().pageSummary(page, mobility);
            return summary == null ? null : PageSummary.decode(summary.encode());
        });
        assertThat(resumed.core().snapshot().baselinePages()).isEmpty();
        assertThat(live.core().snapshot().evictedFloors()).isEmpty();
        assertThat(resumed.core().snapshot().evictedFloors()).isEmpty();
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void releasingTheLastFootprintClearsFloorsBeforeCleanEviction(int offset) {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var world = VoxelFixtures.flat(32, 16, 16, 1);

        // Unmasked: only the restored match republishes the page before stepping.
        var plain = new MatchBounds(32, 16, 0, 15, 1);
        var live = SimHarness.builder()
                .templates(templates)
                .bounds(plain)
                .rules(rules)
                .build();
        live.publishAll(world);
        live.step();
        live.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), 16, 0, 0));
        live.runTicks(10 + offset);
        int house = live.queries().buildings().getFirst().handle();
        assertThat(live.core().snapshot().evictedFloors()).hasSize(1);
        KernelAccess.state(live.core()).queueDamage(new Damage(house, 0, 0, 0, 0, 0, List.of(), true));
        live.step();
        assertThat(live.queries().buildings()).isEmpty();
        assertThat(live.core().snapshot().evictedFloors()).isEmpty();
        var resumed = SimHarness.restore(live.core().snapshot(), templates);
        assertThat(resumed.core().snapshot().evictedFloors()).isEmpty();
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        resumed.publishAll(world);
        for (int tick = 0; tick < 5; tick++) {
            live.step();
            resumed.step();
            assertThat(live.core().snapshot().evictedFloors()).isEmpty();
            assertThat(resumed.core().snapshot().evictedFloors()).isEmpty();
            assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        }

        // Masked: slice-backed restore, then clean eviction on both.
        var masked = new MatchBounds(32, 16, 0, 15, 1, ChunkMask.full(2, 1));
        var maskedLive = SimHarness.builder()
                .templates(templates)
                .bounds(masked)
                .rules(rules)
                .build();
        maskedLive.publishAll(world);
        maskedLive.step();
        maskedLive.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), 16, 0, 0));
        maskedLive.runTicks(10 + offset);
        int maskedHouse = maskedLive.queries().buildings().getFirst().handle();
        KernelAccess.state(maskedLive.core()).queueDamage(new Damage(maskedHouse, 0, 0, 0, 0, 0, List.of(), true));
        maskedLive.step();
        assertThat(maskedLive.core().snapshot().evictedFloors()).isEmpty();
        var maskedResumed = SimHarness.restore(
                maskedLive.core().snapshot(),
                templates,
                maskedLive.core().journal().segments().getLast()::slice);
        for (int tick = 0; tick < 5; tick++) {
            maskedLive.step();
            maskedResumed.step();
            assertThat(maskedLive.core().snapshot().evictedFloors()).isEmpty();
            assertThat(maskedResumed.core().snapshot().evictedFloors()).isEmpty();
            assertThat(maskedResumed.stateHash()).isEqualTo(maskedLive.stateHash());
        }
        for (var run : List.of(maskedLive, maskedResumed)) {
            var pageCoord = new PageCoord(1, 0);
            run.publish(TerrainPage.rebuild(pageCoord, world.slice(pageCoord).encode(), run.tick()));
            run.step();
            KernelAccess.evict(run.core(), 0, 1);
            assertThat(run.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
            assertThat(run.core().snapshot().evictedFloors()).isEmpty();
        }
        assertThat(maskedResumed.stateHash()).isEqualTo(maskedLive.stateHash());
    }

    @Test
    void aGateAddedAfterCleanEvictionRestoresWithoutInventingFloors() {
        var templates = TemplateSet.builtin();
        var bounds = new MatchBounds(32, 16, 0, 15, 1, ChunkMask.full(2, 1));
        var live = SimHarness.builder().templates(templates).bounds(bounds).build();
        live.publishAll(VoxelFixtures.flat(32, 16, 16, 1));
        live.step();
        KernelAccess.evict(live.core(), 0, 1);
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        var state = KernelAccess.state(live.core());
        state.play().addGate(0, new int[] {(24 << 16) | 10});
        live.runTicks(state.config().rules().pageK());
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        var saved = live.core().snapshot();
        assertThat(saved.evictedFloors()).isEmpty();
        var segment = live.core().journal().segments().getLast();
        var ref =
                saved.pages().stream().filter(page -> page.x() == 1).findFirst().orElseThrow();
        assertThat(ref.pending()).isTrue();
        assertThat(segment.slice(ref.slice())).isNotNull();
        for (var slices : List.<SliceSource>of(segment::slice, SliceSource.NONE)) {
            var resumed = restoreWithSummaries(live, saved, templates, slices);
            assertThat(resumed.core().snapshot().evictedFloors()).isEmpty();
            assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        }
    }

    private static SimHarness restoreWithSummaries(
            SimHarness live, MatchSnapshot saved, TemplateSet templates, SliceSource slices) {
        return SimHarness.restore(saved, templates, slices, (page, mobility) -> {
            var summary = live.queries().pageSummary(page, mobility);
            return summary == null ? null : PageSummary.decode(summary.encode());
        });
    }

    @Test
    void anEditQueuedAfterCleanEvictionRestoresWithoutInventingFloors() {
        var templates = TemplateSet.builtin();
        var bounds = new MatchBounds(32, 16, 0, 15, 1, ChunkMask.full(2, 1));
        var live = SimHarness.builder().templates(templates).bounds(bounds).build();
        live.publishAll(VoxelFixtures.flat(32, 16, 16, 1));
        live.step();
        KernelAccess.evict(live.core(), 0, 1);
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        KernelAccess.state(live.core()).editVoxel(24, 1, 10, VoxelFixtures.SOLID);
        var saved = live.core().snapshot();
        assertThat(saved.terrainEdits()).isNotEmpty();
        assertThat(saved.evictedFloors()).isEmpty();
        var segment = live.core().journal().segments().getLast();
        for (var slices : List.<SliceSource>of(segment::slice, SliceSource.NONE)) {
            var resumed = restoreWithSummaries(live, saved, templates, slices);
            assertThat(resumed.core().snapshot().evictedFloors()).isEmpty();
            assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        }
    }

    @Test
    void releasingLastFootprintOnEditedSummaryKeepsFogFloorUntilPublication() {
        var templates = TemplateSet.builtin();
        var bounds = new MatchBounds(32, 16, 0, 15, 1, ChunkMask.full(2, 1));
        var live = SimHarness.builder().templates(templates).bounds(bounds).build();
        var world = VoxelFixtures.flat(32, 16, 16, 1);
        live.publishAll(world);
        live.step();
        var state = KernelAccess.state(live.core());
        state.blockColumn(18, 2);
        KernelAccess.evict(live.core(), 0, 1);
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        var original = live.core().snapshot().evictedFloors();
        assertThat(original)
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isOne());
        state.editVoxel(24, 1, 10, VoxelFixtures.SOLID);
        assertThat(state.footprintAt(18, 2)).isTrue();
        state.releaseColumn(18, 2);
        assertThat(state.footprintAt(18, 2)).isFalse();
        var saved = live.core().snapshot();
        assertThat(saved.terrainEdits()).isNotEmpty();
        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, saved).getAsJsonObject();
        var resumed = restoreWithSummaries(live, decodeSnapshot(json), templates, SliceSource.NONE);
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());

        // The two runs must not agree merely because both lost the pre-edit floor at release.
        json.remove("evictedFloors");
        var missing = restoreWithSummaries(live, decodeSnapshot(json), templates, SliceSource.NONE);
        assertThat(missing.stateHash()).isNotEqualTo(live.stateHash());
        for (var run : List.of(live, resumed)) {
            var runState = KernelAccess.state(run.core());
            assertThat(run.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
            assertThat(run.core().snapshot().evictedFloors()).isEqualTo(original);
            assertThat(runState.baselineFloor(24, 10)).isEqualTo(1);
            run.publishAll(world);
            run.step();
            assertThat(Placing.world(runState, -1).floor(24, 10)).isEqualTo(2);
            assertThat(Placing.world(runState, 0).floor(24, 10)).isEqualTo(1);
            assertThat(run.core().snapshot().baselinePages()).isEqualTo(original);
        }
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void evictionBeforeAnEditRebuildRetainsTheOriginalFloorUntilPublication() {
        var bounds = new MatchBounds(32, 16, 0, 15, 1, ChunkMask.of(2, 1, (x, z) -> true));
        var live = SimHarness.builder().bounds(bounds).build();
        var world = VoxelFixtures.flat(32, 16, 16, 1);
        live.publishAll(world);
        live.step();
        var state = KernelAccess.state(live.core());
        state.editVoxel(24, 1, 10, VoxelFixtures.SOLID);
        KernelAccess.evict(live.core(), 0, 1);
        var saved = live.core().snapshot();
        assertThat(saved.baselinePages()).isEmpty();
        assertThat(saved.evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isOne());
        assertThat(state.baselineFloor(24, 10)).isEqualTo(1);

        live.publishAll(world);
        live.step();
        assertThat(live.core().snapshot().evictedFloors()).isEmpty();
        assertThat(live.core().snapshot().baselinePages()).isEqualTo(saved.evictedFloors());
        assertThat(Placing.world(state, -1).floor(24, 10)).isEqualTo(2);
        assertThat(Placing.world(state, 0).floor(24, 10)).isEqualTo(1);
    }

    @Test
    void editRepublishedAfterFootprintEvictionKeepsTheOriginalFogFloorAcrossRestore() {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var bounds = new MatchBounds(144, 128, 0, 15, 1, ChunkMask.of(9, 8, (x, z) -> true));
        var live = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(144, 128, 16, 1);
        live.publishAll(world);
        live.step();
        live.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(1), 16, 0, 0));
        live.runTicks(10);
        // The normal victim selector pins buildings. Exercise an older summary with a footprint
        // directly.
        KernelAccess.evict(live.core(), 0, 1);
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        assertThat(live.core().snapshot().baselinePages()).isEmpty();

        var slices = live.core().journal().segments().getLast();
        var saved = live.core().snapshot();
        assertThat(saved.evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isOne());
        var decoded = decodeSnapshot(
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, saved).getAsJsonObject());
        var resumed = restoreWithSummaries(live, decoded, templates, slices::slice);
        var withoutSlices = restoreWithSummaries(live, decoded, templates, SliceSource.NONE);
        for (var run : List.of(resumed, withoutSlices)) {
            assertThat(run.core().snapshot().baselinePages()).isEmpty();
            assertThat(run.core().snapshot().evictedFloors()).isEqualTo(saved.evictedFloors());
        }
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        world.fill(24, 1, 10, 28, 2, 14, VoxelFixtures.SOLID);
        for (SimHarness run : List.of(live, resumed, withoutSlices)) {
            var state = KernelAccess.state(run.core());
            assertThat(state.baselineFloor(24, 10)).isEqualTo(1);
            run.publishAll(world);
            run.step();
            assertThat(run.queries().pageState(1)).isEqualTo(PageState.RESIDENT);
            assertThat(run.queries().visibleCell(0, 24, 10)).isFalse();
            assertThat(Placing.world(state, -1).floor(24, 10)).isEqualTo(3);
            assertThat(Placing.world(state, 0).floor(24, 10)).isEqualTo(1);
            assertThat(run.core().snapshot().evictedFloors()).isEmpty();
            assertThat(run.core().snapshot().baselinePages())
                    .singleElement()
                    .satisfies(page -> assertThat(page.index()).isEqualTo(1));
        }
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        // Slice-less masked republish rebuilds all 72 pages' pace/residency state; resumed checks full hash parity.

        var json = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        var decodedAfterEdit = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        var updatedSlices = live.core().journal().segments().getLast();
        var restored = SimHarness.restore(decodedAfterEdit, templates, updatedSlices::slice);
        var restoredState = KernelAccess.state(restored.core());
        assertThat(Placing.world(restoredState, 0).floor(24, 10)).isEqualTo(1);
        assertThat(Placing.world(restoredState, -1).floor(24, 10)).isEqualTo(3);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void evictWhileRevealedThenFoggedMatchesAcrossRestore() {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false));
        var bounds = new MatchBounds(144, 128, 0, 15, 1, ChunkMask.of(9, 8, (x, z) -> true));
        var live = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(144, 128, 16, 1);
        live.publishAll(world);
        live.step();
        live.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", "64"));
        live.step();
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);

        live.submit(PlayerSlot.ADMIN, new RuleChange("revealMap", "false"));
        live.step();
        assertThat(live.queries().pageState(1)).isEqualTo(PageState.SUMMARY);
        assertThat(live.core().snapshot().baselinePages()).isEmpty();

        var slices = live.core().journal().segments().getLast();
        var resumed = SimHarness.restore(live.core().snapshot(), templates, slices::slice, (page, mobility) -> {
            var summary = live.queries().pageSummary(page, mobility);
            return summary == null ? null : PageSummary.decode(summary.encode());
        });
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        for (SimHarness run : List.of(live, resumed)) {
            assertThat(run.core().snapshot().evictedFloors()).isEmpty();
            run.submit(PlayerSlot.ADMIN, new RuleChange("residentPages", Integer.toString(rules.residentPages())));
            run.publishAll(world);
            run.step();
            assertThat(run.core().snapshot().baselinePages()).isEmpty();
        }
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
        world.fill(24, 1, 10, 28, 2, 14, VoxelFixtures.SOLID);
        for (SimHarness run : List.of(live, resumed)) {
            var state = KernelAccess.state(run.core());
            assertThat(state.baselineFloor(24, 10)).isEqualTo(1);
            run.publishAll(world);
            run.step();
            assertThat(run.queries().pageState(1)).isEqualTo(PageState.RESIDENT);
            assertThat(run.queries().visibleCell(0, 24, 10)).isFalse();
            assertThat(Placing.world(state, -1).floor(24, 10)).isEqualTo(3);
            assertThat(Placing.world(state, 0).floor(24, 10)).isEqualTo(1);
            assertThat(run.core().snapshot().baselinePages())
                    .singleElement()
                    .satisfies(page -> assertThat(page.index()).isEqualTo(1));
        }
        assertThat(resumed.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void chainedJournalAfterRestoreWithoutSlicesMatchesWhenBuildingBlocksAppear() {
        var templates = TemplateSet.builtin();
        var bounds = new MatchBounds(16, 16, 0, 15, 1);
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var run1 = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(16, 16, 16, 1);
        run1.publishAll(world);
        run1.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), 0, 0, 0));
        run1.runTicks(40);
        assertThat(run1.core().snapshot().baselinePages()).isEmpty();
        assertThat(run1.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());

        // Restore without voxel slices (as MatchData does on a server restart) and recapture the written house blocks.
        var run2 = SimHarness.restore(run1.core().snapshot(), templates);
        assertThat(run2.stateHash()).isEqualTo(run1.stateHash());
        world.fill(0, 1, 0, 2, 3, 2, VoxelFixtures.SOLID);
        run2.publishAll(world);
        run2.runTicks(40);

        var report = ReplayRunner.chain(
                templates,
                run2.stateHash(),
                List.of(run1.core().journal(), run2.core().journal()));
        assertThat(report.ok()).as(report.message()).isTrue();
        // Uninterrupted run1 (never recapturing its own written building blocks) keeps the same hash as restarted run2.
        run1.runTicks(40);
        assertThat(run2.stateHash()).isEqualTo(run1.stateHash());
        assertThat(run2.core().snapshot().baselinePages()).isEmpty();
        assertThat(run2.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());
        assertThat(KernelAccess.state(run2.core()).baselineFloor(1, 1)).isEqualTo(1);
    }

    @Test
    void dockSpanningLandAndWaterPagesMatchesChainedReplayAfterRestartWithoutSlices() {
        var templates = TemplateSet.builtin();
        var bounds = new MatchBounds(32, 16, 0, 15, 4);
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var run1 = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(32, 16, 16, 4);
        world.fill(16, 2, 0, 31, 3, 15, VoxelFixtures.WATER);
        run1.publishAll(world);
        run1.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/dock"), new FactionSlot(0), 14, 5, 0));
        run1.runTicks(40);
        assertThat(run1.core().snapshot().baselinePages()).isEmpty();
        assertThat(run1.core().snapshot().evictedFloors())
                .extracting(MatchSnapshot.BaselinePage::index)
                .containsExactly(0, 1);

        var run2 = SimHarness.restore(run1.core().snapshot(), templates);
        assertThat(run2.stateHash()).isEqualTo(run1.stateHash());
        world.fill(16, 2, 5, 18, 4, 9, VoxelFixtures.SOLID);
        run2.publishAll(world);
        run2.runTicks(40);

        var report = ReplayRunner.chain(
                templates,
                run2.stateHash(),
                List.of(run1.core().journal(), run2.core().journal()));
        assertThat(report.ok()).as(report.message()).isTrue();
        run1.runTicks(40);
        assertThat(run2.stateHash()).isEqualTo(run1.stateHash());
        assertThat(run2.core().snapshot().baselinePages()).isEmpty();
        assertThat(run2.core().snapshot().evictedFloors())
                .extracting(MatchSnapshot.BaselinePage::index)
                .containsExactly(0, 1);
        assertThat(KernelAccess.state(run2.core()).baselineWaterFloor(17, 7)).isEqualTo(4);
    }

    @Test
    void footprintSavedBeforeRebuildAndUnchangedMaskedRecaptureKeepPreBuildingFloors() {
        var templates = TemplateSet.builtin();
        var mask = ChunkMask.of(2, 1, (x, z) -> true);
        var bounds = new MatchBounds(32, 16, 0, 15, 1, mask);
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false));
        var run1 = SimHarness.builder()
                .templates(templates)
                .bounds(bounds)
                .rules(rules)
                .build();
        var world = VoxelFixtures.flat(32, 16, 16, 1);
        run1.publishAll(world);
        run1.step();
        // Place the house alongside a page publication so settleOne is deferred, then save immediately,
        // exercise an identical masked-map recapture, and check slice-backed restore too.
        run1.publishAll(world);
        run1.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/house"), new FactionSlot(0), 0, 0, 0));
        run1.step();
        assertThat(run1.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());

        run1.publishAll(world);
        run1.step();
        assertThat(run1.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());

        // Second identical recapture hits the unchanged-page early return now that the footprint is published.
        run1.publishAll(world);
        run1.step();
        assertThat(run1.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());

        var segment = run1.core().journal().segments().getLast();
        var withSlices = SimHarness.restore(run1.core().snapshot(), templates, segment::slice);
        assertThat(withSlices.core().snapshot().evictedFloors())
                .singleElement()
                .satisfies(page -> assertThat(page.index()).isZero());

        var run2 = SimHarness.restore(withSlices.core().snapshot(), templates);
        world.fill(0, 1, 0, 2, 3, 2, VoxelFixtures.SOLID);
        for (SimHarness run : List.of(withSlices, run2)) {
            run.publishAll(world);
            run.runTicks(20);
            assertThat(run.core().snapshot().baselinePages()).isEmpty();
            assertThat(run.core().snapshot().evictedFloors())
                    .singleElement()
                    .satisfies(page -> assertThat(page.index()).isZero());
            assertThat(KernelAccess.state(run.core()).baselineFloor(1, 1)).isEqualTo(1);
        }
        assertThat(run2.core().snapshot().baselinePages())
                .isEqualTo(withSlices.core().snapshot().baselinePages());
        assertThat(run2.core().snapshot().evictedFloors())
                .isEqualTo(withSlices.core().snapshot().evictedFloors());
    }

    @Test
    void seeksAcrossGatheringConstructionAndCombat() {
        var templates = TemplateSet.builtin();
        var rules = MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, true, true, false));
        var h = SimHarness.builder()
                .templates(templates)
                .rules(rules)
                .size(64, 64)
                .yBand(0, 31, 1)
                .build();
        var world = VoxelFixtures.flat(64, 64, 32, 1);
        world.set(14, 1, 10, BlockClass.of(0, BlockClass.PASSABLE | BlockClass.HAZARD));
        world.material(14, 1, 10, new Material(MaterialKind.FORAGE, "food", "fruit", 60_000));
        var faction = new FactionSlot(0);
        var enemy = new FactionSlot(1);
        var player = new PlayerSlot(0);
        var house = new TemplateId("strategos:building/house");
        h.runTicks(Journal.SEGMENT_TICKS - 500);
        h.publishAll(world);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnBuilding(new TemplateId("strategos:building/civic_centre"), faction, 2, 2, 0));
        h.submit(PlayerSlot.ADMIN, new Grant(faction, "wood", 1_000));
        var gatherer = UnitSet.of(spawnForSeek(h, TemplateSet.WORKER, faction, new Vec2d(14.5, 12.5)));
        h.submit(player, Gather.replace(gatherer, 14, 1, 10));
        var builder = UnitSet.of(spawnForSeek(h, TemplateSet.WORKER, faction, new Vec2d(29.5, 31.5)));
        h.runTicks(Math.toIntExact(Journal.SEGMENT_TICKS - 400 - h.tick()));
        h.submit(player, new PlaceBuilding(house, 30, 30, 0, builder, QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);

        long beforeBoundary = Journal.SEGMENT_TICKS - Journal.DEFAULT_CHECKPOINT_EVERY;
        h.runTicks(Math.toIntExact(beforeBoundary - h.tick()));
        long beforeHash = h.stateHash();
        var before = h.core().snapshot();
        int food = rules.economy().indexOf("food");
        assertThat(h.queries().treasury(faction).gathered().get(food)).isPositive();
        assertThat(h.queries().buildings()).anySatisfy(b -> {
            assertThat(b.template()).isEqualTo(house);
            assertThat(b.state()).isNotEqualTo(BuildingStore.COMPLETE);
        });

        h.runTicks(Journal.DEFAULT_CHECKPOINT_EVERY);
        int attacker = spawnForSeek(h, TemplateSet.INFANTRY, faction, new Vec2d(50, 50));
        int victim = spawnForSeek(h, TemplateSet.WORKER, enemy, new Vec2d(51, 50));
        h.submit(player, new Attack(UnitSet.of(attacker), victim, QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        h.runTicks(320);

        var after = h.core().snapshot();
        var remaining =
                after.units().stream().filter(unit -> unit.handle() == victim).findFirst();
        assertThat(remaining.isEmpty() || remaining.orElseThrow().damage() > 0).isTrue();
        int wood = rules.economy().indexOf("wood");
        assertThat(h.queries().treasury(faction).spent().get(wood)).isPositive();
        assertThat(h.queries().buildings()).anySatisfy(b -> {
            assertThat(b.template()).isEqualTo(house);
            assertThat(b.state()).isEqualTo(BuildingStore.COMPLETE);
        });

        var journal = h.core().journal();
        var early = ReplayDriver.seekToTick(journal, beforeBoundary, templates);
        var late = ReplayDriver.seekToTick(journal, h.tick(), templates);
        assertThat(early.segmentIndex()).isZero();
        assertThat(late.segmentIndex()).isEqualTo(1);
        assertSeekState(early, before, beforeHash);
        assertSeekState(late, after, h.stateHash());
    }

    private static int spawnForSeek(SimHarness h, TemplateId template, FactionSlot faction, Vec2d position) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(template, faction, position, 1, 0));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(event -> ((UnitCreated) event).handle())
                .findFirst()
                .orElseThrow();
    }

    private static void assertSeekState(SeekResult seek, MatchSnapshot live, long stateHash) {
        assertThat(seek.checkpointsMatched()).isTrue();
        assertThat(seek.stateHash()).isEqualTo(stateHash);
        assertThat(seek.snapshot().treasury()).isEqualTo(live.treasury());
        assertThat(seek.snapshot().units()).hasSameSizeAs(live.units());
        assertThat(seek.snapshot().buildings()).hasSameSizeAs(live.buildings());
    }

    @Test
    void refusesTicksOutsideTheRingAndReportsDivergenceIncludingAtBoundary() {
        var templates = TemplateSet.builtin();
        var h = SimHarness.builder()
                .journal(JournalSink.ring(2 * Journal.SEGMENT_TICKS))
                .build();
        h.runTicks(3 * Journal.SEGMENT_TICKS + 41);
        Journal ring = h.core().journal();
        assertThat(ring.startTick()).isPositive();
        assertThatThrownBy(() -> ReplayDriver.seekToTick(ring, ring.startTick() - 1, templates))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReplayDriver.seekToTick(ring, ring.lastTick() + 1, templates))
                .isInstanceOf(IllegalArgumentException.class);

        List<Journal.Segment> segments = new ArrayList<>(ring.segments());
        Journal.Segment first = segments.getFirst();
        long corruptTick = first.lastTick();
        long[] hashes = first.checkpointHashes();
        long expected = hashes[hashes.length - 1] ^ 1;
        hashes[hashes.length - 1] = expected;
        segments.set(
                0,
                new Journal.Segment(
                        first.start(), first.lastTick(), first.nonEmptyTicks(), first.checkpointTicks(), hashes));
        SeekResult seek =
                ReplayDriver.seekToTick(new Journal(ring.checkpointEvery(), segments), corruptTick, templates);
        assertThat(seek.stepsReplayed()).isZero();
        assertThat(seek.checkpointsMatched()).isFalse();
        assertThat(seek.firstDivergentCheckpoint()).isEqualTo(corruptTick);
        assertThat(seek.expectedHash()).isEqualTo(expected);
        assertThat(seek.actualHash()).isEqualTo(expected ^ 1);

        Journal.Segment last = segments.getLast();
        long checkpoint = last.checkpointTicks()[0];
        long[] lastHashes = last.checkpointHashes();
        lastHashes[0] ^= 1;
        Journal corrupt = new Journal(
                ring.checkpointEvery(),
                List.of(new Journal.Segment(
                        last.start(), last.lastTick(), last.nonEmptyTicks(), last.checkpointTicks(), lastHashes)));
        assertThat(ReplayDriver.seekToTick(corrupt, checkpoint - 1, templates).checkpointsMatched())
                .isTrue();
        assertThat(ReplayDriver.seekToTick(corrupt, checkpoint, templates).firstDivergentCheckpoint())
                .isEqualTo(checkpoint);
    }

    @Test
    @Tag("replaySeekPerf")
    void seeksNearTheEndOfARecordedFiveMinuteMatchInUnderFiveSeconds() {
        var h = SimHarness.builder().size(64, 64).build();
        var west = UnitSet.of(h.spawn(new FactionSlot(0), new Vec2d(8, 8), 8, 2));
        var east = UnitSet.of(h.spawn(new FactionSlot(1), new Vec2d(50, 50), 8, 2));
        long lastTick = 6L * Journal.SEGMENT_TICKS - 1;
        for (int i = 0; i < 6; i++) {
            boolean advance = i % 2 == 0;
            h.submit(PlayerSlot.ADMIN, Move.replace(west, advance ? new Vec2d(24, 20) : new Vec2d(8, 8)));
            h.submit(PlayerSlot.ADMIN, Move.replace(east, advance ? new Vec2d(39, 40) : new Vec2d(50, 50)));
            long end = Math.min(lastTick, (i + 1L) * Journal.SEGMENT_TICKS);
            h.runTicks(Math.toIntExact(end - h.tick()));
        }
        Journal journal = h.core().journal();
        assertThat(journal.segments()).hasSize(6);
        assertThat(journal.segments())
                .allMatch(segment -> !segment.nonEmptyTicks().isEmpty());
        var templates = TemplateSet.builtin();
        SeekResult seek = assertTimeout(
                Duration.ofSeconds(5), () -> ReplayDriver.seekToTick(journal, journal.lastTick(), templates));
        assertThat(seek.checkpointsMatched()).isTrue();
        assertThat(seek.stateHash()).isEqualTo(h.stateHash());
        assertThat(seek.stepsReplayed()).isLessThan(Journal.SEGMENT_TICKS);
        assertThat(ReplayDriver.replay(journal, templates).finalHash()).isEqualTo(seek.stateHash());
    }
}
