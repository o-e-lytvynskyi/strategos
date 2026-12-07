package dev.strategos.core.sim.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.PlacementRules;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.sim.nav.Surface;
import dev.strategos.core.sim.nav.SurfaceGrid;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.testkit.Seeds;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.TerrainFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AI-16 (M13 T14): the measurement T15 builds on. On each of the ten captured terrains one AI plays the shipped
 * skirmish opening at the default level for 20 game minutes, headless; every placement refusal, every stalled
 * foundation and the time a working base is reached are recorded and printed as a table. It asserts nothing about the
 * AI's success, only that each run completes and that a run repeats to the same state hash.
 *
 * <p>The setup: slot 0 is the AI under measurement, EXPLORED rules (the AI sees everything: the terrain's rules, not
 * the fog's), no victory rule. Slot 1 is inert (an AI whose script never commands) at the default start farthest from
 * slot 0, so it fights nothing and takes no ground nearby. Slot 0 starts on the flattest 48 x 48 window of the
 * fixture found by {@link #flattest}, a deterministic scan: T15 builds the real finder.
 *
 * <p>Refusals are counted twice: as the AI's site search sees them (every probe of {@code placementRefusal}, repeats
 * included, through {@link KernelAccess#watchPlacementProbes}), and as the server refused a sent PlaceBuilding.
 */
@Tag("slow") // ten 20-minute matches: verifySlow, not verify (core-test-budget)
class NaturalTerrainMeasurementTest {
    static final long TICKS = 24_000;
    static final long STALLED = 1_200;
    static final int WINDOW = 48;
    static final int MARGIN = 32;
    static final int STEP = 8;
    static final int WORKERS = 8;
    static final Path REPORT = Path.of("build/reports/natural-terrain/table.md");

    private static final String IDLE = """
            { "maxWorkers": 0, "ratio": {}, "build": [],
              "attack": { "first": 100000, "every": 100000 }, "sites": [] }""";

    /** What one run measured. */
    record Row(
            String fixture,
            StartSlot start,
            boolean qualified,
            double spread,
            int sent,
            Map<String, Integer> commandRefusals,
            Map<PlacementRules.Rule, Integer> probeRefusals,
            Map<String, Map<PlacementRules.Rule, Integer>> probeByTemplate,
            int probesOk,
            Map<String, Integer> stalled,
            long centre,
            long houses,
            long dropsite,
            long farm,
            long workers,
            int unitsAlive,
            int buildingsDone,
            long hash) {}

    @Test
    void theAiOnTenNaturalTerrains() throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String name : TerrainFixture.BIOMES) {
            rows.add(measure(name));
        }
        Row again = measure("plains");
        assertThat(again.hash())
                .as("plains twice: the same state hash")
                .isEqualTo(rows.getFirst().hash());
        assertThat(again.probeRefusals()).isEqualTo(rows.getFirst().probeRefusals());
        String table = table(rows);
        System.out.println(table);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, table);
        assertThat(rows).hasSize(TerrainFixture.BIOMES.size());
    }

    static Row measure(String name) {
        return measure(name, false);
    }

    /**
     * One run; the AI starts on the flattest window ({@link #flattest}, T14's baseline), or with {@code sites} where
     * {@link StartSites} puts it (T15), the inert slot at the second site.
     */
    static Row measure(String name, boolean sites) {
        TerrainFixture fixture = TerrainFixture.load(name);
        double[] spread = {0};
        StartSlot mine;
        StartSlot far;
        List<StartSlot> defaults = fixture.defaultStartSlots();
        StartSites.Picked found = sites ? sites(fixture) : new StartSites.Picked(List.of(), List.of());
        List<StartSlot> picked = found.starts();
        boolean qualified = !picked.isEmpty() && found.qualified().get(0);
        if (!picked.isEmpty()) {
            mine = picked.get(0);
            far = picked.size() == 2
                    ? picked.get(1)
                    : distance(mine, defaults.get(0)) > distance(mine, defaults.get(1))
                            ? defaults.get(0)
                            : defaults.get(1);
            spread[0] = -1;
        } else {
            mine = flattest(fixture, spread);
            far = distance(mine, defaults.get(0)) > distance(mine, defaults.get(1)) ? defaults.get(0) : defaults.get(1);
        }
        Scenario first = DifficultyTest.firstSkirmish();
        Scenario noVictory = new Scenario(first.map(), "none", first.slots());
        String skirmish = Levels.resolve(HeadlessMatch.read("ai/skirmish.json"), "normal");
        TemplateSet set = TemplateSet.builtin();

        Map<String, Integer> commandRefusals = new TreeMap<>();
        Map<PlacementRules.Rule, Integer> probes = new EnumMap<>(PlacementRules.Rule.class);
        Map<String, Map<PlacementRules.Rule, Integer>> byTemplate = new TreeMap<>();
        int[] counts = new int[2]; // sent, probes ok
        Map<String, Integer> stalled = new TreeMap<>();
        Map<Integer, long[]> lastProgress = new HashMap<>(); // handle -> {progress, since}
        long[] at = {-1, -1, -1, -1, -1};
        int[] done = {0};
        int[] alive = {0};
        int[] sentCount = {0};
        boolean[] installed = {false};

        HeadlessMatch.Result r = HeadlessMatch.run(
                HeadlessMatch.Ground.of(fixture, List.of(mine, far)),
                noVictory,
                Seeds.first("canary"),
                TICKS,
                List.of(skirmish, IDLE),
                (h, out) -> {
                    if (!installed[0]) {
                        installed[0] = true;
                        KernelAccess.watchPlacementProbes(h.core(), code -> {
                            if ((code >> 4 & 15) != 0) {
                                return;
                            }
                            int rule = code & 15;
                            if (rule == 15 || rule == PlacementRules.Rule.AFFORDABLE.rank()) {
                                counts[1]++;
                                return;
                            }
                            PlacementRules.Rule failed = PlacementRules.Rule.values()[rule];
                            probes.merge(failed, 1, Integer::sum);
                            String id = set.byIndex(code >> 8).id().value();
                            byTemplate
                                    .computeIfAbsent(id, k -> new EnumMap<>(PlacementRules.Rule.class))
                                    .merge(failed, 1, Integer::sum);
                        });
                    }
                    for (OutputEvent e : out.events()) {
                        if (e instanceof CommandResult c
                                && c.source() != null
                                && c.source().command() instanceof PlaceBuilding p) {
                            if (c.accepted() > 0 || c.rejected() == 0) {
                                sentCount[0]++;
                            } else {
                                RejectReason why = c.firstReason();
                                commandRefusals.merge(p.template().value() + " " + why, 1, Integer::sum);
                                sentCount[0]++;
                            }
                        }
                    }
                    if (out.tick() % 20 != 0) {
                        return;
                    }
                    watch(h, out.tick(), lastProgress, stalled, at, done, alive);
                },
                false,
                HeadlessMatch.EXPLORED);
        assertThat(r.summary().failure()).as(name).isEmpty();
        assertThat(r.summary().ticks()).as(name).isEqualTo(TICKS);
        return new Row(
                name,
                mine,
                qualified,
                spread[0],
                sentCount[0],
                commandRefusals,
                probes,
                byTemplate,
                counts[1],
                stalled,
                at[0],
                at[1],
                at[2],
                at[3],
                at[4],
                alive[0],
                done[0],
                r.summary().journalHash());
    }

    /** The wood and stone nodes of a fixture, as a match finds them. */
    static List<StartSites.Resource> nodes(TerrainFixture fixture) {
        return StartSites.resources(
                fixture.pagesX(),
                fixture.pagesZ(),
                fixture.minY(),
                p -> fixture.slice(
                        new dev.strategos.core.sim.nav.PageCoord(p % fixture.pagesX(), p / fixture.pagesX())));
    }

    /** T15's {@link StartSites} on a fixture: two starts, or none where the fixture has no room for them. */
    static StartSites.Picked sites(TerrainFixture fixture) {
        return StartSites.pickQualified(StartSites.ofGrid(fixture.grid(), 0), nodes(fixture), List.of(), 2, 270f);
    }

    private static void watch(
            SimHarness h,
            long tick,
            Map<Integer, long[]> lastProgress,
            Map<String, Integer> stalled,
            long[] at,
            int[] done,
            int[] aliveOut) {
        int houses = 0;
        int dropsites = 0;
        int farms = 0;
        int finished = 0;
        boolean centre = false;
        for (BuildingView b : h.core().queries().buildings()) {
            if (b.faction() != 0) {
                continue;
            }
            String id = b.template().value();
            if (id.endsWith("/civic_centre")) {
                centre = true;
            }
            if (b.state() == BuildingStore.COMPLETE) {
                finished++;
                houses += id.endsWith("/house") ? 1 : 0;
                farms += id.endsWith("/field") ? 1 : 0;
                dropsites += !id.endsWith("/civic_centre") && !b.dropsite().isEmpty() ? 1 : 0;
                lastProgress.remove(b.handle());
                continue;
            }
            long[] seen = lastProgress.get(b.handle());
            if (seen == null || seen[0] != b.progress()) {
                lastProgress.put(b.handle(), new long[] {b.progress(), tick, 0});
            } else if (seen[2] == 0 && tick - seen[1] >= STALLED) {
                seen[2] = 1;
                stalled.merge(id, 1, Integer::sum);
            }
        }
        int gathering = 0;
        int alive = 0;
        for (int handle : h.core().queries().unitHandles()) {
            UnitView u = h.core().queries().unit(handle);
            if (u != null && u.faction().value() == 0) {
                alive++;
                gathering += u.state() == UnitState.GATHERING && u.template().equals(TemplateSet.WORKER) ? 1 : 0;
            }
        }
        aliveOut[0] = alive;
        done[0] = finished;
        mark(at, 0, centre, tick);
        mark(at, 1, houses >= 2, tick);
        mark(at, 2, dropsites >= 1, tick);
        mark(at, 3, farms >= 1, tick);
        mark(at, 4, gathering >= WORKERS, tick);
    }

    private static void mark(long[] at, int k, boolean reached, long tick) {
        if (reached && at[k] < 0) {
            at[k] = tick;
        }
    }

    private static double distance(StartSlot a, StartSlot b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    /**
     * The start of the flattest {@value #WINDOW} x {@value #WINDOW} window: the corner-aligned lattice of {@value
     * #STEP} blocks, each window's cost a thousand per column that is not standable land (no surface, deep water, a
     * hazard) plus the span of its floors, the first lowest cost by z and then x. {@code spread[0]} is that span.
     */
    static StartSlot flattest(TerrainFixture fixture, double[] spread) {
        SurfaceGrid grid = fixture.grid();
        int sx = fixture.sizeX();
        int sz = fixture.sizeZ();
        int[][] floor = new int[sx][sz];
        boolean[][] bad = new boolean[sx][sz];
        for (int x = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                SurfacePage page = grid.page(x >> 4, z >> 4);
                int col = SurfacePage.column(x & 15, z & 15);
                if (page.count(col) == 0) {
                    bad[x][z] = true;
                    continue;
                }
                int s = page.surface(col, 0);
                int kind = Surface.kind(s);
                bad[x][z] = kind == Surface.DEEP_WATER || kind == Surface.HAZARD;
                floor[x][z] = page.base() + Surface.floor(s) / 16;
            }
        }
        long bestCost = Long.MAX_VALUE;
        int bestX = sx / 2;
        int bestZ = sz / 2;
        int bestSpan = 0;
        int half = WINDOW / 2;
        for (int cz = MARGIN + half; cz <= sz - MARGIN - half; cz += STEP) {
            for (int cx = MARGIN + half; cx <= sx - MARGIN - half; cx += STEP) {
                int low = Integer.MAX_VALUE;
                int high = Integer.MIN_VALUE;
                long cost = 0;
                for (int x = cx - half; x < cx + half; x++) {
                    for (int z = cz - half; z < cz + half; z++) {
                        if (bad[x][z]) {
                            cost += 1_000;
                        } else {
                            low = Math.min(low, floor[x][z]);
                            high = Math.max(high, floor[x][z]);
                        }
                    }
                }
                int span = high < low ? 0 : high - low;
                cost += span;
                if (bad[cx][cz]) {
                    cost += 1_000_000;
                }
                if (cost < bestCost) {
                    bestCost = cost;
                    bestX = cx;
                    bestZ = cz;
                    bestSpan = span;
                }
            }
        }
        spread[0] = bestSpan;
        return new StartSlot(bestX, floor[bestX][bestZ], bestZ, 270f);
    }

    // ---- the table ----

    private static String time(long tick) {
        return tick < 0 ? "-" : String.format(java.util.Locale.ROOT, "%d:%02d", tick / 1200, tick / 20 % 60);
    }

    private static String rules(Map<PlacementRules.Rule, Integer> m) {
        if (m.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (PlacementRules.Rule rule : PlacementRules.Rule.values()) {
            Integer n = m.get(rule);
            if (n != null) {
                sb.append(sb.isEmpty() ? "" : ", ").append(rule).append(' ').append(n);
            }
        }
        return sb.toString();
    }

    static String table(List<Row> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("# AI on natural terrain (M13 T14)\n\n");
        sb.append("One AI (shipped skirmish opening, level normal) for ")
                .append(TICKS / 1200)
                .append(" minutes on each ")
                .append(
                        "fixture; slot 1 inert; start on the flattest 48 x 48 window; EXPLORED rules. Times are m:ss, '-' ")
                .append("is not reached. A working base: civic centre, 2 houses, 1 dropsite, 1 farm finished, ")
                .append(WORKERS)
                .append(" workers gathering.\n\n");
        sb.append("| fixture | start (x,z,y) | window span | centre | 2 houses | dropsite | farm | ")
                .append(WORKERS)
                .append(" gathering | stalled (1,200 ticks) | units alive | buildings done |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (Row r : rows) {
            sb.append("| ")
                    .append(r.fixture())
                    .append(r.qualified() ? "" : " (unqualified)")
                    .append(" | ")
                    .append(r.start().x())
                    .append(',')
                    .append(r.start().z())
                    .append(',')
                    .append(r.start().y())
                    .append(" | ")
                    .append((int) r.spread())
                    .append(" | ")
                    .append(time(r.centre()))
                    .append(" | ")
                    .append(time(r.houses()))
                    .append(" | ")
                    .append(time(r.dropsite()))
                    .append(" | ")
                    .append(time(r.farm()))
                    .append(" | ")
                    .append(time(r.workers()))
                    .append(" | ")
                    .append(r.stalled().isEmpty() ? "none" : r.stalled().toString())
                    .append(" | ")
                    .append(r.unitsAlive())
                    .append(" | ")
                    .append(r.buildingsDone())
                    .append(" |\n");
        }
        sb.append("\n## Refusals\n\nProbes are the AI's site-search probes of the ground's rules (repeats included); ")
                .append("sent is the PlaceBuilding commands the AI sent, refused the ones the server refused.\n\n");
        sb.append("| fixture | probes refused by rule | probes taken | sent | refused by the server |\n");
        sb.append("|---|---|---|---|---|\n");
        for (Row r : rows) {
            sb.append("| ")
                    .append(r.fixture())
                    .append(" | ")
                    .append(rules(r.probeRefusals()))
                    .append(" | ")
                    .append(r.probesOk())
                    .append(" | ")
                    .append(r.sent())
                    .append(" | ")
                    .append(
                            r.commandRefusals().isEmpty()
                                    ? "none"
                                    : r.commandRefusals().toString())
                    .append(" |\n");
        }
        sb.append("\n## Probe refusals by building\n\n");
        for (Row r : rows) {
            sb.append("- **").append(r.fixture()).append("**: ");
            if (r.probeByTemplate().isEmpty()) {
                sb.append("none\n");
                continue;
            }
            List<String> parts = new ArrayList<>();
            r.probeByTemplate()
                    .forEach((id, m) -> parts.add(id.substring(id.indexOf('/') + 1) + " (" + rules(m) + ")"));
            sb.append(String.join("; ", parts)).append('\n');
        }
        return sb.toString();
    }
}
