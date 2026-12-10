package dev.strategos.gametest.suites;

import static dev.strategos.gametest.suites.Units.check;
import static dev.strategos.gametest.suites.Units.core;

import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.gametest.MatchFixture;
import dev.strategos.gametest.StrategosTest;
import dev.strategos.gametest.net.MockViewer;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.net.payload.BuildingStatePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.world.level.block.Blocks;
import org.jspecify.annotations.Nullable;

/**
 * TERR-04 in L3 (M14 spec §2.8): a building cut off from its owner's connected land loses its capture points to the
 * ground's holder in a real server match, and turns Gaia when they run out.
 *
 * <p>The rate is the data's own, {@code rules/territory.json}'s {@code decayRate} (1 % a second by default), which the
 * match takes from the server and a test cannot raise: a barracks of 800 points turns after a hundred decay seconds,
 * two thousand ticks, so the test runs in the {@code slow} batch ({@code runGameTestSlow}). The far corner of a
 * 96-block arena is past the centre's land, whose radius is 56 — a 48-block arena has none of it left.
 */
public final class DecayTests {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId BARRACKS = new TemplateId("strategos:building/barracks");
    private static final FactionSlot F0 = new FactionSlot(0);

    /** Faction 0's centre, its root: whose connected land reaches a few blocks round it, and no further. */
    private static final int CENTRE_X = 4;

    private static final int CENTRE_Z = 4;

    /** Its own barracks on the arena's far corner: past every side's land, on a tile nobody's, so Gaia's. */
    private static final int BARRACKS_X = 80;

    private static final int BARRACKS_Z = 80;

    /** Decay seconds watched after the hand-over, to see Gaia's building untouched. */
    private static final int AFTER_SECONDS = 3;

    /** The air arena's side, floored by the test: wide enough that the centre's land (radius 56) falls short of the far corner. */
    private static final int ARENA = 96;

    private DecayTests() {}

