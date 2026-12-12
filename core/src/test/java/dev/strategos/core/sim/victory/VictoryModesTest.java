package dev.strategos.core.sim.victory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.CanonicalJson;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.CommandKinds;
import dev.strategos.core.protocol.CommandOutcome;
import dev.strategos.core.protocol.DeleteUnits;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.Grant;
import dev.strategos.core.protocol.PlaceBuilding;
import dev.strategos.core.protocol.QueueMode;
import dev.strategos.core.protocol.RejectReason;
import dev.strategos.core.protocol.Research;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.shared.Victory.Flag;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.CountdownCancelled;
import dev.strategos.core.sim.CountdownStarted;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.FactionDefeated;
import dev.strategos.core.sim.KernelAccess;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchEnded;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.Outcome;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.UnitCreated;
import dev.strategos.core.sim.build.BuildingLife;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.hero.HeroRoster;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.ReplayDriver;
import dev.strategos.core.sim.persist.MatchSnapshotCodec;
import dev.strategos.core.sim.persist.Migrations;
import dev.strategos.core.testkit.JournalFiles;
import dev.strategos.core.testkit.ReplayRunner;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.VoxelFixtures;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * L1 coverage for MATCH-10 victory modes (M14 §2.6): wonder countdowns, capture/destruction cancellation, multiple
 * wonders per holder, regicide hero defeat and deletion refusal, combined conquest, coalition win, snapshot/hash parity,
 * and legacy save/journal/wire encoding identity.
 */
class VictoryModesTest {
    private static final TemplateId CENTRE = new TemplateId("strategos:building/civic_centre");
    private static final TemplateId WONDER = new TemplateId("strategos:building/wonder");
    private static final TemplateId HERO = new TemplateId("strategos:unit/hero_strategos");
    private static final FactionSlot F0 = new FactionSlot(0);
    private static final FactionSlot F1 = new FactionSlot(1);
    private static final FactionSlot F2 = new FactionSlot(2);
    private static final FactionSlot F3 = new FactionSlot(3);
    private static final PlayerSlot P0 = new PlayerSlot(0);

    private static SimHarness match(int factions, Victory victory, VictoryRules rules) {
        SimHarness h = SimHarness.builder()
                .size(128, 128)
                .yBand(0, 31, 1)
                .factions(factions)
                .rules(MatchRules.DEFAULTS.withPlay(new PlayRules(victory, false, true, false, false, false, rules)))
                .build();
        h.publishAll(VoxelFixtures.flat(128, 128, 32, 1));
        return h;
    }

    private static MatchState state(SimHarness h) {
        return KernelAccess.state(h.core());
    }

    private static int spawnBuilding(SimHarness h, TemplateId id, FactionSlot faction, int x, int z) {
        h.submit(PlayerSlot.ADMIN, new SpawnBuilding(id, faction, x, z, 0));
        h.step();
        int[] handles = state(h).buildings().handles();
        return handles[handles.length - 1];
    }

    private static int spawnUnit(SimHarness h, TemplateId id, FactionSlot faction, double x, double z) {
        h.submit(PlayerSlot.ADMIN, new SpawnUnits(id, faction, new Vec2d(x, z), 1, 0));
        return h.step().events().stream()
                .filter(UnitCreated.class::isInstance)
                .mapToInt(e -> ((UnitCreated) e).handle())
                .findFirst()
                .orElseThrow();
    }

    private static TemplateSet withFastCity() {
        TemplateSet b = TemplateSet.builtin();
        List<TemplateCompiler.Flat> flats = new ArrayList<>();
        for (UnitTemplate t : b.all()) {
            JsonObject json = b.flattened(t.id()).deepCopy();
            if (t.id().equals(CENTRE)) {
                json.getAsJsonObject("Researcher").addProperty("techs", "strategos:phase_city");
            }
            flats.add(new TemplateCompiler.Flat(t.id(), t.netIndex(), json));
        }
        List<TemplateCompiler.TechFlat> techs = new ArrayList<>();
        for (TechDef t : b.techs()) {
            JsonObject json = t.toJson();
            if (t.id().value().equals("strategos:phase_city")) {
                json.addProperty("time", 1);
                json.remove("requires");
            }
            techs.add(new TemplateCompiler.TechFlat(t.id(), t.netIndex(), json));
        }
        return TemplateCompiler.fromFlattened(flats, techs).set();
    }

    private static void unlockCityFor(SimHarness h, FactionSlot faction, int centre) {
        h.schedule(h.tick() + 1, new ContentSwap(withFastCity()));
        h.step();
        h.submit(new PlayerSlot(faction.value()), new Research(centre, new TechId("strategos:phase_city")));
        h.runTicks(25);
        assertThat(state(h).progress().researched(faction.value(), new TechId("strategos:phase_city")))
                .isTrue();
    }

