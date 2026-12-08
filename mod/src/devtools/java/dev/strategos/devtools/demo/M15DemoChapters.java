package dev.strategos.devtools.demo;

import dev.strategos.core.client.look.PaletteMode;
import dev.strategos.core.content.ScenarioScript.State;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.Move;
import dev.strategos.core.protocol.ScenarioObjectivesView.ObjectiveView;
import dev.strategos.core.protocol.Train;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.Scenarios;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import org.jspecify.annotations.Nullable;

final class M15DemoChapters {
    static final DemoChapter SCENARIO =
            new Chapter("m15_scenario", "Scenario objectives and triggers", false, M15DemoChapters::scenario);
    static final DemoChapter OBSERVER_FOG =
            new Chapter("m15_observer_fog", "Terrain secrecy and observers", true, M15DemoChapters::observerFog);
    static final DemoChapter ACCESSIBILITY =
            new Chapter("m15_accessibility", "Palettes and HUD scale", false, M15DemoChapters::accessibility);

    private M15DemoChapters() {}

    private record Chapter(String id, String title, boolean fogged, Consumer<DemoScript> steps) implements DemoChapter {
        @Override
        public List<String> groups() {
            return List.of("m15");
        }

        @Override
        public void script(DemoScript script) {
            steps.accept(script);
        }
    }

    private static void scenario(DemoScript script) {
        script.run(Stage::match)
                .run(st -> {
                    var server = st.level().getServer();
                    var scenario = Scenarios.load(
                            server, ResourceLocation.fromNamespaceAndPath("strategos", "sample_campaign_01"));
                    Scenarios.apply(
                            server,
                            st.rt(),
                            scenario,
                            List.of(
                                    new StartSlot((int) st.x(-14), 0, (int) st.z(-5), 270),
                                    new StartSlot((int) st.x(26), 0, (int) st.z(5), 90)),
                            st.q().templates());
                })
                .look(-12, 0, 48)
                .until(
                        "settlement complete and reinforcement active",
                        10,
                        st -> objectiveStates(st).equals(List.of(State.COMPLETED, State.ACTIVE)))
                .say("The settlement trigger unlocks Reinforcement")
                .pause(4)
                .say("Train a worker to complete the scenario")
                .run(st -> st.order(
                        0,
                        new Train(st.buildings(0, Ids.CIVIC_CENTRE).getFirst().handle(), Ids.WORKER)))
                .until(
                        "both objectives complete",
                        40,
                        st -> st.rt().lifecycle() == MatchLifecycle.ENDED
                                && objectiveStates(st).equals(List.of(State.COMPLETED, State.COMPLETED)))
                .say("The second objective completes and ends the match")
                .pause(4);
    }

    private static List<State> objectiveStates(Stage stage) {
        return stage.q().scenarioObjectives(0, false).stream()
                .map(ObjectiveView::state)
                .toList();
    }

    private static void observerFog(DemoScript script) {
        script.run(st -> {
                    st.fogMatch();
                    st.building(Ids.CIVIC_CENTRE, 0, -30, 0);
                    st.units(Ids.HORSEMAN, 0, -24, 0, 1, 0);
                    st.building(Ids.CIVIC_CENTRE, 1, 34, 15);
                })
                .look(0, 0, 85)
                .until(
                        "both settlements",
                        10,
                        st -> !st.buildings(1, Ids.CIVIC_CENTRE).isEmpty() && st.handles(0, Ids.HORSEMAN).length == 1)
                .say("Player view: the eastern terrain is unexplored")
                .pause(4)
                .run(st -> observe(st, ObserverScope.ofFaction(new FactionSlot(0))))
                .say("Faction observer: the same fog with no commands")
                .pause(4)
                .run(st -> st.fill(1, 0, -11, 9, 2, -10, Blocks.STONE_BRICKS.defaultBlockState()))
                .say("A wall is built in fog and stays hidden")
                .pause(4)
                .run(st -> st.order(0, Move.replace(UnitSet.of(st.handles(0, Ids.HORSEMAN)), st.at(1, -5))))
                .until("the scout reaches the wall", 20, st -> st.near(st.handles(0, Ids.HORSEMAN), 1, -5, 3) == 1)
                .say("The scout reveals the wall to the faction observer")
                .pause(4)
                .run(st -> st.block(30, 1, -12, Blocks.DIAMOND_BLOCK.defaultBlockState()))
                .until("the eastern marker is still hidden", 5, easternMarker(false))
                .run(st -> observe(st, ObserverScope.ALL))
                .until("the eastern marker appears with the camera stationary", 5, easternMarker(true))
                .say("Full observer: the enemy settlement is visible")
                .pause(5);
    }

    private static Predicate<Stage> easternMarker(boolean visible) {
        return new Predicate<>() {
            private @Nullable CompletableFuture<Boolean> pending;

            @Override
            public boolean test(Stage stage) {
                var result = pending;
                if (result != null && !result.isDone()) return false;
                if (result != null && result.join()) return true;
                var pos = stage.centre().offset(30, 1, -12);
                var client = Minecraft.getInstance();
                pending = client.submit(() -> {
                    var level = client.level;
                    return level != null
                            && level.hasChunkAt(pos)
                            && level.getBlockState(pos).is(Blocks.DIAMOND_BLOCK) == visible;
                });
                return false;
            }
        };
    }

    private static void observe(Stage stage, ObserverScope scope) {
        var host = StrategosServer.get();
        var player = stage.player();
        host.matches().join(stage.rt(), player.getUUID(), PlayerSlot.ADMIN, scope);
        host.net().joined(stage.rt(), player, PlayerSlot.ADMIN);
    }

    private static void accessibility(DemoScript script) {
        script.run(Stage::match)
                .run(st -> {
                    st.building(Ids.CIVIC_CENTRE, 0, -12, 0);
                    st.units(Ids.WORKER, 0, -10, 8, 4, 1.5);
                    st.building(Ids.CIVIC_CENTRE, 1, 12, 0);
                    st.units(Ids.INFANTRY, 1, 10, 8, 4, 1.5);
                })
                .look(0, 0, 50)
                .until(
                        "both factions are visible",
                        10,
                        st -> st.handles(0, Ids.WORKER).length == 4 && st.handles(1, Ids.INFANTRY).length == 4)
                .hudStyle(PaletteMode.DEFAULT, 1.0)
                .say("Default faction colours and HUD size")
                .pause(4)
                .hudStyle(PaletteMode.DEUTERANOPIA, 1.25)
                .say("Deuteranopia palette and a 125% HUD")
                .pause(4)
                .hudStyle(PaletteMode.HIGH_CONTRAST, 1.5)
                .say("High contrast palette and a 150% HUD")
                .pause(4);
    }
}
