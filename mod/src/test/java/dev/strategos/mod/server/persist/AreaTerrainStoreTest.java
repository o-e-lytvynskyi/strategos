package dev.strategos.mod.server.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageBuilder;
import dev.strategos.core.sim.nav.PageCoord;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L2 tests and M13 §2.3 measurement for {@link AreaTerrainStore} and {@link RegionFile}. */
class AreaTerrainStoreTest {
    private static TerrainPage buildPage(VoxelWorld world, int px, int pz) {
        PageCoord coord = new PageCoord(px, pz);
        return TerrainPage.build(coord, world.slice(coord), new PageBuilder(MobilityClass.INFANTRY));
    }

    private static MatchBounds maskedBounds(int pagesX, int pagesZ) {
        return new MatchBounds(pagesX * 16, pagesZ * 16, 0, 16, 1.0, ChunkMask.full(pagesX, pagesZ));
    }

    @Test
    void regionEncodeDecodeRoundTripAndCanonicalBytes() throws Exception {
        int pagesX = 40;
        int pagesZ = 8;
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        world.fill(10, 1, 10, 20, 3, 20, VoxelFixtures.SOLID);
        SimHarness h = SimHarness.builder()
                .bounds(maskedBounds(pagesX, pagesZ))
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        h.publishAll(world);
        h.runTicks(20); // evicts most pages to SUMMARY, leaves 64 RESIDENT

        MatchQueries q = h.queries();
        List<RegionFile.Entry> entries = new ArrayList<>();
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < 32; px++) {
                int p = pz * pagesX + px;
                if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                    byte[] slice = q.pageSlice(p);
                    assertThat(slice).isNotNull();
                    entries.add(RegionFile.Entry.resident(p, q.pageSliceHash(p), slice));
                } else if (q.pageState(p) == MatchQueries.PageState.SUMMARY) {
                    entries.add(RegionFile.Entry.summary(
                            p, q.pageSummary(p, MobilityClass.INFANTRY), q.pageSummary(p, MobilityClass.LARGE)));
                }
            }
        }
        assertThat(entries.stream().filter(RegionFile.Entry::isResident).count())
                .isPositive();
        assertThat(entries.stream().filter(RegionFile.Entry::isSummary).count()).isPositive();

        byte[] encodedA = RegionFile.encode(0, 0, entries);
        byte[] encodedB = RegionFile.encode(0, 0, entries);
        assertThat(encodedA).isEqualTo(encodedB); // canonical encoding

        List<RegionFile.Entry> decoded = RegionFile.decode(encodedA, 0, 0, pagesX, pagesZ);
        assertThat(decoded).hasSameSizeAs(entries);
        for (int i = 0; i < entries.size(); i++) {
            RegionFile.Entry expected = entries.get(i);
            RegionFile.Entry actual = decoded.get(i);
            assertThat(actual.pageIndex()).isEqualTo(expected.pageIndex());
            assertThat(actual.flags()).isEqualTo(expected.flags());
            assertThat(actual.sliceHash()).isEqualTo(expected.sliceHash());
            assertThat(actual.sliceBytes()).isEqualTo(expected.sliceBytes());
            assertThat(actual.infantry()).isEqualTo(expected.infantry());
            assertThat(actual.large()).isEqualTo(expected.large());
        }

        // Wrong region coords or trailing byte rejected.
        assertThatThrownBy(() -> RegionFile.decode(encodedA, 1, 0, pagesX, pagesZ))
                .isInstanceOf(RegionFile.DecodeException.class);
        byte[] withExtra = Arrays.copyOf(encodedA, encodedA.length + 1);
        assertThatThrownBy(() -> RegionFile.decode(withExtra, 0, 0, pagesX, pagesZ))
                .isInstanceOf(RegionFile.DecodeException.class);
    }

    @Test
    void flippedByteMakesRegionUnreadableWithOneWarningAndNoThrow(@TempDir Path dir) throws IOException {
        int pagesX = 40;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        h.publishAll(world);
        h.runTicks(20);

        AreaTerrainStore writer = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        writer.saveDirty(h.queries());
        writer.awaitPendingWrites();

        Path r00 = dir.resolve(RegionFile.fileName(0, 0));
        byte[] bytes = Files.readAllBytes(r00);
        bytes[bytes.length / 2] ^= 0x40;
        Files.write(r00, bytes);

        List<String> warnings = new ArrayList<>();
        AreaTerrainStore reader = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, warnings::add);
        reader.load();

        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst()).contains("r.0.0.bin");

        // Region (0, 0) pages are missing, while region (1, 0) pages remain readable.
        MatchQueries q = h.queries();
        int p00 = 0; // page (0, 0) -> summary
        assertThat(q.pageState(p00)).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(reader.summarySource().summary(p00, MobilityClass.INFANTRY)).isNull();
        assertThat(reader.summarySource().summary(p00, MobilityClass.LARGE)).isNull();

        int p10 = 7 * pagesX + 35; // in region (1, 0), resident
        assertThat(q.pageState(p10)).isEqualTo(MatchQueries.PageState.RESIDENT);
        assertThat(reader.sliceSource().slice(q.pageSliceHash(p10))).isEqualTo(q.pageSlice(p10));
    }

    @Test
    void failedRegionWriteIsRetriedAtTheNextSaveEvenWithoutChanges(@TempDir Path root) throws IOException {
        int pagesX = 40;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        h.publishAll(world);
        h.runTicks(20);

        Path dir = root.resolve("store");
        Files.writeString(dir, "a file where the store's directory belongs"); // every region write fails
        List<String> warnings = new ArrayList<>();
        AreaTerrainStore store = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, warnings::add);
        assertThat(store.saveDirty(h.queries())).isEqualTo(2);
        store.awaitPendingWrites();
        assertThat(warnings).hasSize(2);

        Files.delete(dir);
        assertThat(store.saveDirty(h.queries())).isEqualTo(2); // nothing changed, but both writes had failed
        store.awaitPendingWrites();
        assertThat(dir.resolve(RegionFile.fileName(0, 0))).exists();
        assertThat(dir.resolve(RegionFile.fileName(1, 0))).exists();
        assertThat(store.saveDirty(h.queries())).isZero();
    }

    @Test
    void onlyDirtyRegionsRewrittenAcrossSavesAndAtomicWriteLeavesNoTempFile(@TempDir Path dir) throws IOException {
        int pagesX = 40;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(400))
                .build();
        h.publishAll(world);
        h.step();

        AtomicInteger tasksSubmitted = new AtomicInteger();
        Executor counting = r -> {
            tasksSubmitted.incrementAndGet();
            r.run();
        };
        AreaTerrainStore store =
                AreaTerrainStore.create(dir, bounds, r -> CompletableFuture.runAsync(r, counting), w -> {});

        // Save 1: both regions (0, 0) and (1, 0) are dirty.
        int firstDirty = store.saveDirty(h.queries());
        store.awaitPendingWrites();
        assertThat(firstDirty).isEqualTo(2);
        assertThat(tasksSubmitted.get()).isEqualTo(2);

        // No .tmp files left behind.
        try (Stream<Path> files = Files.list(dir)) {
            List<String> names =
                    files.map(p -> p.getFileName().toString()).sorted().toList();
            assertThat(names).containsExactly("r.0.0.bin", "r.1.0.bin");
        }

        // Save 2 with no changes: 0 regions dirty, 0 writes.
        int cleanDirty = store.saveDirty(h.queries());
        assertThat(cleanDirty).isZero();
        assertThat(tasksSubmitted.get()).isEqualTo(2);

        // Change one page in region (0, 0) only; region (1, 0) is unchanged.
        world.fill(2, 1, 2, 6, 4, 6, VoxelFixtures.SOLID);
        h.publish(buildPage(world, 0, 0));
        h.step();

        int secondDirty = store.saveDirty(h.queries());
        store.awaitPendingWrites();
        assertThat(secondDirty).isEqualTo(1);
        assertThat(tasksSubmitted.get()).isEqualTo(3);

        try (Stream<Path> files = Files.list(dir)) {
            List<String> names =
                    files.map(p -> p.getFileName().toString()).sorted().toList();
            assertThat(names).containsExactly("r.0.0.bin", "r.1.0.bin");
        }
    }

    @Test
    void restoreReadsBackSavedResidencyWithEqualSlicesSummariesAndStateHash(@TempDir Path dir) {
        int pages = 12;
        MatchBounds bounds = maskedBounds(pages, pages);
        VoxelWorld world = VoxelFixtures.flat(pages * 16, pages * 16, 16, 1);
        world.fill(140, 1, 120, 140, 4, 150, VoxelFixtures.SOLID);

        SimHarness live = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        live.publishAll(world);
        live.runTicks(5);
        int[] f0 = live.spawn(new FactionSlot(0), new Vec2d(136.5, 136.5), 3, 2.0);
        live.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(f0), new Vec2d(152.5, 136.5)));
        live.runTicks(15);

        AreaTerrainStore writer = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        writer.saveDirty(live.queries());
        writer.awaitPendingWrites();

        JsonElement json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();

        List<String> warnings = new ArrayList<>();
        AreaTerrainStore reader = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, warnings::add);
        reader.load();
        assertThat(warnings).isEmpty();

        SimHarness restored =
                SimHarness.restore(decoded, TemplateSet.builtin(), reader.sliceSource(), reader.summarySource());
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        MatchQueries lq = live.queries();
        MatchQueries rq = restored.queries();
        for (int p = 0; p < pages * pages; p++) {
            assertThat(rq.pageState(p)).isEqualTo(lq.pageState(p));
            if (lq.pageState(p) == MatchQueries.PageState.RESIDENT) {
                assertThat(rq.pageSlice(p)).isEqualTo(lq.pageSlice(p));
            } else if (lq.pageState(p) == MatchQueries.PageState.SUMMARY) {
                assertThat(rq.pageSummary(p, MobilityClass.INFANTRY))
                        .isEqualTo(lq.pageSummary(p, MobilityClass.INFANTRY));
                assertThat(rq.pageSummary(p, MobilityClass.LARGE)).isEqualTo(lq.pageSummary(p, MobilityClass.LARGE));
            }
        }

        live.runTicks(50);
        restored.runTicks(50);
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
    }

    @Test
    void measureStoreAt4096ResidentAnd1024SummaryPages(@TempDir Path dir) throws Exception {
        int pagesX = 80;
        int pagesZ = 64;
        int totalPages = pagesX * pagesZ; // 5,120 pages
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);

        // Synthetic varied terrain: undulating ground + ridges per page so slices and summaries vary.
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(4_096))
                .build();
        PageBuilder builder = new PageBuilder(MobilityClass.INFANTRY);
        for (int pz = 0; pz < pagesZ; pz++) {
            for (int px = 0; px < pagesX; px++) {
                short[] voxels = new short[VoxelSlice.SIDE * VoxelSlice.SIDE * 16];
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        int wx = px * 16 + x;
                        int wz = pz * 16 + z;
                        int ground = 1 + ((wx * 3 + wz * 5 + (wx ^ wz)) & 3);
                        int colBase = (x * 16 + z) * 16;
                        for (int y = 0; y < ground; y++) {
                            voxels[colBase + y] = VoxelFixtures.SOLID;
                        }
                        if (((wx + wz) & 15) == 0 && (x & 3) == 1) {
                            voxels[colBase + ground] = VoxelFixtures.SOLID;
                            voxels[colBase + ground + 1] = VoxelFixtures.SOLID;
                        }
                    }
                }
                VoxelSlice slice = new VoxelSlice(16, voxels);
                h.publish(TerrainPage.build(new PageCoord(px, pz), slice, builder));
            }
        }
        h.runTicks(64); // 1,024 excess / 16 per tick = 64 ticks -> 4,096 RESIDENT + 1,024 SUMMARY

        MatchQueries q = h.queries();
        int residentCount = 0;
        int summaryCount = 0;
        for (int p = 0; p < totalPages; p++) {
            if (q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                residentCount++;
            } else if (q.pageState(p) == MatchQueries.PageState.SUMMARY) {
                summaryCount++;
            }
        }
        assertThat(residentCount).isEqualTo(4_096);
        assertThat(summaryCount).isEqualTo(1_024);

        ExecutorService ioPool = Executors.newFixedThreadPool(4);
        try {
            AreaTerrainStore store =
                    AreaTerrainStore.create(dir, bounds, r -> CompletableFuture.runAsync(r, ioPool), w -> {});
            long serverStart = System.nanoTime();
            int dirty = store.saveDirty(q);
            long serverNanos = System.nanoTime() - serverStart;
            store.awaitPendingWrites();
            long ioTotalNanos = System.nanoTime() - serverStart;
            long encodeNanos = store.lastBatchEncodeNanos();

            long diskBytes = 0;
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.toList()) {
                    diskBytes += Files.size(f);
                }
            }

            // Incremental save with no changes (typical idle autosave).
            long cleanStart = System.nanoTime();
            int cleanDirty = store.saveDirty(q);
            long cleanNanos = System.nanoTime() - cleanStart;

            double serverMs = serverNanos / 1_000_000.0;
            double encodeMs = encodeNanos / 1_000_000.0;
            double ioTotalMs = ioTotalNanos / 1_000_000.0;
            double cleanMs = cleanNanos / 1_000_000.0;

            System.out.printf(
                    "MEASUREMENT: AreaTerrainStore at 4,096 RESIDENT + 1,024 SUMMARY (%d regions)%n"
                            + "  server-thread (compare + gather): %.2f ms (bound 100 ms); clean compare: %.2f ms%n"
                            + "  IO-thread encode (CPU sum): %.2f ms; wall save+write: %.2f ms%n"
                            + "  bytes on disk: %d B (%.2f MB)%n",
                    dirty, serverMs, cleanMs, encodeMs, ioTotalMs, diskBytes, diskBytes / (1024.0 * 1024.0));

            assertThat(dirty).isEqualTo(6); // 80x64 pages -> 3x2 regions
            assertThat(cleanDirty).isZero();
            assertThat(serverMs).isLessThan(100.0);
        } finally {
            ioPool.shutdownNow();
        }
    }

    @Test
    void stagedPregenerationSlicesPersistAndReloadAcrossRestart(@TempDir Path root) {
        int pagesX = 8;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        Path areaDir =
                root.resolve("data").resolve("strategos").resolve("areas").resolve("42");

        AreaTerrainStore preRestart =
                AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        for (int p = 0; p < 20; p++) {
            TerrainPage page = buildPage(world, p % pagesX, p / pagesX);
            preRestart.putCapturedPage(p, page.sliceHash(), page.slice());
        }
        assertThat(preRestart.saveStaged()).isEqualTo(1);
        preRestart.awaitPendingWrites();

        AreaTerrainStore afterRestart =
                AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        afterRestart.load();
        assertThat(afterRestart.capturedPageCount()).isEqualTo(20);
        for (int p = 20; p < pagesX * pagesZ; p++) {
            TerrainPage page = buildPage(world, p % pagesX, p / pagesX);
            afterRestart.putCapturedPage(p, page.sliceHash(), page.slice());
        }
        assertThat(afterRestart.saveStaged()).isEqualTo(1);
        afterRestart.awaitPendingWrites();

        AreaTerrainStore matchReader =
                AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        matchReader.load();
        assertThat(matchReader.capturedPageCount()).isEqualTo(pagesX * pagesZ);
        for (int p = 0; p < pagesX * pagesZ; p++) {
            assertThat(matchReader.capturedSlice(p)).isNotNull().isNotEmpty();
        }
    }

    @Test
    void savingAMatchWhosePagesAreNotPublishedYetKeepsThePregeneratedRegions(@TempDir Path root) {
        int pagesX = 8;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        Path areaDir = root.resolve("areas").resolve("7");
        AreaTerrainStore pregen = AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        for (int p = 0; p < pagesX * pagesZ; p++) {
            TerrainPage page = buildPage(world, p % pagesX, p / pagesX);
            pregen.putCapturedPage(p, page.sliceHash(), page.slice());
        }
        pregen.saveStaged();
        pregen.awaitPendingWrites();
        Path region = areaDir.resolve(RegionFile.fileName(0, 0));
        assertThat(region).exists();

        // A match made on the area saves before any of its pages is built from the store: all still UNPUBLISHED.
        SimHarness fresh = SimHarness.builder().bounds(bounds).build();
        AreaTerrainStore matchStore =
                AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        matchStore.load();
        assertThat(matchStore.saveDirty(fresh.queries())).isZero();
        matchStore.awaitPendingWrites();

        assertThat(region)
                .as("the area's stored terrain survives an early save")
                .exists();
        AreaTerrainStore reader = AreaTerrainStore.create(areaDir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        reader.load();
        assertThat(reader.capturedPageCount()).isEqualTo(pagesX * pagesZ);
    }

    @Test
    void aStagedPageIsDurableOnlyOnceItsRegionWriteCompleted(@TempDir Path root) {
        MatchBounds bounds = maskedBounds(8, 8);
        VoxelWorld world = VoxelFixtures.flat(8 * 16, 8 * 16, 16, 1);
        List<Runnable> queued = new ArrayList<>();
        AreaTerrainStore store = AreaTerrainStore.create(
                root.resolve("a"),
                bounds,
                task -> {
                    CompletableFuture<Void> done = new CompletableFuture<>();
                    queued.add(() -> {
                        task.run();
                        done.complete(null);
                    });
                    return done;
                },
                w -> {});
        TerrainPage page = buildPage(world, 0, 0);
        store.putCapturedPage(0, page.sliceHash(), page.slice());

        assertThat(store.isPageDurable(0)).as("staged in memory").isFalse();
        store.saveStagedIfIdle();
        assertThat(store.isPageDurable(0)).as("queued, not written").isFalse();
        assertThat(store.hasPendingWrites()).isTrue();

        queued.forEach(Runnable::run);

        assertThat(store.isPageDurable(0)).as("written").isTrue();
        assertThat(store.hasPendingWrites()).isFalse();
        assertThat(store.hasFailedWrites()).isFalse();
    }

    @Test
    void formatVersionOneRegionIsRejectedAndTreatedAsAbsentAtLoad(@TempDir Path dir) throws IOException {
        assertThat(RegionFile.FORMAT_VERSION).isEqualTo(2);
        int pagesX = 40;
        int pagesZ = 8;
        MatchBounds bounds = maskedBounds(pagesX, pagesZ);
        VoxelWorld world = VoxelFixtures.flat(pagesX * 16, pagesZ * 16, 16, 1);
        SimHarness h = SimHarness.builder()
                .bounds(bounds)
                .rules(MatchRules.DEFAULTS.withResidentPages(64))
                .build();
        h.publishAll(world);
        h.runTicks(20);

        AreaTerrainStore writer = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, w -> {});
        writer.saveDirty(h.queries());
        writer.awaitPendingWrites();

        // Rewrite r.0.0.bin's header format version from 2 to 1 with a valid CRC32.
        Path r00 = dir.resolve(RegionFile.fileName(0, 0));
        byte[] v1Bytes = Files.readAllBytes(r00);
        ByteBuffer buf = ByteBuffer.wrap(v1Bytes);
        buf.putInt(4, 1);
        CRC32 crc = new CRC32();
        crc.update(v1Bytes, 0, v1Bytes.length - 4);
        buf.putInt(v1Bytes.length - 4, (int) crc.getValue());
        Files.write(r00, v1Bytes);

        assertThatThrownBy(() -> RegionFile.decode(v1Bytes, 0, 0, pagesX, pagesZ))
                .isInstanceOf(RegionFile.DecodeException.class)
                .hasMessageContaining("unsupported format version 1");

        List<String> warnings = new ArrayList<>();
        AreaTerrainStore reader = AreaTerrainStore.create(dir, bounds, AreaTerrainStoreTest::runInline, warnings::add);
        reader.load();

        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst()).contains("r.0.0.bin");

        // Region (0, 0) pages are absent (so rebuilt at load), while region (1, 0) remains readable.
        MatchQueries q = h.queries();
        int p00 = 0;
        assertThat(q.pageState(p00)).isEqualTo(MatchQueries.PageState.SUMMARY);
        assertThat(reader.summarySource().summary(p00, MobilityClass.INFANTRY)).isNull();
        assertThat(reader.summarySource().summary(p00, MobilityClass.LARGE)).isNull();
        int p10 = 7 * pagesX + 35;
        assertThat(q.pageState(p10)).isEqualTo(MatchQueries.PageState.RESIDENT);
        assertThat(reader.sliceSource().slice(q.pageSliceHash(p10))).isEqualTo(q.pageSlice(p10));
    }

    private static CompletableFuture<Void> runInline(Runnable task) {
        task.run();
        return CompletableFuture.completedFuture(null);
    }
}