    @Test
    void wonderStartsCountdownOnCompletionAndWinsExactlyAtEndTick() {
        VictoryRules shortHold = new VictoryRules(40, 40, 5);
        SimHarness h = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        int c0 = spawnBuilding(h, CENTRE, F0, 12, 12);
        spawnBuilding(h, CENTRE, F1, 90, 90);
        for (String res : List.of("food", "wood", "stone", "iron")) {
            h.submit(PlayerSlot.ADMIN, new Grant(F0, res, 3_000));
        }
        unlockCityFor(h, F0, c0);
        int worker = spawnUnit(h, TemplateSet.WORKER, F0, 30, 14);
        h.submit(P0, new PlaceBuilding(WONDER, 32, 12, 0, UnitSet.of(worker), QueueMode.REPLACE));
        h.step();
        assertThat(h.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        int wonder = -1;
        for (int handle : state(h).buildings().handles()) {
            if (state(h).templates()
                    .byIndex(state(h).buildings().template(handle))
                    .id()
                    .equals(WONDER)) {
                wonder = handle;
            }
        }
        assertThat(wonder).isPositive();
        assertThat(state(h).buildings().state(wonder)).isEqualTo(BuildingStore.FOUNDATION);
        int target = wonder;
        assertThat(h.runUntil(() -> state(h).buildings().state(target) == BuildingStore.CONSTRUCTING, 40))
                .isTrue();
        assertThat(h.events(CountdownStarted.class)).isEmpty();
        assertThat(state(h).play().victory().empty()).isTrue();

        // Advance construction to completion via worker contributions.
        while (state(h).buildings().state(target) == BuildingStore.CONSTRUCTING) {
            state(h).buildings().contribute(target, 1_000);
            h.step();
        }
        assertThat(state(h).buildings().state(target)).isEqualTo(BuildingStore.COMPLETE);
        long startTick = h.tick();
        long endTick = startTick + 40;
        assertThat(h.events(CountdownStarted.class))
                .containsExactly(new CountdownStarted(Flag.WONDER.code(), F0, endTick));
        assertThat(h.core().queries().countdowns())
                .containsExactly(new VictoryState.Countdown(Flag.WONDER.code(), 0, endTick, target));

        // 1 tick before endTick: still running, no win yet.
        h.runTicks(39);
        assertThat(h.tick()).isEqualTo(endTick - 1);
        assertThat(state(h).outcome().ended()).isFalse();
        assertThat(h.events(MatchEnded.class)).isEmpty();

        // Exactly at endTick: holder wins.
        h.step();
        assertThat(h.tick()).isEqualTo(endTick);
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(state(h).outcome().winners()).containsExactly(0);
        assertThat(h.events(MatchEnded.class)).singleElement().satisfies(ended -> {
            assertThat(ended.winners()).containsExactly(0);
            assertThat(ended.ticks()).isEqualTo(endTick);
        });
    }

    @Test
    void wonderDestroyedOrCapturedCancelsCountdownAndMultipleWondersFollowFirstStanding() {
        VictoryRules shortHold = new VictoryRules(30, 30, 5);

        // Destruction mid-countdown emits CountdownCancelled and prevents victory.
        SimHarness destroyed = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        spawnBuilding(destroyed, CENTRE, F0, 12, 12);
        spawnBuilding(destroyed, CENTRE, F1, 90, 90);
        int w1 = spawnBuilding(destroyed, WONDER, F0, 32, 12);
        long firstEnd = destroyed.tick() + 30;
        assertThat(destroyed.events(CountdownStarted.class))
                .containsExactly(new CountdownStarted(Flag.WONDER.code(), F0, firstEnd));
        destroyed.runTicks(10);
        state(destroyed).queueDamage(Damage.lethal(w1, Handle.NONE));
        destroyed.step();
        assertThat(destroyed.events(CountdownCancelled.class))
                .containsExactly(new CountdownCancelled(Flag.WONDER.code(), F0));
        assertThat(destroyed.core().queries().countdowns()).isEmpty();
        destroyed.runTicks(40);
        assertThat(state(destroyed).outcome().ended()).isFalse();

        // Capture mid-countdown cancels the old holder's countdown and starts one for the capturer.
        SimHarness captured = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        spawnBuilding(captured, CENTRE, F0, 12, 12);
        spawnBuilding(captured, CENTRE, F1, 90, 90);
        int wCap = spawnBuilding(captured, WONDER, F0, 32, 12);
        captured.runTicks(10);
        BuildingLife.transfer(state(captured), wCap, 1);
        captured.step();
        assertThat(captured.events(CountdownCancelled.class))
                .containsExactly(new CountdownCancelled(Flag.WONDER.code(), F0));
        long capEnd = captured.tick() + 30;
        assertThat(captured.events(CountdownStarted.class))
                .hasSize(2)
                .last()
                .isEqualTo(new CountdownStarted(Flag.WONDER.code(), F1, capEnd));
        captured.runTicks(30);
        assertThat(state(captured).outcome().ended()).isTrue();
        assertThat(state(captured).outcome().winners()).containsExactly(1);

        // Multiple wonders: only one countdown per holder; destroying the second leaves the first active,
        // and destroying the first cancels and starts a fresh countdown on the second still-standing wonder.
        SimHarness multi = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        spawnBuilding(multi, CENTRE, F0, 12, 12);
        spawnBuilding(multi, CENTRE, F1, 90, 90);
        int first = spawnBuilding(multi, WONDER, F0, 32, 12);
        long trackedEnd = multi.tick() + 30;
        multi.runTicks(5);
        int second = spawnBuilding(multi, WONDER, F0, 52, 12);
        assertThat(multi.events(CountdownStarted.class)).hasSize(1);
        assertThat(multi.core().queries().countdowns())
                .containsExactly(new VictoryState.Countdown(Flag.WONDER.code(), 0, trackedEnd, first));

        // Destroying first cancels its countdown and picks up the second still-standing wonder.
        state(multi).queueDamage(Damage.lethal(first, Handle.NONE));
        multi.step();
        assertThat(multi.events(CountdownCancelled.class))
                .containsExactly(new CountdownCancelled(Flag.WONDER.code(), F0));
        long secondEnd = multi.tick() + 30;
        assertThat(multi.core().queries().countdowns())
                .containsExactly(new VictoryState.Countdown(Flag.WONDER.code(), 0, secondEnd, second));
    }

    @Test
    void wonderWithWonderFlagOffStartsNothingAndCoalitionWinsOnHold() {
        VictoryRules shortHold = new VictoryRules(20, 20, 5);
        SimHarness off = match(2, Victory.CONQUEST, shortHold);
        spawnBuilding(off, CENTRE, F0, 12, 12);
        spawnBuilding(off, CENTRE, F1, 90, 90);
        spawnBuilding(off, WONDER, F0, 32, 12);
        off.runTicks(40);
        assertThat(off.events(CountdownStarted.class)).isEmpty();
        assertThat(state(off).play().victory().empty()).isTrue();
        assertThat(state(off).outcome().ended()).isFalse();

        // Locked allies win together when one ally holds a wonder to completion; defeated ally excluded.
        SimHarness team = match(4, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        DiplomacyState locked =
                DiplomacyState.identity(4).withTeam(F1, 0).withTeam(F3, 2).lockTeams();
        team.schedule(1, new DiplomacySetup(locked.snapshot()));
        spawnBuilding(team, CENTRE, F0, 10, 10);
        spawnBuilding(team, CENTRE, F1, 30, 10);
        spawnBuilding(team, CENTRE, F2, 90, 90);
        spawnBuilding(team, CENTRE, F3, 110, 90);
        spawnBuilding(team, WONDER, F0, 50, 10);
        team.runTicks(20);
        assertThat(state(team).outcome().ended()).isTrue();
        assertThat(state(team).outcome().winners()).containsExactly(0, 1);
    }

    @Test
    void regicideDefeatsOnlyThatFactionFollowsTeamRuleAndRefusesDelete() {
        // 3 factions, no teams: losing F0's hero defeats F0; F1 and F2 continue until F1's hero also dies.
        SimHarness freeForAll = match(3, Victory.REGICIDE, VictoryRules.DEFAULTS);
        int h0 = spawnUnit(freeForAll, HERO, F0, 20, 20);
        int h1 = spawnUnit(freeForAll, HERO, F1, 60, 20);
        spawnUnit(freeForAll, HERO, F2, 100, 20);
        int decoy = spawnUnit(freeForAll, TemplateSet.WORKER, F0, 24, 20);

        // Regicide hero cannot be deleted by owner; non-regicide unit can be deleted.
        freeForAll.submit(P0, new DeleteUnits(UnitSet.of(h0)));
        freeForAll.step();
        CommandResult refused = freeForAll.results().getLast();
        assertThat(refused.outcome()).isEqualTo(CommandOutcome.REJECTED);
        assertThat(refused.firstReason()).isEqualTo(RejectReason.UNSUPPORTED);
        assertThat(state(freeForAll).entities().isAlive(h0)).isTrue();

        freeForAll.submit(P0, new DeleteUnits(UnitSet.of(decoy)));
        freeForAll.step();
        assertThat(freeForAll.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(state(freeForAll).entities().isAlive(decoy)).isFalse();

        // Kill F0's hero -> F0 defeated, match continues.
        freeForAll.damage(new ExternalDamage(h0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        freeForAll.step();
        assertThat(freeForAll.events(FactionDefeated.class))
                .containsExactly(new FactionDefeated(F0, FactionDefeated.REGICIDE));
        assertThat(state(freeForAll).outcome().defeated(0)).isTrue();
        assertThat(state(freeForAll).outcome().ended()).isFalse();

        // Kill F1's hero -> F2 wins alone.
        freeForAll.damage(new ExternalDamage(h1, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        freeForAll.step();
        assertThat(state(freeForAll).outcome().ended()).isTrue();
        assertThat(state(freeForAll).outcome().winners()).containsExactly(2);

        // Team rule: 4 factions (0+1 vs 2+3). Losing F0 leaves F1 alive; losing F2 and F3 gives F1 sole win.
        SimHarness teams = match(4, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        DiplomacyState locked =
                DiplomacyState.identity(4).withTeam(F1, 0).withTeam(F3, 2).lockTeams();
        teams.schedule(1, new DiplomacySetup(locked.snapshot()));
        int th0 = spawnUnit(teams, HERO, F0, 12, 12);
        spawnBuilding(teams, CENTRE, F0, 16, 16); // F0 still owns a building, yet hero death still defeats F0
        spawnUnit(teams, HERO, F1, 32, 12);
        int th2 = spawnUnit(teams, HERO, F2, 92, 92);
        int th3 = spawnUnit(teams, HERO, F3, 112, 92);

        teams.damage(new ExternalDamage(th0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        teams.step();
        assertThat(state(teams).outcome().defeated(0)).isTrue();
        assertThat(state(teams).outcome().ended()).isFalse();

        teams.damage(new ExternalDamage(th2, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        teams.damage(new ExternalDamage(th3, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        teams.step();
        assertThat(state(teams).outcome().ended()).isTrue();
        assertThat(state(teams).outcome().winners()).containsExactly(1);
    }

    @Test
    void wonderHolderDefeatedByOtherMeansCancelsCountdownWhileWonderStands() {
        VictoryRules shortHold = new VictoryRules(30, 30, 5);
        SimHarness h = match(3, Victory.of(Flag.WONDER, Flag.REGICIDE), shortHold);
        spawnBuilding(h, CENTRE, F0, 12, 12);
        spawnBuilding(h, CENTRE, F1, 90, 90);
        spawnBuilding(h, CENTRE, F2, 90, 12);
        int h0 = spawnUnit(h, HERO, F0, 20, 20);
        spawnUnit(h, HERO, F1, 80, 90);
        spawnUnit(h, HERO, F2, 80, 20);
        int wonder = spawnBuilding(h, WONDER, F0, 32, 12);
        assertThat(h.core().queries().countdowns()).hasSize(1);

        // Kill F0's regicide hero mid-countdown while F0's wonder remains standing.
        h.runTicks(10);
        h.damage(new ExternalDamage(h0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        h.step();
        assertThat(state(h).outcome().defeated(0)).isTrue();
        assertThat(state(h).buildings().alive(wonder)).isTrue();
        assertThat(h.events(CountdownCancelled.class)).containsExactly(new CountdownCancelled(Flag.WONDER.code(), F0));
        assertThat(h.core().queries().countdowns()).isEmpty();
        assertThat(state(h).outcome().ended()).isFalse();

        // Advancing past the original endTick does not award F0 a wonder win.
        h.runTicks(30);
        assertThat(state(h).outcome().ended()).isFalse();
    }

    @Test
    void simultaneousNonAlliedCountdownsDrawWhileLockedAlliesWin() {
        VictoryRules shortHold = new VictoryRules(20, 20, 5);

        // Two non-allied holders finishing on the same tick draw.
        SimHarness freeForAll = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        spawnBuilding(freeForAll, CENTRE, F0, 12, 12);
        spawnBuilding(freeForAll, CENTRE, F1, 90, 90);
        freeForAll.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F0, 32, 12, 0));
        freeForAll.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F1, 70, 90, 0));
        freeForAll.step();
        assertThat(freeForAll.core().queries().countdowns()).hasSize(2);
        freeForAll.runTicks(20);
        assertThat(state(freeForAll).outcome().ended()).isTrue();
        assertThat(state(freeForAll).outcome().winners()).isEmpty();
        assertThat(state(freeForAll).outcome().winner()).isEqualTo(Outcome.NONE);
        assertThat(freeForAll.events(MatchEnded.class)).singleElement().satisfies(end -> {
            assertThat(end.winners()).isEmpty();
            assertThat(end.winner()).isEqualTo(Outcome.NONE);
        });

        // Two locked allies finishing on the same tick win together as a coalition.
        SimHarness allied = match(4, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        DiplomacyState locked =
                DiplomacyState.identity(4).withTeam(F1, 0).withTeam(F3, 2).lockTeams();
        allied.schedule(1, new DiplomacySetup(locked.snapshot()));
        spawnBuilding(allied, CENTRE, F0, 10, 10);
        spawnBuilding(allied, CENTRE, F1, 30, 10);
        spawnBuilding(allied, CENTRE, F2, 90, 90);
        spawnBuilding(allied, CENTRE, F3, 110, 90);
        allied.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F0, 50, 10, 0));
        allied.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F1, 50, 30, 0));
        allied.step();
        allied.runTicks(20);
        assertThat(state(allied).outcome().ended()).isTrue();
        assertThat(state(allied).outcome().winners()).containsExactly(0, 1);

        // Locked teams where an allied holder and an enemy holder finish on the same tick still draw.
        SimHarness mixed = match(4, Victory.of(Flag.CONQUEST, Flag.WONDER), shortHold);
        mixed.schedule(1, new DiplomacySetup(locked.snapshot()));
        spawnBuilding(mixed, CENTRE, F0, 10, 10);
        spawnBuilding(mixed, CENTRE, F1, 30, 10);
        spawnBuilding(mixed, CENTRE, F2, 90, 90);
        spawnBuilding(mixed, CENTRE, F3, 110, 90);
        mixed.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F0, 50, 10, 0));
        mixed.submit(PlayerSlot.ADMIN, new SpawnBuilding(WONDER, F2, 70, 90, 0));
        mixed.step();
        mixed.runTicks(20);
        assertThat(state(mixed).outcome().ended()).isTrue();
        assertThat(state(mixed).outcome().winners()).isEmpty();
    }

    @Test
    void mutualEliminationAcrossConquestAndRegicideOnSameTickIsADraw() {
        // CONQUEST + REGICIDE: F0 has hero + centre, F1 has centre (no hero).
        // Advance past the first conquest cadence tick (13) so F1 is held, then on tick 33 F1 loses its centre and
        // F0's hero dies on the same tick -> draw.
        SimHarness h = match(2, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(h, CENTRE, F0, 12, 12);
        int c1 = spawnBuilding(h, CENTRE, F1, 90, 90);
        int h0 = spawnUnit(h, HERO, F0, 20, 20);
        while (h.tick() < 32) {
            h.step();
        }
        state(h).queueDamage(Damage.lethal(c1, Handle.NONE));
        h.damage(new ExternalDamage(h0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        h.step();
        assertThat(h.tick()).isEqualTo(33);
        assertThat(state(h).outcome().defeated(0)).isTrue();
        assertThat(state(h).outcome().defeated(1)).isTrue();
        assertThat(state(h).outcome().ended()).isTrue();
        assertThat(state(h).outcome().winners()).isEmpty();
        assertThat(state(h).outcome().winner()).isEqualTo(Outcome.NONE);
        assertThat(h.events(MatchEnded.class))
                .singleElement()
                .satisfies(end -> assertThat(end.winners()).isEmpty());

        // CIVIC_CENTRE + REGICIDE: F1 loses its last centre on the same tick F0's hero dies -> draw.
        SimHarness ccReg = match(2, Victory.of(Flag.CIVIC_CENTRE, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(ccReg, CENTRE, F0, 12, 12);
        int cc1 = spawnBuilding(ccReg, CENTRE, F1, 90, 90);
        int ccH0 = spawnUnit(ccReg, HERO, F0, 20, 20);
        state(ccReg).queueDamage(Damage.lethal(cc1, Handle.NONE));
        ccReg.damage(new ExternalDamage(ccH0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        ccReg.step();
        assertThat(state(ccReg).outcome().defeated(0)).isTrue();
        assertThat(state(ccReg).outcome().defeated(1)).isTrue();
        assertThat(state(ccReg).outcome().ended()).isTrue();
        assertThat(state(ccReg).outcome().winners()).isEmpty();
    }

    @Test
    void regicideWithMissingHeroCountsUndefeatedFactionsAsStandingAndNeverDrawsOnSurvivor() {
        // 2-faction REGICIDE-only where F1 has no hero: killing F0's hero gives F1 the win (not a draw).
        SimHarness regOnly = match(2, Victory.REGICIDE, VictoryRules.DEFAULTS);
        int h0 = spawnUnit(regOnly, HERO, F0, 20, 20);
        regOnly.damage(new ExternalDamage(h0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        regOnly.step();
        assertThat(state(regOnly).outcome().ended()).isTrue();
        assertThat(state(regOnly).outcome().winners()).containsExactly(1);
        var back = SimHarness.restore(
                MatchSnapshotCodec.decode(
                                new Dynamic<>(
                                        JsonOps.INSTANCE,
                                        MatchSnapshotCodec.encode(
                                                JsonOps.INSTANCE, regOnly.core().snapshot())),
                                Migrations.production())
                        .getOrThrow(),
                state(regOnly).templates());
        assertThat(back.stateHash()).isEqualTo(regOnly.stateHash());

        // CONQUEST + REGICIDE where F1 has no hero: F1 is still defeated by losing all units/buildings.
        SimHarness comb = match(2, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(comb, CENTRE, F0, 12, 12);
        spawnUnit(comb, HERO, F0, 20, 20);
        int c1 = spawnBuilding(comb, CENTRE, F1, 90, 90);
        comb.runTicks(14);
        state(comb).queueDamage(Damage.lethal(c1, Handle.NONE));
        comb.runTicks(20);
        assertThat(state(comb).outcome().ended()).isTrue();
        assertThat(state(comb).outcome().winners()).containsExactly(0);
    }

    @Test
    void deadRegicideHeroLeavesNoStaleHandleWhenMatchEndsOrRegicideIsToggledOff() {
        // Scenario 1: Match ends by conquest on the tick F0's hero dies (F1 conquered, F0 hero dies after or on end).
        SimHarness onEnd = match(2, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(onEnd, CENTRE, F0, 12, 12);
        int h0 = spawnUnit(onEnd, HERO, F0, 20, 20);
        int c1 = spawnBuilding(onEnd, CENTRE, F1, 90, 90);
        while (onEnd.tick() < 32) {
            onEnd.step();
        }
        state(onEnd).queueDamage(Damage.lethal(c1, Handle.NONE));
        onEnd.step();
        assertThat(state(onEnd).outcome().ended()).isTrue();
        // Now kill F0's regicide hero after the match has already ended.
        onEnd.damage(new ExternalDamage(h0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        onEnd.step();
        HeroRoster rosterOnEnd = state(onEnd).play().heroes();
        assertThat(rosterOnEnd.regicide(0)).isEqualTo(Handle.NONE);
        assertThat(rosterOnEnd.regicideLost(0)).isFalse();
        var decodedOnEnd = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, onEnd.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        SimHarness restoredOnEnd = SimHarness.restore(decodedOnEnd, state(onEnd).templates());
        assertThat(restoredOnEnd.stateHash()).isEqualTo(onEnd.stateHash());

        // Scenario 1b: F1's hero and last centre both die on conquest cadence tick 33 (same-tick conquest + regicide).
        SimHarness sameTick = match(2, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(sameTick, CENTRE, F0, 12, 12);
        spawnUnit(sameTick, HERO, F0, 20, 20);
        int sc1 = spawnBuilding(sameTick, CENTRE, F1, 90, 90);
        int sh1 = spawnUnit(sameTick, HERO, F1, 80, 80);
        while (sameTick.tick() < 32) {
            sameTick.step();
        }
        state(sameTick).queueDamage(Damage.lethal(sc1, Handle.NONE));
        sameTick.damage(new ExternalDamage(sh1, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        sameTick.step();
        assertThat(state(sameTick).outcome().ended()).isTrue();
        assertThat(state(sameTick).outcome().winners()).containsExactly(0);
        assertThat(state(sameTick).play().heroes().regicide(1)).isEqualTo(Handle.NONE);
        assertThat(state(sameTick).play().heroes().regicideLost(1)).isFalse();
        var decodedSame = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, sameTick.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        SimHarness restoredSame =
                SimHarness.restore(decodedSame, state(sameTick).templates());
        assertThat(restoredSame.stateHash()).isEqualTo(sameTick.stateHash());

        // Scenario 2: RuleChange turns regicide off, hero dies later -> snapshot loads cleanly and re-enabling
        // regicide does not defeat the faction at once.
        SimHarness toggled = match(2, Victory.of(Flag.CONQUEST, Flag.REGICIDE), VictoryRules.DEFAULTS);
        spawnBuilding(toggled, CENTRE, F0, 12, 12);
        spawnBuilding(toggled, CENTRE, F1, 90, 90);
        int th0 = spawnUnit(toggled, HERO, F0, 20, 20);
        spawnUnit(toggled, HERO, F1, 80, 80);
        toggled.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest"));
        toggled.step();
        toggled.damage(new ExternalDamage(th0, ExternalDamage.Kind.LETHAL, 0, ExternalDamage.SourceKind.NONE));
        toggled.step();
        assertThat(state(toggled).outcome().defeated(0)).isFalse();
        assertThat(state(toggled).play().heroes().regicide(0)).isEqualTo(Handle.NONE);
        var decodedToggled = MatchSnapshotCodec.decode(
                        new Dynamic<>(
                                JsonOps.INSTANCE,
                                MatchSnapshotCodec.encode(
                                        JsonOps.INSTANCE, toggled.core().snapshot())),
                        Migrations.production())
                .getOrThrow();
        SimHarness restoredToggled =
                SimHarness.restore(decodedToggled, state(toggled).templates());
        assertThat(restoredToggled.stateHash()).isEqualTo(toggled.stateHash());

        // Re-enabling regicide does not defeat F0 from the earlier death.
        restoredToggled.submit(PlayerSlot.ADMIN, new RuleChange("victory", "conquest+regicide"));
        restoredToggled.step();
        assertThat(state(restoredToggled).outcome().defeated(0)).isFalse();
        assertThat(state(restoredToggled).outcome().ended()).isFalse();
    }

    @Test
    void conquestWorksAloneAndCombinedWithWonderAndRegicide() {
        VictoryRules shortHold = new VictoryRules(200, 200, 5);
        for (Victory mode : List.of(
                Victory.CONQUEST,
                Victory.of(Flag.CONQUEST, Flag.WONDER),
                Victory.of(Flag.CONQUEST, Flag.WONDER, Flag.REGICIDE))) {
            SimHarness h = match(2, mode, shortHold);
            spawnBuilding(h, CENTRE, F0, 12, 12);
            int c1 = spawnBuilding(h, CENTRE, F1, 90, 90);
            if (mode.hasRegicide()) {
                // F0 has a hero; F1 has no hero so ConquestCount ends the match without regicide.
                spawnUnit(h, HERO, F0, 20, 20);
            }
            h.runTicks(14);
            state(h).queueDamage(Damage.lethal(c1, Handle.NONE));
            h.runTicks(20);
            assertThat(h.events(FactionDefeated.class))
                    .containsExactly(new FactionDefeated(F1, FactionDefeated.CONQUERED));
            assertThat(state(h).outcome().ended()).isTrue();
            assertThat(state(h).outcome().winners()).containsExactly(0);
        }
    }

    @Test
    void saveAndRestoreMidCountdownAndRegicideMatchesLiveHashAndEndTick() {
        VictoryRules shortHold = new VictoryRules(30, 30, 5);
        SimHarness live = match(2, Victory.of(Flag.CONQUEST, Flag.WONDER, Flag.REGICIDE), shortHold);
        spawnBuilding(live, CENTRE, F0, 12, 12);
        spawnBuilding(live, CENTRE, F1, 90, 90);
        spawnUnit(live, HERO, F0, 20, 20);
        spawnUnit(live, HERO, F1, 80, 80);
        spawnBuilding(live, WONDER, F0, 32, 12);
        long endTick = live.tick() + 30;
        live.runTicks(10);

        var encoded = MatchSnapshotCodec.encode(JsonOps.INSTANCE, live.core().snapshot());
        var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, encoded), Migrations.production())
                .getOrThrow();
        SimHarness restored = SimHarness.restore(decoded, state(live).templates());
        assertThat(restored.stateHash()).isEqualTo(live.stateHash());

        while (live.tick() < endTick) {
            live.step();
            restored.step();
            assertThat(restored.stateHash()).isEqualTo(live.stateHash());
        }
        assertThat(state(live).outcome().ended()).isTrue();
        assertThat(state(restored).outcome().ended()).isTrue();
        assertThat(state(restored).outcome().winners()).containsExactly(0);
    }

    @Test
    void legacyVictoryValuesDecodeAndReEncodeIdenticallyAcrossSaveJournalAndWire() {
        // PlayRules.CODEC: legacy single victories omit default victoryRules and keep exact string ids.
        for (Victory single : List.of(Victory.NONE, Victory.CONQUEST, Victory.CIVIC_CENTRE)) {
            PlayRules legacy = new PlayRules(single, false, true, false);
            JsonObject encoded = PlayRules.CODEC
                    .encodeStart(JsonOps.INSTANCE, legacy)
                    .getOrThrow()
                    .getAsJsonObject();
            assertThat(encoded.has("victoryRules")).isFalse();
            if (single.equals(Victory.NONE)) {
                assertThat(encoded.has("victory")).isFalse();
            } else {
                assertThat(encoded.get("victory").getAsString()).isEqualTo(single.id());
            }
            assertThat(PlayRules.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow())
                    .isEqualTo(legacy);
        }

        // Legacy golden journal replay pin: zero hash perturbation on existing matches.
        String resource = "/journals/canary" + JournalFiles.EXTENSION;
        JournalExport golden;
        try (InputStream in = VictoryModesTest.class.getResourceAsStream(resource)) {
            assertThat(in).isNotNull();
            golden = JournalFormat.decode(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ReplayRunner.ReplayReport report =
                ReplayRunner.check(golden.journal(), TemplateSet.builtin(), golden.liveHash());
        assertThat(report.ok()).as("canary golden replay: %s", report.message()).isTrue();

        // Legacy single-mode matches (NONE, CONQUEST, CIVIC_CENTRE) omit T11 snapshot keys and preserve save bytes &
        // hash.
        for (Victory single : List.of(Victory.NONE, Victory.CONQUEST, Victory.CIVIC_CENTRE)) {
            SimHarness legacyMatch = match(2, single, VictoryRules.DEFAULTS);
            spawnBuilding(legacyMatch, CENTRE, F0, 12, 12);
            spawnBuilding(legacyMatch, CENTRE, F1, 90, 90);
            legacyMatch.runTicks(5);
            long hash = legacyMatch.stateHash();
            JsonObject snapJson = MatchSnapshotCodec.encode(
                            JsonOps.INSTANCE, legacyMatch.core().snapshot())
                    .getAsJsonObject();
            JsonObject playJson = snapJson.getAsJsonObject("play");
            assertThat(playJson.has("victory")).isFalse();
            assertThat(playJson.has("heroes")).isFalse();
            JsonObject playRulesJson =
                    snapJson.getAsJsonObject("config").getAsJsonObject("rules").getAsJsonObject("play");
            assertThat(playRulesJson.has("victoryRules")).isFalse();
            if (single.equals(Victory.NONE)) {
                assertThat(playRulesJson.has("victory")).isFalse();
            } else {
                assertThat(playRulesJson.get("victory").getAsString()).isEqualTo(single.id());
            }
            var decoded = MatchSnapshotCodec.decode(new Dynamic<>(JsonOps.INSTANCE, snapJson), Migrations.production())
                    .getOrThrow();
            assertThat(CanonicalJson.write(MatchSnapshotCodec.encode(JsonOps.INSTANCE, decoded)))
                    .isEqualTo(CanonicalJson.write(snapJson));
            SimHarness restored = SimHarness.restore(decoded, TemplateSet.builtin());
            assertThat(restored.stateHash()).isEqualTo(hash);
        }

        // Longest joined RuleChange ids round-trip through RuleChange wire and journal/replay.
        String allImplemented = "conquest+civic_centre+wonder+regicide";
        String allWithRelics = "conquest+civic_centre+wonder+regicide+relics";
        for (String id : List.of(allImplemented, allWithRelics)) {
            RuleChange rc = new RuleChange("victory", id);
            byte[] wire = WireCodec.encode(CommandKinds.DEFAULT.wireCodec(), rc);
            assertThat(WireCodec.decode(CommandKinds.DEFAULT.wireCodec(), wire)).isEqualTo(rc);
            assertThat(Victory.of(id).id()).isEqualTo(id);
        }
        SimHarness journaled = match(2, Victory.CONQUEST, VictoryRules.DEFAULTS);
        spawnBuilding(journaled, CENTRE, F0, 12, 12);
        spawnBuilding(journaled, CENTRE, F1, 90, 90);
        journaled.submit(PlayerSlot.ADMIN, new RuleChange("victory", allImplemented));
        journaled.step();
        assertThat(journaled.results().getLast().outcome()).isEqualTo(CommandOutcome.ACCEPTED);
        assertThat(state(journaled).config().rules().play().victory().id()).isEqualTo(allImplemented);
        byte[] journalBytes = JournalFormat.encode(
                new JournalExport(journaled.core().journal(), journaled.tick(), journaled.stateHash()));
        var parsedJournal = JournalFormat.decode(journalBytes);
        assertThat(ReplayDriver.replay(parsedJournal.journal().segment(0), TemplateSet.builtin())
                        .finalHash())
                .isEqualTo(journaled.stateHash());

        // Wire: Victory codes CONQUEST=0, CIVIC_CENTRE=1, NONE=2, WONDER=3, REGICIDE=4, RELICS=5.
        assertThat(Victory.CONQUEST.wireCode()).isEqualTo(0);
        assertThat(Victory.CIVIC_CENTRE.wireCode()).isEqualTo(1);
        assertThat(Victory.NONE.wireCode()).isEqualTo(2);
        assertThat(Victory.WONDER.wireCode()).isEqualTo(3);
        assertThat(Victory.REGICIDE.wireCode()).isEqualTo(4);
        assertThat(Victory.RELICS.wireCode()).isEqualTo(5);

        assertThat(Victory.Flag.CONQUEST.code()).isEqualTo(0);
        assertThat(Victory.Flag.CIVIC_CENTRE.code()).isEqualTo(1);
        assertThat(Victory.NONE_CODE).isEqualTo(2);
        assertThat(Victory.Flag.WONDER.code()).isEqualTo(3);
        assertThat(Victory.Flag.REGICIDE.code()).isEqualTo(4);
        assertThat(Victory.Flag.RELICS.code()).isEqualTo(5);

        SkirmishSetup base = SkirmishSetup.DEFAULTS;
        for (Victory single : List.of(
                Victory.CONQUEST,
                Victory.CIVIC_CENTRE,
                Victory.NONE,
                Victory.WONDER,
                Victory.REGICIDE,
                Victory.RELICS)) {
            FullSetup fs = new FullSetup(
                    base,
                    FullSetup.MapKind.AUTHORED,
                    256,
                    1L,
                    2,
                    single,
                    List.of(0, 1),
                    List.of(new FullSetup.AiChoice(SkirmishSetup.Level.NORMAL, java.util.Optional.empty())));
            byte[] wire = WireCodec.encode(FullSetup.WIRE, fs);
            assertThat(wire[13] & 0xFF).isEqualTo(single.wireCode());
            assertThat(WireCodec.decode(FullSetup.WIRE, wire)).isEqualTo(fs);
        }

        // VictoryRules JSON validation.
        JsonObject good = JsonParser.parseString(
                        "{\"wonderHoldTicks\":12000,\"relicHoldTicks\":12000,\"relicCount\":5}")
                .getAsJsonObject();
        assertThat(VictoryRules.fromJson(good)).isEqualTo(VictoryRules.DEFAULTS);
        assertThatThrownBy(() -> VictoryRules.fromJson(
                        JsonParser.parseString("{\"wonderHoldTicks\":0,\"relicHoldTicks\":12000,\"relicCount\":5}")
                                .getAsJsonObject()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VictoryRules.fromJson(JsonParser.parseString(
                                "{\"wonderHoldTicks\":12000,\"relicHoldTicks\":12000,\"relicCount\":5,\"extra\":1}")
                        .getAsJsonObject()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MatchConfig.CODEC
                        .encodeStart(
                                JsonOps.INSTANCE,
                                new MatchConfig(
                                        new MatchId(1),
                                        7L,
                                        new MatchBounds(128, 128, 0, 31, 0),
                                        2,
                                        MatchRules.DEFAULTS.withPlay(
                                                new PlayRules(Victory.CONQUEST, false, false, false))))
                        .getOrThrow()
                        .toString())
                .doesNotContain("victoryRules");
    }
}