    /**
     * TERR-04.3: faction 0's centre stands at (4, 4) and a barracks of its own at (44, 44), past every side's land:
     * cut off, on nobody's ground. Read each decay second by a seated player's {@code building_state}, Gaia's share of
     * the barracks' points grows by the rate's share of the whole, to within the share's rounding; the hand-over
     * comes within a decay second of the time the data gives (the template's points over the rate's share of them);
     * and Gaia's building is then still served and decays no more.
     */
    @StrategosTest(batch = "slow", arena = "arena_air_96", timeoutTicks = 2_600)
    public static void inGame(GameTestHelper h) {
        for (int x = 0; x < ARENA; x++) {
            for (int z = 0; z < ARENA; z++) {
                h.setBlock(new BlockPos(x, 1, z), Blocks.SMOOTH_STONE); // relative y 1 is the floor layer
            }
        }
        MatchRuntime rt = MatchFixture.create(h, MatchFixture.options(SimHarness.DEFAULT_SEED, h));
        MockViewer player = BuildingTests.seated(h, rt, "strategos-decay", 0);
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, F0, CENTRE_X, CENTRE_Z, 0));
        rt.submit(PlayerSlot.ADMIN, new SpawnBuilding(BARRACKS, F0, BARRACKS_X, BARRACKS_Z, 0));
        Watch watch = new Watch(rt, player);
        h.onEachTick(() -> {
            try {
                watch.sample();
            } catch (RuntimeException e) {
                h.fail(String.valueOf(e.getMessage())); // a later tick would only be taken for "not yet"
            }
        });
        h.startSequence()
                .thenWaitUntil(() -> check(watch.finished, "not watched to its end: " + watch))
                .thenExecute(player::close)
                .thenSucceed();
    }

    /** The barracks read at the middle of each decay second: after tick {@code 20k} has run, before {@code 20k + 20}. */
    private static final class Watch {
        private final MatchRuntime rt;
        private final MockViewer player;
        private int barracks = Handle.NONE;
        private long lastSampled = -1;
        private long total;
        private long perSecond;
        private int expected; // decay seconds the data gives until the hand-over
        private long firstSecond = -1; // the match second whose decay first moved points
        private int previous; // Gaia's share at the last sample
        private long turnedAt = -1; // the decay second the barracks was first seen Gaia's
        private boolean finished;

        private Watch(MatchRuntime rt, MockViewer player) {
            this.rt = rt;
            this.player = player;
        }

        @Override
        public String toString() {
            return "tick " + core(rt).queries().tick() + ", barracks " + barracks + ", first decay second "
                    + firstSecond + ", Gaia's share " + previous + ", turned in second " + turnedAt;
        }

        private void sample() {
            if (finished) {
                return;
            }
            long tick = core(rt).queries().tick();
            if (tick % 20 != 10 || tick == lastSampled) {
                return; // only the middle of a decay second
            }
            lastSampled = tick;
            if (barracks == Handle.NONE && !find()) {
                return;
            }
            int gaia = core(rt).queries().config().factions();
            BuildingView now = building();
            BuildingState.Entry entry = entry();
            check(entry != null, "no building_state carrying the barracks at tick " + tick);
            if (now.faction() == gaia) {
                handedOver(tick, entry);
                return;
            }
            int share = entry.captureShare(gaia);
            if (firstSecond < 0) {
                if (share == 0) {
                    return; // no decay second yet
                }
                firstSecond = tick / 20;
            }
            long seconds = tick / 20 - firstSecond + 1; // decay seconds so far, the first one's included
            long wanted = Math.round(BuildingState.WHOLE_SHARE * Math.min(1.0, seconds * perSecond / (double) total));
            check(
                    Math.abs(share - wanted) <= 2,
                    "Gaia holds share " + share + " after " + seconds + " decay seconds, the data's " + wanted);
            check(share > previous, "Gaia's share did not grow in the second: " + previous + " then " + share);
            previous = share;
        }

        /** Both buildings finished and the territory judged: the data read, true; else false for the next sample. */
        private boolean find() {
            if (core(rt).territory() == null || core(rt).queries().buildings().size() < 2) {
                return false;
            }
            for (BuildingView b : core(rt).queries().buildings()) {
                if (b.state() != BuildingStore.COMPLETE) {
                    return false;
                }
                if (b.template().equals(BARRACKS)) {
                    barracks = b.handle();
                }
            }
            check(barracks != Handle.NONE, "no barracks among the buildings");
            total = core(rt).queries().captureTotal(barracks);
            check(total == 800_000, "a barracks by the data is 800 points: " + total);
            perSecond = total * StrategosServer.get().territoryRules().decayRate() / 1_000L;
            int seconds = 0;
            for (long held = total; held > 0; held -= perSecond) {
                seconds++;
            }
            expected = seconds;
            return true;
        }

        /** The data's time, met: within a decay second of it; and Gaia's building served for a few seconds more. */
        private void handedOver(long tick, BuildingState.Entry entry) {
            if (turnedAt < 0) {
                turnedAt = tick / 20;
                long seconds = turnedAt - firstSecond + 1;
                check(
                        Math.abs(seconds - expected) <= 1,
                        "turned after " + seconds + " decay seconds, the data's " + expected + ", one either side");
                check(entry.captureShares().isEmpty(), "its capture row is open after the hand-over: " + entry);
                return;
            }
            check(entry.captureShares().isEmpty(), "a Gaia's building decays on: " + entry);
            if (tick / 20 - turnedAt >= AFTER_SECONDS) {
                finished = true;
            }
        }

        private BuildingView building() {
            for (BuildingView b : core(rt).queries().buildings()) {
                if (b.handle() == barracks) {
                    return b;
                }
            }
            throw new IllegalStateException("the barracks is gone, not handed over");
        }

        /** The barracks' entry in the latest {@code building_state} the player got, or null. */
        private BuildingState.@Nullable Entry entry() {
            player.poll();
            BuildingState.Entry found = null;
            for (ClientboundCustomPayloadPacket p : player.capture().of(ClientboundCustomPayloadPacket.class)) {
                if (p.payload() instanceof BuildingStatePayload message
                        && message.state().matchId() == rt.id().value()) {
                    for (BuildingState.Entry e : message.state().buildings()) {
                        if (e.handle() == barracks) {
                            found = e;
                        }
                    }
                }
            }
            return found;
        }
    }
}
