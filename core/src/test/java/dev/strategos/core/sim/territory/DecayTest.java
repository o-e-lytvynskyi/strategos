package dev.strategos.core.sim.territory;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Capture;
import dev.strategos.core.protocol.Garrison;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.capture.CaptureSystem;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.garrison.Garrisons;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * TERR-04 (M14 spec §2.8, §1.6 row 10): the rates the data gives per kind of tile a cut-off building stands on, the
 * garrison's slowing, the hand-over when its points run out, what the ground's taking does to the owner's regeneration,
 * and a save's hash as the decay runs. All of it is driven by the match tick, so every scene stands its buildings, lets
 * the territory system deliver the land they make, and only then judges a second of decay.
 *
 * <p>The data: a barracks holds 800 capture points (800,000 thousandths) and a centre 2,000 (2,000,000); a centre's
 * land reaches 56 blocks, a barracks' 32. A second of decay moves 1 % of the points by default — 8,000 for a barracks,
 * 20,000 for a centre — to the tile's owner, or to Gaia on a tile that is nobody's or its owner's unconnected land; that
 * is a hundred seconds to a barracks' hand-over at its 8,000, and a thousand for a centre at a tenth of its 20,000 (a
 * five-unit garrison's cap, the nine tenths off). A template's {@code Capturable/decayRate} or {@code
 * Capturable/garrisonSlow} replaces the rules' value.
 *
 * <p>The land a faction's influence reaches is its own whether or not it is connected to a root, so a building's own
 * footprint is never nobody's while its owner's influence reaches it: only an enemy's stronger influence makes it
 * that enemy's. A tile is nobody's where no faction's source reaches it at all, and a test that wants one walks its
 * building past the grid's tiles (a 256-block grid, {@link TerritoryGrid#TILE} blocks a tile: 64 tiles a side).
 */
class DecayTest {
    static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    static final TemplateId BARRACKS = new TemplateId("strategos:building/barracks");
    static final TemplateId FIELD = new TemplateId("strategos:building/field");
    static final TemplateId TEMPLE = new TemplateId("strategos:building/temple");
    static final TemplateId HOUSE = new TemplateId("strategos:building/house");
    static final int SIZE = 256;

    /** A barracks' points in thousandths: the data gives it 800 points. */
    static final long BARRACKS_POINTS = 800_000;

    /** A centre's points in thousandths. */
    static final long CENTRE_POINTS = 2_000_000;

    /** A temple's points in thousandths: as a barracks', 800, and it holds infantry, as a barracks does not. */
    static final long TEMPLE_POINTS = 800_000;

    /** A barracks' second of decay by the data, in thousandths: 1 % of 800 points. */
    static final long BARRACKS_RATE = 8_000;

    /** A centre's second of decay by the data, in thousandths: 1 % of 2,000 points. */
    static final long CENTRE_RATE = 20_000;

    // ---- the built-in set and the scenes ------------------------------------------------------------------------

    /** The built-in set with {@code template}'s {@code Capturable.<field>} set to {@code value} (test content). */
    static TemplateSet set(TemplateId template, String field, Number value) {
        return setIn(template, "Capturable", field, value);
    }

