package dev.strategos.mod.server.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.nav.MobilityClass;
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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PATH-14 (T20 slice B): the water grid's summary as the third slot of an area's region files (format 3). */
class AreaTerrainStoreWaterTest {
    private static final int PAGES_X = 40;
    private static final int PAGES_Z = 4;
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final MatchBounds BOUNDS =
            new MatchBounds(PAGES_X * 16, PAGES_Z * 16, 0, 16, 1.0, ChunkMask.full(PAGES_X, PAGES_Z));
    private static final TemplateId SHIP = new TemplateId("strategos:unit/naval_test");

    private static TemplateSet ships() {
        return new TemplateSet(List.of(new UnitTemplate(
                SHIP,
                0,
                "Ship",
                List.of(),
                0.1875,
                45,
                "naval",
                "strategos:unit_humanoid",
                "humanoid",
                "",
                0.6f,
                1.8f,
                0.4)));
    }

    /** The built-in units without the naval ones: a match with no content that can put a ship on the water. */
    private static TemplateSet landOnly() {
        return new TemplateSet(TemplateSet.builtin().all().stream()
                .filter(u -> !"naval".equals(u.mobility()))
                .toList());
    }

    private static VoxelWorld lake() {
        VoxelWorld w = VoxelFixtures.flat(PAGES_X * 16, PAGES_Z * 16, 16, 4);
        for (int x = 4; x < PAGES_X * 16 - 4; x++) {
            for (int z = 20; z < 44; z++) {
                w.fill(x, 0, z, x, 1, z, VoxelFixtures.SOLID);
                w.fill(x, 2, z, x, 3, z, VoxelFixtures.WATER);
                w.fill(x, 4, z, x, 15, z, VoxelFixtures.AIR);
            }
        }
        return w;
    }

    /** An open-world strip with evicted middle pages; with {@code ships} a ship's order builds the water grid. */
    private static SimHarness scene(boolean ships) {
        MatchRules rules = MatchRules.DEFAULTS
                .withPlay(new PlayRules(Victory.NONE, false, true, false))
                .withResidentPages(64);
        SimHarness.Builder builder = SimHarness.builder().bounds(BOUNDS).rules(rules);
        SimHarness h = builder.templates(ships ? ships() : landOnly()).build();
        h.publishAll(lake());
        if (ships) {
            int[] west = h.spawn(F0, new Vec2d(6.5, 30.5), 1, 0);
            h.spawn(F0, new Vec2d(PAGES_X * 16 - 6.5, 30.5), 1, 0);
            h.submit(PlayerSlot.ADMIN, Move.replace(UnitSet.of(west), new Vec2d(PAGES_X * 16 - 12.5, 30.5)));
        } else {
            h.spawn(F0, new Vec2d(6.5, 30.5), 1, 0);
            h.spawn(F0, new Vec2d(PAGES_X * 16 - 6.5, 30.5), 1, 0);
        }
        h.runTicks(12);
        return h;
    }

