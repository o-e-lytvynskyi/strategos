package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnSites;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.CountdownCancelled;
import dev.strategos.core.sim.CountdownStarted;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.WorldClaims;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.sim.world.WritePriority;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * MATCH-15 sacred sites (M14 T13): the pad and the beacon built at the start, presence capture and income following
 * {@link SiteRules}, the glass above the beacon following the owner, and the hold-to-win countdown through the
 * {@link VictoryState} the relics use. Everything runs on a flat map.
 */
class SacredSiteTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final PlayerSlot P0 = new PlayerSlot(0);
    /** Four points a second to a claim of twenty, two a second lost with nobody near, 3 iron every 40 ticks. */
    private static final SiteRules TUNED = new SiteRules(6, 4, 20, 2, 40, 3);

    private static final VictoryRules RULES = new VictoryRules(30, 30, 5, 30, 3, TUNED);

    private static SimHarness match(int factions, Victory victory, long seed, List<StartSlot> starts) {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .seed(seed)
                .starts(starts)
                .factions(factions)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(victory, false, true, false, false, false, RULES)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return h;
    }

    private static SimHarness match(Victory victory) {
        return match(2, victory, 7L, List.of());
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static SiteStore store(SimHarness h) {
        return state(h).play().sites();
    }

    private static void sites(SimHarness h, int... cells) {
        List<SpawnSites.Cell> list = new ArrayList<>();
        for (int k = 0; k < cells.length; k += 2) {
            list.add(new SpawnSites.Cell(cells[k], cells[k + 1]));
        }
        h.submit(PlayerSlot.ADMIN, new SpawnSites(list, 0));
        h.step();
    }

    private static int unit(SimHarness h, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(TemplateSet.INFANTRY, faction, new Vec2d(x, z), 1, 0));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static int building(SimHarness h, FactionSlot faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(CENTRE, faction, x, z, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        return handles[handles.length - 1];
    }

    private static RejectReason send(SimHarness h, PlayerSlot who, dev.strategos.core.protocol.Command command) {
        h.submit(who, command);
        h.step();
        return h.results().getLast().firstReason();
    }

    private static long iron(SimHarness h, int faction) {
        return state(h).treasury()
                .sited(faction, state(h).config().rules().economy().indexOf("iron"));
    }

    /** The glass effects of the whole run so far, oldest first. */
    private static List<WorldEffect> glass(SimHarness h, int site) {
        return h.events(WorldEffect.class).stream()
                .filter(e -> e.site() == Sites.WRITE_SITE + site && e.priority() == WritePriority.COSMETIC)
                .toList();
    }

    private static SimHarness restored(SimHarness live) {
        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        SimHarness back = SimHarness.restore(decoded, state(live).templates());
        back.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return back;
    }

    @Test
    void aSiteIsBuiltAsA3x3IronPadSunkInTheGroundAndABeaconOnItsCentre() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        assertThat(store(h).count()).isEqualTo(1);
        int y = store(h).y(0);
        List<WorldEffect> effects = h.events(WorldEffect.class);
        assertThat(effects).hasSize(10);
        assertThat(effects).allSatisfy(e -> {
            assertThat(e.site()).isEqualTo(Sites.WRITE_SITE);
            assertThat(e.priority()).isEqualTo(WritePriority.CONSTRUCTION);
            assertThat(e.owner()).as("protected from the players' edits").isEqualTo(Sites.ownerKey(0));
        });
        assertThat(effects.stream().filter(e -> e.state().equals("minecraft:iron_block")))
                .hasSize(9)
                .allSatisfy(e -> {
                    assertThat(e.y()).isEqualTo(y - 1);
                    assertThat(Math.abs(e.x() - 40)).isLessThanOrEqualTo(1);
                    assertThat(Math.abs(e.z() - 50)).isLessThanOrEqualTo(1);
                });
        assertThat(effects.stream().filter(e -> e.state().equals("minecraft:beacon")))
                .singleElement()
                .satisfies(e -> {
                    assertThat(e.x()).isEqualTo(40);
                    assertThat(e.z()).isEqualTo(50);
                    assertThat(e.y()).isEqualTo(y);
                });
        assertThat(glass(h, 0)).as("a neutral site has no glass").isEmpty();
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);
        assertThat(h.core().queries().worldClaims())
                .as("a resumed match puts the pad and the beacon back, and claims the air above"
                        + " for a neutral site")
                .containsExactlyElementsOf(java.util.stream.Stream.concat(
                                effects.stream(), java.util.stream.Stream.of(Sites.glass(state(h), 0)))
                        .toList());
    }

    @Test
    void presenceCapturesAtTheRulesRateAndTheOwnerIsPaidTheRulesIncome() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        unit(h, F0, 40.5, 52.5);
        assertThat(h.runUntil(() -> store(h).points(0) > 0, 25)).isTrue();
        long first = h.tick();
        assertThat(store(h).claimant(0)).isEqualTo(0);
        assertThat(store(h).points(0)).as("one second of presence").isEqualTo(TUNED.capturePerSecond());
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);
        assertThat(iron(h, 0)).as("a claim pays nothing").isZero();

        assertThat(h.runUntil(() -> store(h).owner(0) == 0, 200)).isTrue();
        long taken = h.tick();
        assertThat(taken % Sites.SECOND).isZero();
        assertThat(taken - first)
                .as("five evaluations at four points to twenty")
                .isEqualTo(4 * Sites.SECOND);
        assertThat(store(h).claimant(0)).isEqualTo(SiteStore.NEUTRAL);
        assertThat(store(h).points(0)).isZero();
        assertThat(glass(h, 0)).singleElement().satisfies(e -> {
            assertThat(e.state()).as("faction 0's legacy dye").isEqualTo("minecraft:blue_stained_glass");
            assertThat(e.y()).isEqualTo(store(h).y(0) + 1);
            assertThat(e.owner()).isEqualTo(Sites.ownerKey(0));
        });

        long before = iron(h, 0);
        h.runTicks(80);
        assertThat(iron(h, 0) - before).as("two payments of 3 iron").isEqualTo(2 * 3 * Amount.UNIT);
        assertThat(iron(h, 1)).isZero();
        assertThat(state(h).treasury()
                        .stock(0, state(h).config().rules().economy().indexOf("iron")))
                .isEqualTo(iron(h, 0));
        h.assertInvariants();
    }

    @Test
    void aContestedSiteDoesNotChangeAndAClaimFadesWithNobodyNear() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        int mine = unit(h, F0, 40.5, 52.5);
        assertThat(h.runUntil(() -> store(h).points(0) >= 8, 60)).isTrue();
        int claimed = store(h).points(0);
        unit(h, F1, 38.5, 48.5);
        h.runTicks(80);
        assertThat(store(h).points(0)).as("two sides, no change").isEqualTo(claimed);
        assertThat(store(h).claimant(0)).isEqualTo(0);
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);

        state(h).removeUnit(mine);
        // faction 1 alone now pushes faction 0's claim back at the capture rate
        h.runUntil(() -> store(h).points(0) < claimed, 40);
        assertThat(store(h).points(0)).isEqualTo(Math.max(0, claimed - TUNED.capturePerSecond()));
        h.runUntil(() -> store(h).claimant(0) == SiteStore.NEUTRAL, 80);
        assertThat(store(h).points(0)).isZero();

        SimHarness fade = match(Victory.SITES);
        sites(fade, 40, 50);
        int walker = unit(fade, F0, 40.5, 52.5);
        assertThat(fade.runUntil(() -> store(fade).points(0) >= 8, 60)).isTrue();
        int held = store(fade).points(0);
        state(fade).removeUnit(walker);
        fade.runUntil(() -> store(fade).points(0) < held, 40);
        assertThat(store(fade).points(0)).as("a second of nobody").isEqualTo(held - TUNED.decayPerSecond());
        assertThat(store(fade).claimant(0)).isEqualTo(0);
        fade.runTicks(200);
        assertThat(store(fade).points(0)).isZero();
        assertThat(store(fade).claimant(0)).isEqualTo(SiteStore.NEUTRAL);
        assertThat(store(fade).owner(0)).isEqualTo(SiteStore.NEUTRAL);
    }

    @Test
    void unitsOutOfTheRadiusDoNotCount() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        unit(h, F0, 40.5 + TUNED.radius() + 1.5, 50.5);
        h.runTicks(60);
        assertThat(store(h).points(0)).isZero();
        unit(h, F0, 40.5 + TUNED.radius() - 1.0, 50.5);
        h.runTicks(25);
        assertThat(store(h).points(0)).isEqualTo(TUNED.capturePerSecond());
    }

    @Test
    void alliesCountAsOneSideAndTheStrongestOfThemClaims() {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .factions(3)
                .rules(MatchRules.DEFAULTS.withPlay(
                        new PlayRules(Victory.SITES, false, true, false, false, false, RULES)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        h.schedule(
                1,
                new DiplomacySetup(DiplomacyState.identity(3)
                        .withTeam(new FactionSlot(1), 0)
                        .lockTeams()
                        .snapshot()));
        h.step();
        sites(h, 40, 50);
        unit(h, F0, 40.5, 52.5);
        unit(h, F1, 41.5, 52.5);
        unit(h, F1, 42.5, 52.5);
        assertThat(h.runUntil(() -> store(h).points(0) > 0, 40)).isTrue();
        assertThat(store(h).claimant(0))
                .as("faction 1 has the most units of the side")
                .isEqualTo(1);
        unit(h, new FactionSlot(2), 38.5, 48.5);
        int claimed = store(h).points(0);
        h.runTicks(60);
        assertThat(store(h).points(0)).as("a third faction contests").isEqualTo(claimed);
    }

    @Test
    void anOwnerChangeEmitsTheGlassAndANeutralSiteEmitsAir() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        unit(h, F1, 40.5, 52.5);
        assertThat(h.runUntil(() -> store(h).owner(0) == 1, 200)).isTrue();
        assertThat(glass(h, 0)).singleElement().satisfies(e -> {
            assertThat(e.state()).as("faction 1's legacy dye").isEqualTo("minecraft:red_stained_glass");
            assertThat(e.removes()).isFalse();
        });
        MatchState s = state(h);
        store(h).setOwner(0, SiteStore.NEUTRAL);
        s.outputs().add(Sites.glass(s, 0));
        assertThat(Sites.glass(s, 0).removes()).isTrue();
        assertThat(Sites.glass(s, 0).owner()).as("air protects nothing").isZero();
    }

    @Test
    void saveAndRestoreMidCaptureKeepTheHashEveryTick() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50, 80, 80);
        unit(h, F0, 40.5, 52.5);
        h.runTicks(45);
        assertThat(store(h).points(0)).isPositive();
        SimHarness back = restored(h);
        assertThat(back.stateHash()).isEqualTo(h.stateHash());
        assertThat(store(back).save()).isEqualTo(store(h).save());
        for (int t = 0; t < 120; t++) {
            h.step();
            back.step();
            assertThat(back.stateHash()).as("tick %d after the restore", t + 1).isEqualTo(h.stateHash());
        }
        assertThat(store(h).owner(0)).as("it was taken meanwhile").isEqualTo(0);
        assertThat(iron(back, 0)).isEqualTo(iron(h, 0)).isPositive();
        h.assertInvariants();
        back.assertInvariants();
    }

    @Test
    void holdToWin() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.SITES));
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        sites(h, 40, 50, 60, 70, 80, 30);
        store(h).setOwner(0, 0);
        store(h).setOwner(1, 0);
        h.runTicks(5);
        assertThat(h.core().queries().countdowns()).as("one site is still out").isEmpty();

        store(h).setOwner(2, 0);
        h.step();
        long end = h.tick() + RULES.siteHoldTicks();
        assertThat(h.events(CountdownStarted.class)).containsExactly(new CountdownStarted(Flag.SITES.code(), F0, end));
        assertThat(h.core().queries().countdowns())
                .containsExactly(new VictoryState.Countdown(Flag.SITES.code(), 0, end, 0));

        store(h).setOwner(2, 1); // losing a site cancels
        h.step();
        assertThat(h.events(CountdownCancelled.class)).containsExactly(new CountdownCancelled(Flag.SITES.code(), F0));
        assertThat(h.core().queries().countdowns()).isEmpty();
        assertThat(state(h).outcome().ended()).isFalse();

        store(h).setOwner(2, 0); // winning it back starts a new one, which wins at exactly its end tick
        h.step();
        long end2 = h.tick() + RULES.siteHoldTicks();
        assertThat(restored(h).stateHash()).as("saved mid-countdown").isEqualTo(h.stateHash());
        while (h.tick() < end2 - 1) {
            h.step();
        }
        assertThat(state(h).outcome().ended()).as("a tick before").isFalse();
        h.step();
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(h.events(MatchEnded.class)).singleElement().satisfies(e -> {
            assertThat(e.winners()).containsExactly(0);
            assertThat(e.ticks()).isEqualTo(end2);
        });
    }

    @Test
    void holdToWinResolvesOnceWithAnotherRuleAndDrawsWithAWonderHolderFinishingTogether() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.WONDER, Flag.SITES));
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        sites(h, 40, 50);
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F1, 70, 90, 0));
        store(h).setOwner(0, 0);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(2);
        assertThat(h.runUntil(() -> state(h).outcome().ended(), 60)).isTrue();
        assertThat(state(h).outcome().winners()).as("a draw").isEmpty();
        assertThat(h.events(MatchEnded.class)).hasSize(1);
        assertThat(store(h).owner(0)).as("the site is untouched").isEqualTo(0);
        h.assertInvariants();
    }

    @Test
    void aHolderWhoResignsCancelsTheCountdownAndTheSiteGoesNeutral() {
        SimHarness h = match(Victory.of(Flag.CONQUEST, Flag.SITES));
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        sites(h, 40, 50);
        store(h).setOwner(0, 0);
        h.step();
        assertThat(h.core().queries().countdowns()).hasSize(1);
        assertThat(send(h, P0, new Resign(F0))).isNull();
        assertThat(h.events(CountdownCancelled.class)).hasSize(1);
        assertThat(h.core().queries().countdowns()).isEmpty();
        h.step();
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);
        assertThat(glass(h, 0)).last().satisfies(e -> assertThat(e.removes()).isTrue());
        assertThat(restored(h).stateHash()).isEqualTo(h.stateHash());
    }

    @Test
    void aRuleChangeThatTurnsSitesOnIsRefusedUntilTheMatchHoldsSome() {
        SimHarness h = match(Victory.CONQUEST);
        h.step(); // a command received before the first tick is a startup command, which the start's sites follow
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "conquest+sites")))
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "sites")))
                .isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(state(h).config().rules().play().victory()).isEqualTo(Victory.CONQUEST);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "wonder")))
                .as("other modes are not asked for sites")
                .isNull();
        sites(h, 40, 50);
        assertThat(send(h, PlayerSlot.ADMIN, new RuleChange("victory", "sites")))
                .isNull();
        assertThat(state(h).config().rules().play().victory()).isEqualTo(Victory.SITES);
    }

    @Test
    void seededPlacementIsDeterministicSpreadAwayFromStartsAndAuthoredCellsGoFirst() {
        List<StartSlot> starts = List.of(new StartSlot(12, 1, 12, 0f), new StartSlot(110, 1, 110, 0f));
        SimHarness a = match(2, Victory.SITES, 42L, starts);
        SimHarness b = match(2, Victory.SITES, 42L, starts);
        SimHarness other = match(2, Victory.SITES, 43L, starts);
        for (SimHarness h : List.of(a, b, other)) {
            h.submit(PlayerSlot.ADMIN, new SpawnSites(List.of(), 3));
            h.step();
        }
        assertThat(store(a).count()).isEqualTo(3);
        assertThat(store(a).save()).as("the same seed, the same sites").isEqualTo(store(b).save());
        assertThat(store(a).save()).as("another seed").isNotEqualTo(store(other).save());
        assertThat(a.stateHash()).isEqualTo(b.stateHash());
        for (int id = 0; id < 3; id++) {
            SiteStore s = store(a);
            assertThat(s.x(id)).isBetween(SitePlacement.MARGIN, 127 - SitePlacement.MARGIN);
            assertThat(s.z(id)).isBetween(SitePlacement.MARGIN, 127 - SitePlacement.MARGIN);
            for (StartSlot start : starts) {
                assertThat(Math.max(Math.abs(start.x() - s.x(id)), Math.abs(start.z() - s.z(id))))
                        .as("site %d from a start", id)
                        .isGreaterThanOrEqualTo(SitePlacement.START_CLEAR);
            }
            for (int k = id + 1; k < 3; k++) {
                assertThat(Math.max(Math.abs(s.x(id) - s.x(k)), Math.abs(s.z(id) - s.z(k))))
                        .as("sites %d and %d", id, k)
                        .isGreaterThanOrEqualTo(SitePlacement.SPREAD);
            }
        }

        SimHarness authored = match(Victory.SITES);
        building(authored, F0, 60, 60);
        authored.submit(
                PlayerSlot.ADMIN,
                new SpawnSites(
                        List.of(
                                new SpawnSites.Cell(20, 20),
                                new SpawnSites.Cell(61, 61),
                                new SpawnSites.Cell(500, 500),
                                new SpawnSites.Cell(21, 20)),
                        0));
        authored.step();
        assertThat(store(authored).count())
                .as("the one under the centre, the one off the map and the one touching the first are skipped")
                .isEqualTo(1);
        assertThat(store(authored).x(0)).isEqualTo(20);

        assertThat(send(authored, PlayerSlot.ADMIN, new SpawnSites(List.of(), 1)))
                .as("a start is done once")
                .isEqualTo(RejectReason.LIMIT);
        SimHarness plain = match(Victory.SITES);
        assertThat(send(plain, P0, new SpawnSites(List.of(), 1))).isEqualTo(RejectReason.NOT_PERMITTED);
        assertThat(send(plain, PlayerSlot.ADMIN, new SpawnSites(List.of(), 0)))
                .isEqualTo(RejectReason.INVALID_ARGUMENT);
    }

    @Test
    void relicsAndBuildingsAvoidTheSitePad() {
        SimHarness h = match(Victory.of(Flag.RELICS, Flag.SITES));
        sites(h, 40, 50);
        h.submit(
                PlayerSlot.ADMIN,
                new dev.strategos.core.protocol.SpawnRelics(
                        List.of(
                                new dev.strategos.core.protocol.SpawnRelics.Cell(41, 51),
                                new dev.strategos.core.protocol.SpawnRelics.Cell(44, 50)),
                        0));
        h.step();
        assertThat(state(h).play().relics().count())
                .as("the relic on the pad is skipped")
                .isEqualTo(1);
        assertThat(state(h).play().sites().occupies(39, 49)).isTrue();
        assertThat(state(h).play().sites().occupies(42, 50)).isFalse();
    }

    @Test
    void aMatchWithoutSitesSavesHashesAndCountsAsBefore() {
        SimHarness h = match(Victory.CONQUEST);
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        h.runTicks(5);
        JsonObject snap =
                MatchSnapshotCodec.encode(JsonOps.INSTANCE, h.core().snapshot()).getAsJsonObject();
        assertThat(snap.getAsJsonObject("play").has("sites")).isFalse();
        assertThat(new SiteStore(2).mix(1234L))
                .as("an empty store leaves the hash alone")
                .isEqualTo(1234L);
        assertThat(restored(h).stateHash()).isEqualTo(h.stateHash());
        assertThat(state(h).treasury().save()).as("no sited block").hasSize(2 * 4 * 5);

        SimHarness withSite = match(Victory.CONQUEST);
        building(withSite, F0, 12, 12);
        building(withSite, F1, 90, 90);
        withSite.runTicks(4);
        sites(withSite, 40, 50);
        assertThat(withSite.stateHash()).as("a site is part of the state").isNotEqualTo(h.stateHash());
        assertThat(MatchSnapshotCodec.encode(JsonOps.INSTANCE, withSite.core().snapshot())
                        .getAsJsonObject()
                        .getAsJsonObject("play")
                        .has("sites"))
                .isTrue();
    }

    @Test
    void aGarrisonedUnitDoesNotCountTowardCapture() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        int centre = building(h, F0, 12, 12);
        int handle = unit(h, F0, 40.5, 52.5);
        MatchState s = state(h);
        int index = -1;
        for (int i = 0; i < s.entities().highWater(); i++) {
            if (s.entities().aliveAt(i) && s.entities().handleAt(i) == handle) {
                index = i;
            }
        }
        assertThat(index).isGreaterThanOrEqualTo(0);
        s.garrison().add(index, handle, centre); // inside, though its body is still beside the site
        h.runTicks(3 * Sites.SECOND);
        assertThat(store(h).points(0)).as("nobody outside the walls").isZero();
        assertThat(store(h).owner(0)).isEqualTo(SiteStore.NEUTRAL);
    }

    /** The claim of the cell above site {@code id}'s beacon among the world's claims, or null. */
    private static WorldEffect claimAbove(SimHarness h, int id) {
        SiteStore sites = store(h);
        return WorldClaims.of(state(h)).stream()
                .filter(e -> e.x() == sites.x(id) && e.y() == sites.y(id) + 1 && e.z() == sites.z(id))
                .findFirst()
                .orElse(null);
    }

    @Test
    void theCellAboveTheBeaconIsAlwaysClaimedSoARestoredOlderWorldIsPutRight() {
        SimHarness h = match(Victory.SITES);
        sites(h, 40, 50);
        WorldEffect neutral = claimAbove(h, 0);
        assertThat(neutral).as("claimed while neutral").isNotNull();
        assertThat(neutral.removes()).isTrue();
        assertThat(neutral.priority()).isEqualTo(WritePriority.COSMETIC);

        unit(h, F0, 40.5, 52.5);
        assertThat(h.runUntil(() -> store(h).owner(0) == 0, 200)).isTrue();
        assertThat(claimAbove(h, 0).state()).isEqualTo("minecraft:blue_stained_glass");
        assertThat(claimAbove(restored(h), 0).state())
                .as("a restore claims the same glass, which a reconciled chunk rewrites")
                .isEqualTo("minecraft:blue_stained_glass");

        store(h).setOwner(0, SiteStore.NEUTRAL);
        assertThat(claimAbove(h, 0).removes())
                .as("the owner was lost: the old glass is air again")
                .isTrue();
        assertThat(claimAbove(restored(h), 0).removes()).isTrue();
    }

    private static SimHarness legacyScene() {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .seed(LEGACY_SEED)
                .starts(List.of())
                .factions(2)
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        building(h, F0, 12, 12);
        building(h, F1, 90, 90);
        unit(h, F0, 40.5, 52.5);
        unit(h, F1, 60.5, 62.5);
        h.runTicks(200);
        return h;
    }

    private static final long LEGACY_SEED = 7L;

    /**
     * This site-free conquest scene hashed to -4918476460567468565L before sacred sites (M14 T12, 1abc2185).
     * M15 FOW-06 hashes pre-footprint evictedFloors in this fogged, non-legacy match so a restart without
     * slices preserves the same hidden terrain. An empty SiteStore still contributes nothing to the hash.
     * STRJ v1/v2 legacy replays retain their original hashes.
     */
    private static final long PRE_SITES_HASH = -4918476460567468565L;

    private static final long WITH_FLOORS_HASH = 5518595337997847216L;

    @Test
    void anEmptySiteStoreContributesNothingToTheStateHash() {
        var live = legacyScene();
        assertThat(live.stateHash()).isEqualTo(WITH_FLOORS_HASH);

        // Restore the same tick without the optional M15 field, before any terrain is republished.
        JsonObject snap = MatchSnapshotCodec.encode(
                        JsonOps.INSTANCE, live.core().snapshot())
                .getAsJsonObject();
        assertThat(snap.remove("evictedFloors")).isNotNull();
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snap), Migrations.production())
                .getOrThrow();
        var back = SimHarness.restore(decoded, state(live).templates());
        assertThat(back.core().snapshot().evictedFloors()).isEmpty();
        assertThat(back.stateHash()).isEqualTo(PRE_SITES_HASH);
    }

    @Test
    void restoreRefusesAStrangeOwnerAClaimWithoutPointsAnOverlapAndASiteOffTheMap() {
        MatchState s = state(match(Victory.SITES));
        SiteStore ok = new SiteStore(2);
        ok.restore(
                new SiteStore.Saved(List.of(
                        new SiteStore.Row(40, 1, 50, 0, 1, 7), new SiteStore.Row(60, 1, 50, SiteStore.NEUTRAL, -1, 0))),
                2,
                s.config().bounds());
        assertThat(ok.count()).isEqualTo(2);
        for (List<SiteStore.Row> bad : List.of(
                List.of(new SiteStore.Row(40, 1, 50, 2, -1, 0)),
                List.of(new SiteStore.Row(40, 1, 50, 0, 5, 3)),
                List.of(new SiteStore.Row(40, 1, 50, 0, 1, 0)),
                List.of(new SiteStore.Row(40, 1, 50, 0, -1, 3)),
                List.of(new SiteStore.Row(40, 1, 50, -2, -1, 0)),
                List.of(new SiteStore.Row(40, 1, 50, 0, -1, 0), new SiteStore.Row(42, 1, 51, 0, -1, 0)),
                List.of(new SiteStore.Row(0, 1, 50, 0, -1, 0)),
                List.of(new SiteStore.Row(500, 1, 50, 0, -1, 0)))) {
            assertThatThrownBy(() -> new SiteStore(2)
                            .restore(new SiteStore.Saved(bad), 2, s.config().bounds()))
                    .as("%s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
