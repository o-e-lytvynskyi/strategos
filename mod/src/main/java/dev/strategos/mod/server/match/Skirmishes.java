package dev.strategos.mod.server.match;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.world.ArenaPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Skirmishes. A player's (MATCH-02, spec §2.11): a match on the chosen map in the arena's next slot, under the
 * setup's rules; once imported it is set up as the map's scenario, slot 0 the player, slot 1 the computer, and the
 * player is seated in slot 0 as its commander. One to watch (QA-11.5): every slot played by the computer, its observer
 * seated in the admin's slot. Server thread only.
 */
public final class Skirmishes {
    /** Where a skirmish's match goes: the arena's next slot in a game, a test's own space in a GameTest. */
    public interface Placer {
        MatchRuntime place(ResourceLocation map, MatchOptions options);
    }

    /** A match waiting for its import; {@code setup} is null for one to watch. */
    private record Pending(
            MatchRuntime match,
            UUID player,
            ResourceLocation scenario,
            @Nullable SkirmishSetup setup,
            ObserverScope observerScope) {}

    private static final Logger LOG = LoggerFactory.getLogger(Skirmishes.class);

    private final List<Pending> pending = new ArrayList<>();

    /** Once {@code match} runs, it plays {@code scenario} bot against bot, {@code observer} watching. */
    public void observe(MatchRuntime match, UUID observer, ResourceLocation scenario) {
        observe(match, observer, scenario, ObserverScope.ALL);
    }

    public void observe(MatchRuntime match, UUID observer, ResourceLocation scenario, ObserverScope scope) {
        pending.add(new Pending(match, observer, scenario, null, scope));
    }

    /** {@code player}'s skirmish in the arena's next slot. */
    public MatchRuntime start(StrategosServer server, SkirmishSetup setup, ServerPlayer player) {
        if (server.fullSkirmishes().pending()) {
            throw new MatchRefusedException("a skirmish is already being prepared");
        }
        server.lobby().requireSoloStartAllowed();
        if (server.tutorials().pending(player.getUUID())) throw new MatchRefusedException("a tutorial is preparing");
        return start(
                server,
                setup,
                player.getUUID(),
                (map, options) -> server.matches().createInArena(map, options));
    }

    /**
     * {@code player}'s skirmish, its match made by {@code placer}: refused when the player already sits in a match, or
     * the map is no package or has no scenario. The match imports first; the setup follows in {@link #tick}.
     */
    public MatchRuntime start(StrategosServer server, SkirmishSetup setup, UUID player, Placer placer) {
        // a skirmish still importing seats nobody yet: its player counts as playing it
        if (server.matches().occupiesMatchStart(player)
                || pending.stream().anyMatch(p -> p.player().equals(player))) {
            throw new MatchRefusedException("you already play a match");
        }
        ResourceLocation map = ResourceLocation.tryParse(setup.map());
        if (map == null || !MapPackageLoader.list(server.server()).contains(map)) {
            throw new MatchRefusedException("no map " + setup.map());
        }
        ResourceLocation scenario = scenarioFor(server, map);
        if (scenario == null) {
            throw new MatchRefusedException("no scenario is made for " + map);
        }
        MatchOptions base = MatchOptions.generated(ArenaPolicy.FLOOR_Y);
        MatchOptions options = base.withPlay(play(setup))
                .withCivs(civs(setup, base.factions(), server.templates().set()));
        MatchRuntime rt = placer.place(map, options);
        pending.add(new Pending(rt, player, scenario, setup, ObserverScope.ALL));
        LOG.info("Skirmish {} on {} for {}: {}", rt.id(), map, player, setup);
        return rt;
    }

    /** The first scenario made for {@code map}, in the data packs' order; null for none. */
    public static @Nullable ResourceLocation scenarioFor(StrategosServer server, ResourceLocation map) {
        for (ResourceLocation id : Scenarios.list(server.server())) {
            if (id.equals(TutorialScenarios.SCENARIO_ID)) continue;
            if (Scenarios.load(server.server(), id).map().equals(map.toString())) {
                return id;
            }
        }
        return null;
    }

    /**
     * Each of {@code factions}' civilisation as {@code setup} chooses it; empty when they all play the default. Refused
     * when the setup lists neither one civilisation nor one per faction, or names one {@code templates} lacks.
     */
    static List<CivId> civs(SkirmishSetup setup, int factions, TemplateSet templates) {
        int listed = setup.civs().size();
        if (listed > 1 && listed != factions) {
            throw new MatchRefusedException("a skirmish of " + factions + " slots has " + listed + " civilisations");
        }
        List<CivId> chosen = new ArrayList<>();
        for (int k = 0; k < factions; k++) {
            CivId civ = setup.civ(k);
            if (templates.civ(civ) == null) {
                throw new MatchRefusedException("no civilisation " + civ.value());
            }
            chosen.add(civ);
        }
        return chosen.stream().allMatch(CivId.DEFAULT::equals) ? List.of() : chosen;
    }

    /** The computer's strategy profile for a slot playing {@code civ}: the civilisation's own. */
    static String profile(TemplateSet templates, CivId civ) {
        CivDef def = templates.civ(civ);
        return def == null ? CivDef.DEFAULT_AI_PROFILE : def.aiProfile();
    }

    /** Conquest under the setup's visibility (MATCH-07) and day and night (MATCH-16); the computer does not see through fog. */
    static PlayRules play(SkirmishSetup setup) {
        return new PlayRules(
                PlayRules.Victory.CONQUEST,
                setup.visibility() == SkirmishSetup.Visibility.REVEALED,
                setup.visibility() == SkirmishSetup.Visibility.EXPLORED,
                false,
                setup.dayNight());
    }

