package dev.strategos.core.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.NoticeKind;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.Notice;
import dev.strategos.core.sim.OutputEvent;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.UnitHurt;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.core.sim.stats.StatBreakdown;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * PERF-18's scene (M14 spec §2.14) on the core alone, on {@code strategos:lakeside}: it builds without a refusal, it
 * plays the same twice, and each element it adds is at work within the first {@value #WINDOW} ticks: the catapults fire
 * splash, a boat brings food, a transport carries its squad over and sets it ashore, the warships hit each other, a
 * trader completes a leg and the hero's aura covers the spearmen at its side.
 */
@Tag("slow") // a whole match on a 384 x 384 map: verifySlow, not verify (core-test-budget)
final class M14SceneTest {
    private static final int WINDOW = 3_600;
    private static final TemplateId INFANTRY = TemplateSet.INFANTRY;
    private static Lakeside map;
    private static Run shared;

    /** What a run saw: the results, the food at the start, and per tick counts of splash victims and the hero's fights. */
    private record Run(
            SimHarness h,
            M14Scene scene,
            List<CommandResult> results,
            long[] food,
            int mostSplashVictims,
            int heroFights,
            int shipFights) {}

    @BeforeAll
    static void load() {
        map = Lakeside.generate();
        shared = run(config(150), WINDOW);
    }

    private static M14Scene.Config config(int population) {
        try {
            Scenario shipped = LakesideTest.scenario();
            return new M14Scene.Config(
                    new Scenario(shipped.map(), "none", shipped.slots()),
                    MapChecker.docks(map.waypoints()),
                    population);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Run run(M14Scene.Config config, long ticks) {
        SimHarness h = SimHarness.builder()
                .size(Lakeside.SIZE, Lakeside.SIZE)
                .yBand(0, Lakeside.HEIGHT, 16)
                .seed(SimHarness.DEFAULT_SEED)
                .factions(M14Scene.FACTIONS)
                .rules(MatchRules.DEFAULTS.withPlay(PlayRules.DEFAULTS))
                .templates(TemplateSet.builtin())
                .starts(map.startSlots())
                .build();
        h.publishAll(map.voxels());
        h.step();
        M14Scene scene = (M14Scene) config.create(map.startSlots());
        for (SoakScene.Issue i : scene.setup(TemplateSet.builtin())) {
            h.submit(i.issuer(), i.command());
        }
        List<CommandResult> results = new ArrayList<>();
        int foodIndex = h.queries().config().rules().economy().indexOf("food");
        long[] food = new long[2];
        int mostSplash = 0;
        int heroFights = 0;
        int shipFights = 0;
        MatchQueries q = h.queries();
        for (long t = 0; t < ticks; t++) {
            TickOutputs out = h.step();
            java.util.Map<Integer, java.util.Set<Integer>> victims = new java.util.HashMap<>();
            for (OutputEvent e : out.events()) {
                if (e instanceof CommandResult r) {
                    results.add(r);
                } else if (e instanceof UnitHurt hurt) {
                    UnitView by = q.unit(hurt.attacker());
                    UnitView to = q.unit(hurt.handle());
                    if (by != null && by.template().equals(M14Scene.CATAPULT)) { // one blow, one attacker, one tick
                        victims.computeIfAbsent(hurt.attacker(), k -> new java.util.HashSet<>())
                                .add(hurt.handle());
                    }
                    if (by != null
                            && to != null
                            && by.template().equals(M14Scene.WARSHIP)
                            && to.template().equals(M14Scene.WARSHIP)) {
                        shipFights++;
                    }
                    if ((by != null && by.template().equals(M14Scene.HERO))
                            || (to != null && to.template().equals(M14Scene.HERO))) {
                        heroFights++;
                    }
                } else if (e instanceof Notice n && n.kind() == NoticeKind.STUCK) {
                    UnitView u = q.unit(n.handle());
                    scene.gaveUp(u == null ? "gone" : u.template().value() + " " + u.state());
                }
            }
            for (java.util.Set<Integer> hit : victims.values()) {
                mostSplash = Math.max(mostSplash, hit.size());
            }
            for (SoakScene.Issue i : scene.next(h.core().queries())) {
                h.submit(i.issuer(), i.command());
            }
            if (t == 5) {
                food[0] = h.queries().treasury(new FactionSlot(0)).stock().get(foodIndex);
                food[1] = h.queries().treasury(new FactionSlot(1)).stock().get(foodIndex);
            }
        }
        return new Run(h, scene, results, food, mostSplash, heroFights, shipFights);
    }

    private static String kindOf(CommandResult r) {
        return r.kind() + " " + r.firstReason();
    }

    @Test
    void itBuildsWithoutARefusalAtBothScales() {
        assertThat(shared.results())
                .filteredOn(r -> r.issuer().isAdmin() && r.outcome() != CommandOutcome.ACCEPTED)
                .as("the scene's commands refused")
                .extracting(M14SceneTest::kindOf)
                .isEmpty();
        Run stress = run(config(300), 40);
        assertThat(stress.results())
                .filteredOn(r -> r.issuer().isAdmin() && r.outcome() != CommandOutcome.ACCEPTED)
                .extracting(M14SceneTest::kindOf)
                .isEmpty();
        assertThat(stress.h().queries().unitCount()).isGreaterThanOrEqualTo(4 * 300);
        assertThat(run(config(150), 40).h().queries().unitCount()).isGreaterThanOrEqualTo(4 * 150);
        System.out.println("m14 scene after " + WINDOW + " ticks: "
                + shared.h().queries().unitCount() + " units, "
                + shared.scene().crossings() + " crossings, " + shared.scene().waves() + " waves, "
                + shared.scene().replacements() + " replacements, "
                + shared.h().events(ShotFired.class).size() + " shots");
    }

    @Test
    void itPlaysTheSameTwice() {
        Run a = run(config(150), 1_500);
        Run b = run(config(150), 1_500);
        assertThat(a.h().stateHash()).isEqualTo(b.h().stateHash());
    }

    @Test
    void theCatapultsFireSplashIntoTheWaves() {
        MatchQueries q = shared.h().queries();
        long volleys = shared.h().events(ShotFired.class).stream()
                .filter(e -> {
                    UnitView s = q.unit(e.shooter());
                    return s != null && s.template().equals(M14Scene.CATAPULT);
                })
                .count();
        assertThat(volleys).as("catapult volleys").isGreaterThan(8);
        assertThat(shared.mostSplashVictims())
                .as("most units one catapult's blow hurt in a tick")
                .isGreaterThanOrEqualTo(2);
        assertThat(shared.scene().waves()).as("waves spawned after the first").isGreaterThanOrEqualTo(1);
    }

    @Test
    void aBoatBringsFoodHome() {
        MatchQueries q = shared.h().queries();
        int food = q.config().rules().economy().indexOf("food");
        for (int f = 0; f < 2; f++) {
            assertThat(q.treasury(new FactionSlot(f)).stock().get(food))
                    .as("faction " + f + "'s food after its boat's trips")
                    .isGreaterThan(shared.food()[f]);
        }
    }

    @Test
    void aTransportCarriesItsSquadOverAndSetsItAshore() {
        assertThat(shared.scene().crossings()).as("squads set ashore").isGreaterThanOrEqualTo(2);
        for (int f = 0; f < 2; f++) {
            assertThat(shared.scene().crossingsOf(f))
                    .as("faction " + f + "'s transport's legs")
                    .isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    void theWarshipsHitEachOther() {
        assertThat(shared.shipFights()).as("hits between warships").isGreaterThan(0);
    }

    @Test
    void aTraderCompletesALegAndBanksItsTrip() {
        MatchQueries q = shared.h().queries();
        int iron = q.config().rules().economy().indexOf("iron");
        for (int f = 0; f < M14Scene.FACTIONS; f++) {
            assertThat(q.treasury(new FactionSlot(f)).traded().get(iron))
                    .as("faction " + f + "'s traded iron")
                    .isGreaterThan(0);
        }
    }

    @Test
    void theHerosAuraCoversTheSpearmenAtItsSide() {
        MatchQueries q = shared.h().queries();
        boolean covered = false;
        for (int handle : q.unitHandlesOf(new FactionSlot(0))) {
            UnitView u = q.unit(handle);
            if (u == null || !u.template().equals(INFANTRY)) {
                continue;
            }
            StatBreakdown hack = q.stats(handle, CorePaths.MELEE_HACK);
            if (hack != null && hack.result() > hack.base() * 1.1) {
                covered = true;
                break;
            }
        }
        assertThat(covered)
                .as("a spearman of the hero's faction with battle cry on its attack")
                .isTrue();
        assertThat(shared.heroFights()).as("blows the hero dealt or took").isGreaterThan(0);
    }

    @Test
    void aPierIsBuiltAndDemolishedSoTheWaterGridUpdatesInTheWindow() {
        assertThat(shared.scene().piers()).as("piers built and demolished").isGreaterThanOrEqualTo(2);
    }

    @Test
    void noElementGivesUpItsOrders() {
        java.util.Map<String, Integer> given = shared.scene().givenUp();
        System.out.println("m14 scene orders given up: " + given);
        assertThat(given.keySet())
                .as("who gave up an order: crowded spearmen, horsemen and archers may (a melee that cannot get nearer);"
                        + " a catapult, the hero, a ship or a trader never")
                .allSatisfy(who -> assertThat(who)
                        .doesNotContain("catapult", "hero", "trader", "fishing_boat", "transport", "warship"));
    }
}