    /** The built-in set with {@code template}'s {@code block.field} set to {@code value}: any nested JSON block. */
    static TemplateSet setIn(TemplateId template, String block, String field, Number value) {
        TemplateSet builtin = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : builtin.all()) {
            JsonObject json = builtin.flattened(t.id());
            if (t.id().equals(template)) {
                JsonObject at = json.has(block) ? json.getAsJsonObject(block) : new JsonObject();
                at.add(field, new com.google.gson.JsonPrimitive(value));
                json.add(block, at);
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        return TemplateCompiler.fromFlattened(flats).set();
    }

    /** A flat 256 × 256 match of two players, stepped past the first tick: its first pages are published. */
    static SimHarness flat(TemplateSet templates) {
        return flat(templates, MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)));
    }

    /** {@link #flat(TemplateSet)}, under {@code rules}. */
    static SimHarness flat(TemplateSet templates, MatchRules rules) {
        SimHarness h = SimHarness.builder()
                .size(SIZE, SIZE)
                .yBand(0, 31, 1)
                .factions(2)
                .templates(templates)
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(SIZE, SIZE, 32, 1));
        h.step();
        return h;
    }

    /** The defaults' rules, their territory decay {@code decayRate} thousandths a second (0 turns decay off). */
    static MatchRules decayRate(int decayRate) {
        return withTerritoryRules(
                new TerritoryRules(decayRate, TerritoryRules.DEFAULT_GARRISON_SLOW, TerritoryRules.DEFAULT_MAX_SLOW));
    }

    /** The defaults' rules, the territory ones {@code rules}. */
    static MatchRules withTerritoryRules(TerritoryRules rules) {
        return MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false).withTerritoryRules(rules));
    }

    /** A flat match of two players on one team (a locked diplomacy setup on its first tick). */
    static SimHarness allied() {
        return allied(MatchRules.DEFAULTS.withPlay(new PlayRules(Victory.NONE, false, true, false)));
    }

    /** {@link #allied}, under {@code rules}. */
    static SimHarness allied(MatchRules rules) {
        SimHarness h = SimHarness.builder()
                .size(SIZE, SIZE)
                .yBand(0, 31, 1)
                .factions(2)
                .templates(TemplateSet.builtin())
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(SIZE, SIZE, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(2)
                        .withTeam(new FactionSlot(1), 0)
                        .lockTeams()
                        .snapshot()));
        h.step();
        return h;
    }

    /** The state of a harness; null only before its first tick, which no test here is. */
    static MatchState state(SimHarness h) {
        return Objects.requireNonNull(KernelAccess.state(h.core()));
    }

    /** One step of {@code h}, and the tick's state after it: what the tick left in the store. */
    static MatchState step(SimHarness h) {
        h.step();
        return state(h);
    }

    /**
     * Leaves {@code h} on the last tick before a decay tick: one {@link SimHarness#step} more is the decay second, the
     * land as {@code settle} left it, and no decay second of the walk is counted.
     */
    static void toASecond(SimHarness h) {
        long eve = h.tick() + (Decay.SECOND - 1 - h.tick() % Decay.SECOND + Decay.SECOND) % Decay.SECOND;
        while (h.tick() < eve) {
            h.step();
        }
        assertThat(h.tick() % Decay.SECOND)
                .as("the tick before a decay second's")
                .isEqualTo(Decay.SECOND - 1);
    }

    /** A building of {@code template} of {@code faction} at ({@code x}, {@code z}), complete on its tick; its handle. */
    static int place(SimHarness h, TemplateId template, int faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(template, new FactionSlot(faction), x, z, 0));
        h.step();
        return building(state(h), template, faction);
    }

    /**
     * Runs {@code h} a few ticks past the land as it stands now: a recompute starts at the most
     * {@link TerritorySystem#CADENCE} ticks off and is delivered the tick after it started, so the land's sources
     * gathered a cadence ago are the land's.
     */
    static void settle(SimHarness h) {
        for (int k = 0; k < 2 * TerritorySystem.CADENCE + 2; k++) {
            h.step();
        }
        assertThat(state(h).play().territorySystem()).isNotNull();
    }

    /**
     * {@code h} with faction 0's centre (its root) at (40, 40) and a barracks of its own at ({@code x}, {@code z}) an
     * island well past the root's connected land — its own land, unconnected, which takes nothing from it: the second
     * is Gaia's. A side that holds land, a building cut off from it; the land settled. The barracks' handle.
     */
    static int cutOffBarracks(SimHarness h, int x, int z) {
        place(h, CENTRE, 0, 40, 40);
        place(h, BARRACKS, 0, x, z);
        settle(h);
        return building(state(h), BARRACKS, 0);
    }

    /**
     * {@code h} with faction 0's centre at (40, 40) and a barracks of its own on the map's far corner, (192, 192): no
     * source's influence reaches that tile, so it is nobody's — a true neutral one. The land delivered.
     */
    static int cutOffBarracksOnNeutralLand(SimHarness h) {
        int centre = place(h, CENTRE, 0, 40, 40);
        int barracks = place(h, BARRACKS, 0, 192, 192);
        settle(h);
        assertThat(land(state(h), centre)).as("its owner's root").containsExactly(0, 1);
        return barracks;
    }

    /** {@link #cutOffBarracks}, with faction 1's centre placed beside the barracks: its tile is the enemy's. */
    static int cutOffBarracksOnEnemyLand(SimHarness h, int x, int z) {
        int handle = cutOffBarracks(h, x, z);
        place(h, CENTRE, 1, x, z + 16); // a centre's influence (65,535) over a barracks' (400)
        settle(h);
        assertThat(land(state(h), handle))
                .as("player 1's land; {owner, connected}")
                .containsExactly(1, 1);
        return handle;
    }

    /**
     * {@code h} with faction 0's centre at (40, 40) and a temple of its own at ({@code x}, {@code z}) — a capturable,
     * garrisonable building with no root (a temple's influence has none) — on player 1's connected land, whose centre
     * stands at ({@code x}, {@code z} + 16): cut off, and the decay's hand-over is player 1's. The temple's handle.
     */
    static int cutOffTemple(SimHarness h, int x, int z) {
        place(h, CENTRE, 0, 40, 40);
        int temple = place(h, TEMPLE, 0, x, z);
        place(h, CENTRE, 1, x, z + 16);
        settle(h);
        int handle = building(state(h), TEMPLE, 0);
        assertThat(land(state(h), handle))
                .as("player 1's connected land; {owner, connected}")
                .containsExactly(1, 1);
        assertThat(Decay.standsOffItsOwnersLand(state(h), handle))
                .as("off its owner's connected land")
                .isTrue();
        assertThat(temple).as("the temple's handle").isEqualTo(handle);
        return handle;
    }

    /** A centre of {@code faction} at ({@code x}, {@code z}), the land it makes settled: the enemy's reach over a spot. */
    static int centre(SimHarness h, int faction, int x, int z) {
        int handle = place(h, CENTRE, faction, x, z);
        settle(h);
        return handle;
    }

    /** Spawns {@code count} infantry at the building's door and walks them in; their handles, once inside. */
    static int[] garrison(SimHarness h, MatchState s, int handle, int count) {
        int[] door = Garrisons.door(s, handle);
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(
                        TemplateSet.INFANTRY, new FactionSlot(0), new Vec2d(door[0] + 0.5, door[1] + 9.5), count, 1.5));
        int[] units = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
        h.submit(new PlayerSlot(0), new Garrison(UnitSet.of(units), handle));
        h.runUntil(() -> s.garrison().count(handle) == units.length, 1_200);
        return units;
    }

    /** The first complete building of {@code template} and {@code faction}. */
    static int building(MatchState s, TemplateId template, int faction) {
        int net = Objects.requireNonNull(s.templates().byId(template)).netIndex();
        for (int handle : s.buildings().handles()) {
            if (s.buildings().template(handle) == net
                    && s.buildings().faction(handle) == faction
                    && s.buildings().state(handle) == BuildingStore.COMPLETE) {
                return handle;
            }
        }
        throw new AssertionError("no complete " + template + " of " + faction);
    }

    /** The row of building {@code handle} in {@code s}, or null once it closed. */
    static long @Nullable [] row(MatchState s, int handle) {
        return s.play().capture().points(handle);
    }

    /** The tile's owner and its connection under a building, as the grid has it: {owner, 1 for connected}. */
    static int[] land(MatchState s, int handle) {
        TerritoryGrid grid = Objects.requireNonNull(s.play().territorySystem()).grid();
        dev.strategos.core.content.Footprint at = s.footprintOf(handle);
        int tx = at.anchorX() / TerritoryGrid.TILE;
        int tz = at.anchorZ() / TerritoryGrid.TILE;
        return new int[] {grid.owner(tx, tz), grid.connected(tx, tz) ? 1 : 0};
    }

    /**
     * The seconds a cut-off building of {@code total} points takes to change hands, from the data alone: each second
     * moves {@code perSecond} of what its owner holds (never more), and the hand-over is the second it reaches zero.
     */
    static int secondsToHandOver(long total, long perSecond) {
        assertThat(perSecond).as("a rate that bites").isPositive();
        int seconds = 0;
        long held = total;
        while (held > 0) {
            held -= Math.min(perSecond, held);
            seconds++;
            assertThat(seconds).as("a hand-over the rates allow").isLessThan(100_000);
        }
        return seconds;
    }

    /** The seconds of decay building {@code handle}'s owner has left from the row it holds now, from the data alone. */
    static int secondsLeft(MatchState s, int handle, long perSecond) {
        long @Nullable [] r = row(s, handle);
        long held = r == null ? CaptureSystem.total(s, handle) : r[0];
        return secondsToHandOver(held, perSecond);
    }

    /**
     * Runs from the eve of a decay second, counting decay ticks, until {@code handle} is no longer its current owner's:
     * the seconds from the first decay tick it stood through. -1 past {@code limit}.
     */
    static int handOver(SimHarness h, int handle, int limit) {
        int owner = state(h).buildings().faction(handle);
        toASecond(h);
        long start = h.tick() + 1; // the first decay tick
        int seconds = 0;
        long deadline = start + (long) (limit + 2) * Decay.SECOND;
        while (h.tick() < deadline) {
            h.step();
            if (h.tick() % Decay.SECOND == 0) {
                seconds++;
            }
            if (state(h).buildings().faction(handle) != owner) {
                return seconds;
            }
        }
        return -1;
    }

    /**
     * A barracks' second of decay with {@code units} real infantry inside it, from the data alone: {@code garrisonSlow}
     * off the rate for each, down to {@code maxSlow} off, of the barracks' points.
     */
    static long withGarrison(int units) {
        assertThat(units).as("a garrison the slow may count").isBetween(1, 9);
        long kept = garrisonKept(TerritoryRules.DEFAULT_GARRISON_SLOW, units);
        return BARRACKS_POINTS
                * TerritoryRules.DEFAULT_DECAY_RATE
                * kept
                / ((long) TerritoryRules.MAX_SLOW * TerritoryRules.MAX_SLOW);
    }

    /** The share of its rate a garrison of {@code units} leaves under {@code slow} a unit, from the data alone. */
    static long garrisonKept(long slow, int units) {
        return Math.max(
                TerritoryRules.MAX_SLOW - slow * units, TerritoryRules.MAX_SLOW - TerritoryRules.DEFAULT_MAX_SLOW);
    }

    // ---- the rates ----------------------------------------------------------------------------------------------

    @Test
    void itsOwnersConnectedLandIsNeverTouched() {
        SimHarness h = flat(TemplateSet.builtin());
        int centre = centre(h, 0, 40, 40);
        MatchState s = state(h);
        assertThat(land(s, centre))
                .as("on its own connected land; {owner, connected}")
                .containsExactly(0, 1);
        assertThat(Decay.standsOffItsOwnersLand(s, centre))
                .as("not off its owner's connected land")
                .isFalse();
        assertThat(CaptureSystem.total(s, centre)).as("a centre is capturable").isEqualTo(CENTRE_POINTS);
        for (int k = 0; k < 5 * Decay.SECOND; k++) {
            h.step();
        }
        assertThat(row(s, centre))
                .as("no entry opened on its owner's connected land")
                .isNull();
        assertThat(s.buildings().faction(centre)).as("still its owner's").isEqualTo(0);
    }

    @Test
    void itsOwnersUnconnectedLandFeedsGaia() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracks(h, 8, 200); // its own land, an island off its root's connected part
        MatchState s = state(h);
        assertThat(land(s, barracks))
                .as("its own land, not connected: only Gaia can take it")
                .containsExactly(0, 0);
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("off its owner's connected land")
                .isTrue();
        int gaia = s.play().capture().gaia();
        long[] before = row(s, barracks);
        long gaiaBefore = before == null || before.length <= gaia ? 0 : before[gaia];
        long ownerBefore = before == null ? BARRACKS_POINTS : before[0];
        toASecond(h);

        MatchState after = step(h); // one decay second

        long[] r = row(after, barracks);
        assertThat(r).as("a row widened with Gaia's slot").hasSize(3);
        assertThat(r[gaia])
                .as("Gaia's, exactly 1 % of a barracks' 800 points more")
                .isEqualTo(gaiaBefore + BARRACKS_RATE);
        assertThat(r[0]).as("its owner's, that much the less").isEqualTo(ownerBefore - BARRACKS_RATE);
        assertThat(after.buildings().faction(barracks)).as("still its owner's").isEqualTo(0);
    }

    @Test
    void onAnEnemyTileTheTilesOwnerTakesItsRateEverySecond() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracksOnEnemyLand(h, 160, 40); // player 1's centre under it: an enemy tile
        MatchState s = state(h);
        assertThat(land(s, barracks))
                .as("player 1's connected land; {owner, connected}")
                .containsExactly(1, 1);
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("off its owner's land")
                .isTrue();
        s.play().capture().addPoints(barracks, 1, 40_000, 0, BARRACKS_POINTS); // a capture of player 1's under way
        toASecond(h);
        long[] before = Objects.requireNonNull(row(state(h), barracks)).clone();
        h.step(); // one decay second

        MatchState after = state(h);
        long[] r = row(after, barracks);
        assertThat(r)
                .as("the players' slots, and Gaia's where the decay used its own land first")
                .hasSizeBetween(2, 3);
        assertThat(r[1])
                .as("player 1 takes the decay's second: 1 % of the barracks' points")
                .isEqualTo(before[1] + BARRACKS_RATE);
        assertThat(r[0]).as("its owner's, that much the less").isEqualTo(before[0] - BARRACKS_RATE);
        assertThat(after.buildings().faction(barracks)).as("still its owner's").isEqualTo(0);
    }

    @Test
    void anAllysConnectedLandCountsAsItsOwn() {
        SimHarness h = allied();
        int barracks = cutOffBarracks(h, 160, 40);
        centre(h, 1, 160, 56); // an ally's centre, whose land takes its tile
        MatchState s = state(h);
        assertThat(s.allies().allied(0, 1)).as("allies").isTrue();
        assertThat(land(s, barracks))
                .as("player 1's connected land; {owner, connected}")
                .containsExactly(1, 1);
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("an ally's connected land counts as its owner's")
                .isFalse();
        s.play().capture().addPoints(barracks, 1, 40_000, 0, BARRACKS_POINTS); // an ally took some with a capture
        assertThat(Decay.takesPoints(s, barracks))
                .as("an ally's connected land takes no points: no decay there, whatever the rate")
                .isFalse();
        // one whole second of the match: the capture's own second and a decay second both fall in it, whichever the
        // handle's offset is
        long[] before = Objects.requireNonNull(row(s, barracks)).clone();
        assertThat(before).as("the capture's row, players' slots alone").hasSize(2);
        for (int k = 0; k < Decay.SECOND; k++) {
            h.step();
        }

        long[] r = row(state(h), barracks);
        assertThat(r)
                .as("still the capture's row alone: no decay and no Gaia's slot")
                .hasSize(2);
        assertThat(r[0])
                .as("its owner's, healed by its regeneration as on its own land, never cut by a decay")
                .isGreaterThan(before[0]);
        assertThat(r[1]).as("the ally's, that much the less").isLessThan(before[1]);
        assertThat(r[0] + r[1]).as("points move, none are made").isEqualTo(BARRACKS_POINTS);
        assertThat(state(h).buildings().faction(barracks))
                .as("still its owner's")
                .isEqualTo(0);
    }

    @Test
    void anAllysUnconnectedLandFeedsGaia() {
        // the ally's own source on an island, its temple — no root, so nothing there connects to the ally's land — and
        // a barracks of player 0's on the ally's land there: an enemy to the barracks' owner, but no friend's
        MatchRules rules = withTerritoryRules(new TerritoryRules(10, TerritoryRules.DEFAULT_GARRISON_SLOW, 100));
        SimHarness h = SimHarness.builder()
                .size(160, 160)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(rules)
                .templates(setIn(TEMPLE, "TerritoryInfluence", "weight", 60_000))
                .build();
        h.publishAll(VoxelFixtures.flat(160, 160, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(2)
                        .withTeam(new FactionSlot(1), 0)
                        .lockTeams()
                        .snapshot()));
        h.step();
        int root = place(h, CENTRE, 0, 20, 120); // player 0's root
        int allyRoot = place(h, CENTRE, 1, 120, 20); // the ally's root
        int temple = place(h, TEMPLE, 1, 120, 104); // the ally's own island: a source of no root
        int barracks = place(h, BARRACKS, 0, 120, 120); // player 0's, on the ally's land there
        settle(h);
        MatchState s = state(h);
        assertThat(s.allies().allied(0, 1)).as("allies").isTrue();
        assertThat(land(s, root))
                .as("player 0's connected land; {owner, connected}")
                .containsExactly(0, 1);
        assertThat(land(s, allyRoot)).as("the ally's connected land").containsExactly(1, 1);
        assertThat(land(s, temple))
                .as("the ally's own, and no root's; {owner, connected}")
                .containsExactly(1, 0);
        assertThat(land(s, barracks))
                .as("the ally's land under the barracks, unconnected; {owner, connected}")
                .containsExactly(1, 0);
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("an ally's unconnected land is no friend's: off its owner's land")
                .isTrue();
        int gaia = s.play().capture().gaia();
        toASecond(h);
        long[] before = Objects.requireNonNull(row(s, barracks)).clone(); // opened, Gaia's slot and all, by then
        assertThat(before).as("its owner's row, with Gaia's").hasSize(3);
        assertThat(before[1]).as("the ally holds nothing of it yet").isZero();
        h.step(); // one decay second

        long[] r = row(state(h), barracks);
        assertThat(r)
                .as("widened with Gaia's slot: an ally takes nothing of its friend's")
                .hasSize(3);
        assertThat(r[gaia])
                .as("Gaia's, not the ally's: an unconnected tile of an ally's land is no friend's")
                .isEqualTo(before[gaia] + BARRACKS_RATE);
        assertThat(r[1]).as("the ally holds nothing of it").isZero();
        assertThat(r[0]).as("its owner's, that much the less").isEqualTo(before[0] - BARRACKS_RATE);
        assertThat(state(h).buildings().faction(barracks))
                .as("still its owner's")
                .isEqualTo(0);
    }

    @Test
    void aGarrisonHalvesTheRateAPerUnitUpToNineTenths() {
        SimHarness h = flat(TemplateSet.builtin());
        int spot = cutOffTemple(h, 160, 200); // a temple: capturable, holds infantry, and roots nothing
        MatchState s = state(h);
        // the data's slow alone: half a rate a unit, five take nine tenths off and no more
        assertThat(TerritoryRules.DEFAULTS.garrisonSlow())
                .as("half the rate a unit, the data's")
                .isEqualTo(500);
        assertThat(TerritoryRules.DEFAULTS.maxSlow()).as("nine tenths, the cap").isEqualTo(900);
        assertThat(withGarrison(1)).as("one unit: half of a temple's 8,000").isEqualTo(4_000);
        assertThat(withGarrison(2)).as("two: nine tenths off at once, 800 left").isEqualTo(800);
        assertThat(withGarrison(5)).as("five: no further than the cap").isEqualTo(800);
        assertThat(withGarrison(9)).as("nine: no further than the cap").isEqualTo(800);

        int[] units = garrison(h, s, spot, 3); // three real infantry in: past two, the cap is all
        assertThat(units).hasSize(3);
        assertThat(s.garrison().count(spot)).as("three inside").isEqualTo(3);
        long perSecond = withGarrison(3); // a fifth of the rate left
        assertThat(Decay.loss(s, spot, CaptureSystem.total(s, spot)))
                .as("a fifth of a temple's 8,000 with three inside")
                .isEqualTo(perSecond);
        assertThat(Decay.kept(s, spot))
                .as("three it is: the cap's tenth of the rate")
                .isEqualTo(100);
        int seconds = secondsLeft(s, spot, perSecond); // from where the row stands now, the walk in having decayed it
        assertThat(seconds)
                .as("the seconds its owner's points take at the garrison's rate")
                .isPositive();

        int took = handOver(h, spot, seconds);

        assertThat(took)
                .as("the %d seconds the data gives a garrison of three, a second either side", seconds)
                .isBetween(seconds - 1, seconds + 1);
        assertThat(state(h).buildings().faction(spot))
                .as("handed to the tile's owner")
                .isEqualTo(1);
    }

    @Test
    void aTemplatesOwnDecayRateReplacesTheRules() {
        SimHarness h = flat(set(BARRACKS, "decayRate", 0.02));
        int barracks = cutOffBarracks(h, 160, 40);
        int spot = place(h, CENTRE, 1, 120, 120); // a centre of player 1's alone: its own rate is the rules'
        settle(h);
        MatchState s = state(h);
        assertThat(Decay.loss(s, barracks, CaptureSystem.total(s, barracks)))
                .as("the template's 2 % of a barracks' 800 points")
                .isEqualTo(16_000);
        assertThat(Decay.loss(s, spot, CaptureSystem.total(s, spot)))
                .as("a centre without the field keeps the rules' 1 % of 2,000 points")
                .isEqualTo(CENTRE_RATE);
    }

    @Test
    void aTemplatesOwnGarrisonSlowReplacesTheRules() {
        SimHarness h = flat(set(TEMPLE, "garrisonSlow", 0.75));
        int spot = cutOffTemple(h, 160, 200); // a temple: capturable, holds infantry, roots nothing
        MatchState s = state(h);
        assertThat(Decay.kept(s, spot))
                .as("no unit inside: the whole rate, whatever the slow is")
                .isEqualTo(1_000);
        assertThat(Decay.loss(s, spot, CaptureSystem.total(s, spot)))
                .as("so the whole 1 %")
                .isEqualTo(8_000);
        garrison(h, s, spot, 1);
        assertThat(s.garrison().count(spot)).as("one real infantry inside").isEqualTo(1);
        assertThat(Decay.kept(s, spot))
                .as("the template's own three quarters off, not the rules' half")
                .isEqualTo(250);
        assertThat(Decay.loss(s, spot, CaptureSystem.total(s, spot)))
                .as("a quarter of the rules' 1 % of a temple's 800 points")
                .isEqualTo(2_000);
    }

    @Test
    void aSideWithNoConnectedLandAtAllHasNothingToBeCutOffFrom() {
        SimHarness h =
                SimHarness.builder().size(96, 96).yBand(0, 31, 1).factions(2).build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        MatchState s = state(h);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(BARRACKS, new FactionSlot(1), 40, 40, 0)); // no centre of its own
        h.step();
        int barracks = building(s, BARRACKS, 1);
        settle(h);
        TerritoryGrid grid = Objects.requireNonNull(s.play().territorySystem()).grid();
        assertThat(grid.connectedAt(
                        s.footprintOf(barracks).anchorX(),
                        s.footprintOf(barracks).anchorZ()))
                .as("nothing of player 1's is connected")
                .isFalse();
        assertThat(Decay.rooted(grid, 1))
                .as("and it holds no connected land anywhere")
                .isFalse();
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("none of it is off land it never had")
                .isFalse();
        for (int k = 0; k < 3 * Decay.SECOND; k++) {
            h.step();
        }
        assertThat(row(s, barracks))
                .as("none of it decays: there is no territory of its own it could be cut off from")
                .isNull();
        assertThat(s.buildings().faction(barracks)).isEqualTo(1);
    }

    @Test
    void aPassAsksTheGridOnceForEachFactionsLand() {
        SimHarness h = flat(TemplateSet.builtin());
        centre(h, 0, 40, 40); // player 0's root
        centre(h, 1, 200, 40); // player 1's root
        for (int k = 0; k < 6; k++) {
            place(h, BARRACKS, 0, 100, 20 + 10 * k); // six of player 0's, all on its own unconnected islands
            place(h, BARRACKS, 1, 130, 20 + 10 * k); // six of player 1's, the same
        }
        settle(h);
        MatchState s = state(h);
        assertThat(s.buildings().handles()).hasSize(14); // the two roots and the twelve
        int asked = Decay.passScans(
                s, Objects.requireNonNull(s.play().territorySystem()).grid()); // one pass

        // a building's own question is one tile's; only a faction's land, asked the first time a pass meets one of its
        // buildings, costs the grid's whole scan: at most one per faction, never one per building
        assertThat(asked)
                .as("no more than one grid scan each for the players and Gaia, whatever the twelve buildings")
                .isLessThanOrEqualTo(3);
        assertThat(asked)
                .as("and it did ask: twelve buildings stand off their land")
                .isPositive();
        assertThat(Decay.rooted(
                        Objects.requireNonNull(s.play().territorySystem()).grid(), 0))
                .as("and the players' land is there to have been asked about")
                .isTrue();
    }

    // ---- the hand-over, and the ground's taking -------------------------------------------------------------

    @Test
    void cutOffChangesHandsWithinASecondOfTheData() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracksOnEnemyLand(h, 160, 40);
        int seconds = secondsLeft(state(h), barracks, BARRACKS_RATE);
        assertThat(seconds)
                .as("a barracks' points at 1 %% a second, less what already ran")
                .isPositive()
                .isLessThanOrEqualTo(100);

        int took = handOver(h, barracks, seconds);

        assertThat(took)
                .as("the %d seconds the data gives, a second either side", seconds)
                .isBetween(seconds - 1, seconds + 1);
        assertThat(state(h).buildings().faction(barracks))
                .as("the tile's owner's")
                .isEqualTo(1);
        assertThat(row(state(h), barracks))
                .as("its new owner holds every point")
                .isNull();
    }

    @Test
    void onATrueNeutralTileItGivesGaiaItsRateEverySecond() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracksOnNeutralLand(h); // a corner the players' land never reaches
        MatchState s = state(h);
        assertThat(land(s, barracks)).as("nobody's; {owner, connected}").containsExactly(0, 0);
        assertThat(Decay.standsOffItsOwnersLand(s, barracks))
                .as("off its owner's connected land")
                .isTrue();
        int gaia = s.play().capture().gaia();
        toASecond(h);
        long[] before = Objects.requireNonNull(row(s, barracks)).clone(); // opened by the seconds before
        assertThat(before).as("its owner's row and Gaia's, by now").hasSize(3);
        h.step(); // one decay second

        long[] r = row(state(h), barracks);
        assertThat(r[gaia]).as("Gaia's, exactly 1 % of 800 points more").isEqualTo(before[gaia] + BARRACKS_RATE);
        assertThat(r[0]).as("its owner's, that much the less").isEqualTo(before[0] - BARRACKS_RATE);
        assertThat(r[1]).as("nobody else takes a share of nobody's land").isZero();
        assertThat(state(h).buildings().faction(barracks))
                .as("still its owner's")
                .isEqualTo(0);
    }

    @Test
    void onANeutralTileItTurnsGaia() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracks(h, 8, 200); // its own land, an island: only Gaia can take it
        int seconds = secondsLeft(state(h), barracks, BARRACKS_RATE);
        assertThat(seconds)
                .as("a barracks' points at 1 %% a second, less what already ran")
                .isPositive()
                .isLessThanOrEqualTo(100);

        int took = handOver(h, barracks, seconds);

        assertThat(took)
                .as("the %d seconds the data gives, a second either side", seconds)
                .isBetween(seconds - 1, seconds + 1);
        assertThat(state(h).buildings().faction(barracks)).as("Gaia's own").isEqualTo(state(h).gaia());
        assertThat(row(state(h), barracks))
                .as("its new owner holds every point")
                .isNull();
    }

    @Test
    void onATrueNeutralTileItTurnsGaiaAfterTheData() {
        SimHarness h = flat(TemplateSet.builtin());
        int barracks = cutOffBarracksOnNeutralLand(h); // a tile nobody's: Gaia takes it and hands it over
        int seconds = secondsLeft(state(h), barracks, BARRACKS_RATE);
        assertThat(seconds)
                .as("a barracks' first fall: 100 seconds at 1 %%")
                .isPositive()
                .isLessThanOrEqualTo(100);

        int took = handOver(h, barracks, seconds);

        assertThat(took)
                .as("the %d seconds the data gives, a second either side", seconds)
                .isBetween(seconds - 1, seconds + 1);
        assertThat(state(h).buildings().faction(barracks)).as("Gaia's own").isEqualTo(state(h).gaia());
        assertThat(row(state(h), barracks))
                .as("its new owner holds every point")
                .isNull();
    }

    @Test
    void aPartlyCapturedBuildingOnACutOffTileWithNoRateStillHeals() {
        SimHarness h = flat(set(BARRACKS, "decayRate", 0)); // the template's own rate: decay off
        int root = place(h, CENTRE, 0, 40, 40);
        int spot = place(h, BARRACKS, 0, 160, 40); // cut off
        place(h, CENTRE, 1, 160, 56); // player 1's land under it
        settle(h);
        MatchState s = state(h);
        assertThat(Decay.standsOffItsOwnersLand(s, spot))
                .as("cut off, and yet no rate to take its points")
                .isTrue();
        assertThat(Decay.takesPoints(s, spot))
                .as("the ground takes nothing: regeneration runs, as before TERR-04")
                .isFalse();
        s.play().capture().addPoints(spot, 1, 400_000, 0, BARRACKS_POINTS); // half of it captured
        long before = Objects.requireNonNull(row(s, spot))[0];
        h.runUntil(() -> row(state(h), spot) == null, 60 * Decay.SECOND);

        assertThat(row(s, spot))
                .as("healed to the full total, and the row closed")
                .isNull();
        assertThat(state(h).buildings().faction(spot)).as("still its owner's").isEqualTo(0);
        assertThat(before).as("it had the half to heal").isEqualTo(BARRACKS_POINTS / 2);
        assertThat(root).as("its owner's root").isEqualTo(building(s, CENTRE, 0));
    }

    @Test
    void cutOffDoesNotRegenerate() {
        SimHarness h = flat(TemplateSet.builtin());
        int spot = cutOffBarracks(h, 160, 40);
        centre(h, 1, 160, 56); // player 1's land under it: cut off
        MatchState s = state(h);
        assertThat(Decay.standsOffItsOwnersLand(s, spot)).as("cut off").isTrue();
        long total = CaptureSystem.total(s, spot);
        long regen = CaptureSystem.regen(s, spot, 0);
        assertThat(regen).as("it would regenerate on its own land").isPositive();
        assertThat(regen * Decay.SECOND)
                .as("and more than a second of decay takes")
                .isGreaterThan(BARRACKS_RATE);
        s.play().capture().addPoints(spot, 1, 400_000, 0, total); // half of it captured
        long before = Objects.requireNonNull(row(state(h), spot))[0];
        toASecond(h);
        long first = h.tick() + 1; // the first decay tick
        for (int k = 0; k < 3 * Decay.SECOND; k++) {
            h.step(); // three seconds of ticks, however many decay seconds fall in them
        }
        long[] r = Objects.requireNonNull(row(state(h), spot));
        int decayed = (int) Math.ceil((h.tick() - first + 1) / (double) Decay.SECOND);
        assertThat(r[0])
                .as(
                        "its owner's: %d decay seconds, and its regeneration off while cut off (that would give back more)",
                        decayed)
                .isEqualTo(before - decayed * BARRACKS_RATE);
    }

    @Test
    void cutOffHealsToFullOnceBackOnItsOwnLand() {
        SimHarness h = flat(TemplateSet.builtin());
        int root = place(h, CENTRE, 0, 40, 40);
        int spot = place(h, BARRACKS, 0, 30, 52); // beside its root, on the root's connected land
        settle(h);
        assertThat(Decay.standsOffItsOwnersLand(state(h), spot))
                .as("on its owner's connected land")
                .isFalse();
        int enemy = place(h, CENTRE, 1, 30, 60); // the enemy's centre whose land takes the barracks' tile
        settle(h);
        assertThat(Decay.standsOffItsOwnersLand(state(h), spot))
                .as("cut off now")
                .isTrue();
        long total = CaptureSystem.total(state(h), spot);
        state(h).play().capture().addPoints(spot, 1, total / 2, 0, total);
        assertThat(CaptureSystem.regen(state(h), spot, 0))
                .as("its regeneration on its own land")
                .isPositive();
        for (int k = 0; k < 3 * Decay.SECOND; k++) {
            h.step();
        }

        BuildingLife.destroy(state(h), enemy); // the enemy's land off it: back on the root's
        settle(h);
        assertThat(Decay.standsOffItsOwnersLand(state(h), spot))
                .as("back on its owner's connected land")
                .isFalse();
        h.runUntil(() -> row(state(h), spot) == null, 60 * Decay.SECOND);

        assertThat(row(state(h), spot))
                .as("regeneration heals it to the full total, and the row closes")
                .isNull();
        assertThat(state(h).buildings().faction(spot)).as("still its owner's").isEqualTo(0);
        assertThat(root).as("its owner's root").isEqualTo(building(state(h), CENTRE, 0));
    }

    @Test
    void aPlayersCaptureOnACutOffBuildingRunsBesideItsDecay() {
        SimHarness h = flat(TemplateSet.builtin());
        int spot = cutOffBarracks(h, 160, 40);
        centre(h, 1, 160, 56); // player 1's land: the decay hands the points there too
        MatchState s = state(h);
        int x = s.footprintOf(spot).anchorX();
        int z = s.footprintOf(spot).anchorZ();
        h.submit(
                PlayerSlot.ADMIN,
                new SpawnUnits(TemplateSet.INFANTRY, new FactionSlot(1), new Vec2d(x + 0.5, z + 20.5), 3, 1));
        int[] units = h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .toArray();
        h.submit(new PlayerSlot(1), new Capture(UnitSet.of(units), spot));
        h.runUntil(() -> state(h).orders().size(Handle.index(units[0])) > 0, 40);
        assertThat(state(h).orders().size(Handle.index(units[0])))
                .as("player 1's capture is taken")
                .isPositive();
        toASecond(h);
        h.step();
        h.step(); // its own capture second, then the decay's

        MatchState after = state(h);

        long[] r = Objects.requireNonNull(row(after, spot));
        assertThat(r)
                .as("one row: the players', and Gaia's where the decay used its own land first")
                .hasSizeBetween(2, 3);
        assertThat(r[0]).as("its owner holds the rest").isPositive().isLessThan(BARRACKS_POINTS);
        assertThat(r[1])
                .as("player 1 holds the decay's share and its capturers', in one row")
                .isPositive();
        long sum = 0;
        for (long v : r) {
            sum += v;
        }
        assertThat(sum).as("points move, none are made").isEqualTo(BARRACKS_POINTS);
        assertThat(after.buildings().faction(spot))
                .as("the decay has not taken it yet")
                .isEqualTo(0);
    }

    @Test
    void aSaveAndRestoreMidDecayHashAlikeEveryTickToTheHandOver() {
        SimHarness h = flat(TemplateSet.builtin());
        int spot = cutOffBarracks(h, 8, 200); // its own land: Gaia takes it, and the hand-over is Gaia's
        int seconds = secondsLeft(state(h), spot, BARRACKS_RATE);
        toASecond(h);
        h.step(); // a second of decay: the row stands with Gaia's share in it
        assertThat(row(state(h), spot)).as("a row to save").isNotNull();
        SimHarness twin = SimHarness.restore(h.core().snapshot(), TemplateSet.builtin());
        assertThat(twin.core().stateHash())
                .as("the restore is the save")
                .isEqualTo(h.core().stateHash());
        boolean handed = false;
        long ticks = (long) (seconds + 2) * Decay.SECOND; // the whole fall, second by second
        for (long k = 0; k < ticks; k++) {
            h.step();
            long by = h.core().stateHash();
            twin.step();
            long at = twin.core().stateHash();
            assertThat(at).as("tick %d after the restore", k).isEqualTo(by);
            handed |= state(twin).buildings().faction(spot) == state(twin).gaia();
        }
        assertThat(handed).as("the hand-over fell inside the compared ticks").isTrue();
        assertThat(state(twin).buildings().faction(spot))
                .as("handed over in both")
                .isEqualTo(state(twin).gaia());
    }

    @Test
    void aRateOfZeroTurnsDecayOff() {
        // the rules' zero: a barracks that sets no rate of its own, and one whose template sets one (the template's
        // replaces the rules', so that one still decays)
        for (TemplateSet templates : List.of(TemplateSet.builtin(), set(BARRACKS, "decayRate", 0.01))) {
            SimHarness h = flat(templates, decayRate(0));
            int spot = cutOffBarracks(h, 160, 40);
            MatchState s = state(h);
            assertThat(Decay.standsOffItsOwnersLand(s, spot))
                    .as("cut off all the same")
                    .isTrue();
            boolean own = templates != TemplateSet.builtin();
            assertThat(Decay.rate(s, spot))
                    .as("the rules' rate of zero, or the template's own")
                    .isEqualTo(own ? 10 : 0);
            assertThat(Decay.takesPoints(s, spot) == own)
                    .as(
                            "only a rate takes points; the template's own %d decays, the rules' zero does not",
                            own ? 10 : 0)
                    .isTrue();
            for (int k = 0; k < 5 * Decay.SECOND; k++) {
                h.step();
            }
            assertThat(row(state(h), spot) == null)
                    .as("no row opened where the rate is zero")
                    .isEqualTo(!own);
            assertThat(state(h).buildings().faction(spot))
                    .as("still its owner's")
                    .isEqualTo(0);
        }
        // the template's zero: decay off, whatever the rules say
        SimHarness h = flat(set(BARRACKS, "decayRate", 0));
        int spot = cutOffBarracks(h, 160, 40);
        MatchState s = state(h);
        assertThat(Decay.rate(s, spot)).as("the template's own zero").isZero();
        assertThat(Decay.loss(s, spot, BARRACKS_POINTS))
                .as("a rate of zero, no decay")
                .isZero();
        assertThat(Decay.takesPoints(s, spot))
                .as("and no point taken: its regeneration runs there")
                .isFalse();
        for (int k = 0; k < 5 * Decay.SECOND; k++) {
            h.step();
        }
        assertThat(row(state(h), spot)).as("no row opened").isNull();
        assertThat(state(h).buildings().faction(spot)).as("still its owner's").isEqualTo(0);
    }

    // ---- legacy ------------------------------------------------------------------------------------------------

    @Test
    void aMatchThatCutsNothingOffSavesAndHashesSidecarFree() {
        SimHarness h =
                SimHarness.builder().size(96, 96).yBand(0, 31, 1).factions(2).build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.step();
        MatchState s = state(h);
        int centre = building(s, CENTRE, 0);
        for (int k = 0; k < 3 * TerritorySystem.CADENCE; k++) {
            h.step();
        }
        assertThat(s.play().capture().empty())
                .as("a centre on its own connected land opens no entry")
                .isTrue();
        assertThat(s.play().capture().save())
                .as("no capture row in the save, Gaia's slot included")
                .isEmpty();
        assertThat(s.play().capture().mix(17L))
                .as("and nothing but the seed in its hash")
                .isEqualTo(17L);
        assertThat(s.buildings().faction(centre)).isEqualTo(0);
        MatchCore restored = MatchCore.restore(h.core().snapshot(), TemplateSet.builtin(), CorePorts.of(() -> 0L));
        assertThat(restored.stateHash())
                .as("a snapshot of it restores to the same state")
                .isEqualTo(h.core().stateHash());
    }

    @Test
    void aMatchThatCutsNothingOffOpensNoCaptureRowUnderAnyRate() {
        // the same scene under the rules' 1 % and under a zero rate: nothing is ever cut off, so neither ever opens a
        // capture row, and the capture store — the one thing decay writes — hashes and saves as it did before TERR-04
        for (MatchRules rules : List.of(decayRate(TerritoryRules.DEFAULT_DECAY_RATE), decayRate(0))) {
            SimHarness h = legacy(rules);
            for (int tick = 1; tick <= 10 * Decay.SECOND; tick++) {
                h.step();
                MatchState s = state(h);
                assertThat(s.play().capture().empty())
                        .as("rules %s, tick %d: no row opened", rules.play().territoryRules(), tick)
                        .isTrue();
                assertThat(s.play().capture().mix(17L))
                        .as(
                                "rules %s, tick %d: the store's hash is the seed alone",
                                rules.play().territoryRules(), tick)
                        .isEqualTo(17L);
                assertThat(s.play().capture().save())
                        .as(
                                "rules %s, tick %d: nothing in the save",
                                rules.play().territoryRules(), tick)
                        .isEmpty();
            }
            for (int handle : state(h).buildings().handles()) {
                assertThat(state(h).buildings().faction(handle))
                        .as("building %d still its owner's", handle)
                        .isZero();
            }
        }
    }

    /** The legacy scene under {@code rules}: a centre, a field and a house, on their owner's connected land. */
    static SimHarness legacy(MatchRules rules) {
        SimHarness h = SimHarness.builder()
                .size(96, 96)
                .yBand(0, 31, 1)
                .factions(2)
                .rules(rules)
                .build();
        h.publishAll(VoxelFixtures.flat(96, 96, 32, 1));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, new FactionSlot(0), 40, 40, 0));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(FIELD, new FactionSlot(0), 60, 60, 0));
        h.step();
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(HOUSE, new FactionSlot(0), 10, 10, 0));
        h.step();
        return h;
    }
}