    /** Each server tick, before the matches step: those imported are set up. */
    public void tick(StrategosServer server) {
        pending.removeIf(p -> {
            MatchLifecycle life = p.match().lifecycle();
            if (life == MatchLifecycle.FAULTED || life == MatchLifecycle.DISPOSED || life == MatchLifecycle.ENDED) {
                return true;
            }
            MatchCore core = p.match().core();
            if (life != MatchLifecycle.RUNNING || core == null) {
                preparing(server, p);
                return false;
            }
            try {
                if (p.setup() == null) {
                    watch(server, p, core);
                } else {
                    play(server, p, p.setup(), core);
                }
            } catch (
                    RuntimeException
                            e) { // a scenario that does not apply leaves the match as made, not the server down
                LOG.warn("Skirmish of match {} not set up: {}", p.match().id(), e.toString());
            }
            return true;
        });
    }

    /** A player's skirmish still importing: its progress on the player's action bar, twice a second. */
    private static void preparing(StrategosServer server, Pending p) {
        MapImporter importer = p.match().importer();
        ServerPlayer player = server.server().getPlayerList().getPlayer(p.player());
        if (p.setup() == null
                || importer == null
                || player == null
                || server.server().getTickCount() % 10 != 0) {
            return;
        }
        int percent = (int) Math.floor(100 * importer.progress());
        player.displayClientMessage(Component.translatable("strategos.skirmish.preparing", percent), true);
    }

    private static void watch(StrategosServer server, Pending p, MatchCore core) {
        Scenario scenario = Scenarios.load(server.server(), p.scenario());
        List<Scenario.Slot> computers = new ArrayList<>();
        // a human slot is played by the battle bot when the scenario's computer slot is one (the battle scenarios),
        // else by first_loop
        String human = scenario.slots().stream().anyMatch(sl -> sl.player().equals(ScenarioSetup.AI + "battle"))
                ? ScenarioSetup.AI + "battle"
                : ScenarioSetup.AI + "first_loop";
        for (Scenario.Slot slot : scenario.slots()) {
            String player = slot.player().startsWith(ScenarioSetup.AI) ? slot.player() : human;
            computers.add(slot.with(player, slot.resources()));
        }
        apply(server, p.match(), new Scenario(scenario.map(), scenario.victory(), computers, scenario.script()), core);
        seat(server, p.match(), p.player(), PlayerSlot.ADMIN, p.observerScope());
    }

    /**
     * The player's skirmish: the scenario with each slot's resources scaled, the computer's slots playing {@code
     * ai:<profile>} (the civilisation's, {@code skirmish} for the default) at the setup's level (AI-05: the script resolved for it is what {@code SetAi} carries, so the journal
     * replays it), the population cap, then the player in slot 0.
     */
    private static void play(StrategosServer server, Pending p, SkirmishSetup setup, MatchCore core) {
        Scenario scenario = Scenarios.load(server.server(), p.scenario());
        List<Scenario.Slot> slots = new ArrayList<>();
        TemplateSet templates = core.queries().templates();
        List<CivId> civs = core.queries().config().civs();
        for (int k = 0; k < scenario.slots().size(); k++) {
            Scenario.Slot slot = scenario.slots().get(k);
            CivId civ = k < civs.size() ? civs.get(k) : CivId.DEFAULT;
            String player = slot.player().startsWith(ScenarioSetup.AI)
                    ? ScenarioSetup.AI + profile(templates, civ)
                    : slot.player();
            slots.add(slot.with(player, slot.resources()));
        }
        String skirmish = Objects.requireNonNull(
                Scenarios.script(server.server(), Levels.PROFILE), "the skirmish computer player's ai/skirmish.json");
        String level = setup.level().name().toLowerCase(Locale.ROOT);
        apply(
                server,
                p.match(),
                new Scenario(scenario.map(), scenario.victory(), slots, scenario.script()),
                core,
                profile -> profile.equals(Levels.PROFILE)
                        ? Levels.resolve(skirmish, level)
                        : Scenarios.script(server.server(), profile),
                setup::startResources);
        p.match().submit(PlayerSlot.ADMIN, new RuleChange("populationMax", String.valueOf(setup.populationCap())));
        seat(server, p.match(), p.player(), new PlayerSlot(0), ObserverScope.ALL);
    }

    private static void apply(StrategosServer server, MatchRuntime rt, Scenario scenario, MatchCore core) {
        apply(server, rt, scenario, core, profile -> Scenarios.script(server.server(), profile));
    }

    private static void apply(
            StrategosServer server,
            MatchRuntime rt,
            Scenario scenario,
            MatchCore core,
            Function<String, @Nullable String> scripts) {
        apply(server, rt, scenario, core, scripts, r -> r);
    }

    private static void apply(
            StrategosServer server,
            MatchRuntime rt,
            Scenario scenario,
            MatchCore core,
            Function<String, @Nullable String> scripts,
            UnaryOperator<Map<String, Long>> scale) {
        ResourceLocation map = rt.map();
        MapManifest manifest =
                map == null ? null : MapPackageLoader.load(server.server(), map).manifest();
        Scenarios.apply(
                rt,
                scenario,
                manifest == null ? List.of() : manifest.startSlots(),
                core.queries().templates(),
                scripts,
                scale);
        if (manifest != null) {
            Scenarios.herds(rt, scenario, manifest.herds(), core.queries().templates());
        }
    }

    private static void seat(
            StrategosServer server, MatchRuntime rt, UUID player, PlayerSlot slot, ObserverScope scope) {
        ServerPlayer online = server.server().getPlayerList().getPlayer(player);
        if (online != null) {
            server.matches().join(rt, player, slot, scope);
            server.commanders().enter(online, rt);
            server.net().joined(rt, online, slot);
        }
    }
}