    private static int waterSummaries(MatchQueries q) {
        int n = 0;
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            n += q.pageSummary(p, MobilityClass.NAVAL) != null ? 1 : 0;
        }
        return n;
    }

    private static AreaTerrainStore store(Path dir) {
        return AreaTerrainStore.create(dir, BOUNDS, AreaTerrainStoreWaterTest::runInline, w -> {});
    }

    private static int version(byte[] file) {
        return ByteBuffer.wrap(file).getInt(4);
    }

    private static void reseal(byte[] file) {
        CRC32 crc = new CRC32();
        crc.update(file, 0, file.length - 4);
        ByteBuffer.wrap(file).putInt(file.length - 4, (int) crc.getValue());
    }

    /** Where the third length of the first entry that has a water slot sits in {@code file}. */
    private static int waterLengthAt(byte[] file) {
        ByteBuffer buf = ByteBuffer.wrap(file);
        int count = buf.getInt(16);
        int at = 20;
        for (int i = 0; i < count; i++) {
            byte flags = file[at + 12];
            at += 13;
            if (flags == RegionFile.FLAG_RESIDENT) {
                at += 4 + buf.getInt(at);
            } else {
                at += 4 + buf.getInt(at);
                at += 4 + buf.getInt(at);
                if ((flags & RegionFile.FLAG_WATER) != 0) {
                    return at;
                }
            }
        }
        throw new IllegalStateException("no water slot");
    }

    @Test
    void aWaterAreaRoundTripsAsFormat3WithItsSummariesAndTheSameStateHash(@TempDir Path dir) throws IOException {
        SimHarness live = scene(true);
        int summaries = waterSummaries(live.queries());
        assertThat(summaries)
                .as("the channel's evicted pages kept a water summary")
                .isGreaterThan(20);

        AreaTerrainStore writer = store(dir);
        writer.saveDirty(live.queries());
        writer.awaitPendingWrites();
        try (var files = Files.list(dir)) {
            assertThat(files.map(f -> version(read(f))).toList()).contains(RegionFile.FORMAT_WATER_VERSION);
        }

        AreaTerrainStore reader = store(dir);
        reader.load();
        JsonElement json =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        MatchSnapshot decoded = MatchSnapshotCodec.decode(
                        new Dynamic<>(JsonOps.INSTANCE, json), Migrations.production())
                .getOrThrow();
        SimHarness restored = SimHarness.restore(decoded, ships(), reader.sliceSource(), reader.summarySource());
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        assertThat(waterSummaries(restored.queries())).isEqualTo(summaries);
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            assertThat(restored.queries().pageSummary(p, MobilityClass.NAVAL))
                    .as("page %d", p)
                    .isEqualTo(live.queries().pageSummary(p, MobilityClass.NAVAL));
        }

        // saving again changes nothing: the water slot is part of what is compared
        writer.saveDirty(live.queries());
        assertThat(writer.hasPendingWrites()).isFalse();
    }

    @Test
    void aDryAreaWritesFormat2BytesAndAFormat2FileStillReads(@TempDir Path dir) throws Exception {
        SimHarness dry = scene(false);
        assertThat(waterSummaries(dry.queries())).isZero();
        AreaTerrainStore writer = store(dir);
        writer.saveDirty(dry.queries());
        writer.awaitPendingWrites();

        Path file = dir.resolve(RegionFile.fileName(0, 0));
        byte[] bytes = Files.readAllBytes(file);
        assertThat(version(bytes)).isEqualTo(RegionFile.FORMAT_VERSION).isEqualTo(2);
        List<RegionFile.Entry> entries = RegionFile.decode(bytes, 0, 0, PAGES_X, PAGES_Z);
        assertThat(entries).isNotEmpty();
        assertThat(entries).allSatisfy(e -> assertThat(e.water()).isNull());
        List<RegionFile.Entry> threeArg = new ArrayList<>();
        for (RegionFile.Entry e : entries) {
            threeArg.add(e.isSummary() ? RegionFile.Entry.summary(e.pageIndex(), e.infantry(), e.large()) : e);
        }
        assertThat(RegionFile.encode(0, 0, threeArg)).as("format 2's own bytes").isEqualTo(bytes);

        AreaTerrainStore reader = store(dir);
        reader.load();
        int summary = (int) entries.stream().filter(RegionFile.Entry::isSummary).count();
        assertThat(summary).isPositive();
        for (RegionFile.Entry e : entries) {
            if (e.isSummary()) {
                assertThat(reader.summarySource().summary(e.pageIndex(), MobilityClass.INFANTRY))
                        .isEqualTo(e.infantry());
                assertThat(reader.summarySource().summary(e.pageIndex(), MobilityClass.NAVAL))
                        .isNull();
            }
        }
    }

    @Test
    void aMalformedWaterSlotIsRefusedAsAnyOtherMalformationIs(@TempDir Path dir) throws Exception {
        SimHarness live = scene(true);
        AreaTerrainStore writer = store(dir);
        writer.saveDirty(live.queries());
        writer.awaitPendingWrites();
        byte[] good = null;
        int rx = 0;
        for (int r = 0; r < 2 && good == null; r++) {
            byte[] bytes = Files.readAllBytes(dir.resolve(RegionFile.fileName(r, 0)));
            if (version(bytes) == RegionFile.FORMAT_WATER_VERSION) {
                good = bytes;
                rx = r;
            }
        }
        assertThat(good).isNotNull();
        int region = rx;
        byte[] source = good;
        assertThat(RegionFile.decode(source, region, 0, PAGES_X, PAGES_Z)).isNotEmpty();

        byte[] asFormat2 = source.clone(); // a water flag a format-2 file may not carry
        ByteBuffer.wrap(asFormat2).putInt(4, RegionFile.FORMAT_VERSION);
        reseal(asFormat2);
        assertThatThrownBy(() -> RegionFile.decode(asFormat2, region, 0, PAGES_X, PAGES_Z))
                .isInstanceOf(RegionFile.DecodeException.class);

        for (int length : new int[] {0, -1, Integer.MAX_VALUE}) {
            byte[] bad = source.clone();
            ByteBuffer.wrap(bad).putInt(waterLengthAt(bad), length);
            reseal(bad);
            assertThatThrownBy(() -> RegionFile.decode(bad, region, 0, PAGES_X, PAGES_Z))
                    .as("water length %d", length)
                    .isInstanceOf(RegionFile.DecodeException.class);
        }

        byte[] truncated = new byte[source.length - 8];
        System.arraycopy(source, 0, truncated, 0, truncated.length - 4);
        reseal(truncated);
        assertThatThrownBy(() -> RegionFile.decode(truncated, region, 0, PAGES_X, PAGES_Z))
                .isInstanceOf(RegionFile.DecodeException.class);

        // the store treats such a file as it treats every unreadable one: one warning, its pages absent
        Files.write(dir.resolve(RegionFile.fileName(region, 0)), asFormat2);
        List<String> warnings = new ArrayList<>();
        AreaTerrainStore reader =
                AreaTerrainStore.create(dir, BOUNDS, AreaTerrainStoreWaterTest::runInline, warnings::add);
        reader.load();
        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst()).contains(RegionFile.fileName(region, 0));
    }

    @Test
    void aFormat2FileBuiltByHandReadsAndReEncodesToTheSameBytes() throws Exception {
        MatchQueries q = scene(false).queries();
        int resident = -1;
        int summary = -1;
        for (int p = 0; p < PAGES_X * PAGES_Z; p++) {
            if ((p % PAGES_X) >= 32) {
                continue; // region (0, 0) only
            }
            if (resident < 0 && q.pageState(p) == MatchQueries.PageState.RESIDENT) {
                resident = p;
            }
            if (summary < 0 && q.pageState(p) == MatchQueries.PageState.SUMMARY) {
                summary = p;
            }
        }
        assertThat(resident).isNotNegative();
        assertThat(summary).isNotNegative();
        int first = Math.min(resident, summary);
        byte[] slice = q.pageSlice(resident);
        byte[] inf = q.pageSummary(summary, MobilityClass.INFANTRY).encode();
        byte[] lrg = q.pageSummary(summary, MobilityClass.LARGE).encode();

        // written as the format-2 layout is documented, not through RegionFile.encode
        ByteBuffer buf = ByteBuffer.allocate(20 + 2 * 13 + 4 + slice.length + 8 + inf.length + lrg.length + 4);
        buf.putInt(0x53415247).putInt(2).putInt(0).putInt(0).putInt(2);
        for (int page : first == resident ? new int[] {resident, summary} : new int[] {summary, resident}) {
            if (page == resident) {
                buf.putInt(page).putLong(q.pageSliceHash(page)).put((byte) 1);
                buf.putInt(slice.length).put(slice);
            } else {
                buf.putInt(page).putLong(0L).put((byte) 2);
                buf.putInt(inf.length).put(inf).putInt(lrg.length).put(lrg);
            }
        }
        byte[] file = buf.array();
        reseal(file);

        List<RegionFile.Entry> entries = RegionFile.decode(file, 0, 0, PAGES_X, PAGES_Z);
        assertThat(entries).hasSize(2);
        RegionFile.Entry s =
                entries.stream().filter(RegionFile.Entry::isSummary).findFirst().orElseThrow();
        assertThat(s.pageIndex()).isEqualTo(summary);
        assertThat(s.infantry()).isEqualTo(q.pageSummary(summary, MobilityClass.INFANTRY));
        assertThat(s.water()).isNull();
        assertThat(RegionFile.encode(0, 0, entries)).isEqualTo(file);
    }

    @Test
    void aFlippedBitInTheWaterSlotFailsTheChecksum(@TempDir Path dir) throws Exception {
        AreaTerrainStore writer = store(dir);
        writer.saveDirty(scene(true).queries());
        writer.awaitPendingWrites();
        for (int r = 0; r < 2; r++) {
            byte[] bytes = Files.readAllBytes(dir.resolve(RegionFile.fileName(r, 0)));
            if (version(bytes) != RegionFile.FORMAT_WATER_VERSION) {
                continue;
            }
            bytes[waterLengthAt(bytes) + 8] ^= 0x01; // inside the water summary, the seal left alone
            int region = r;
            assertThatThrownBy(() -> RegionFile.decode(bytes, region, 0, PAGES_X, PAGES_Z))
                    .isInstanceOf(RegionFile.DecodeException.class)
                    .hasMessageContaining("CRC32");
            return;
        }
        throw new AssertionError("no format-3 region was written");
    }

    private static byte[] read(Path f) {
        try {
            return Files.readAllBytes(f);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CompletableFuture<Void> runInline(Runnable task) {
        task.run();
        return CompletableFuture.completedFuture(null);
    }
}
