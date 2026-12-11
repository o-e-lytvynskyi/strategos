package dev.strategos.mod.server.match;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.PlayRules;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.command.ScenarioSetup;
import dev.strategos.core.sim.map.StartSites;
import dev.strategos.core.sim.nav.SurfacePage;
import dev.strategos.core.sim.nav.VoxelSlice;
import dev.strategos.core.sim.space.ChunkMask;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.area.AreaShape;
import dev.strategos.mod.server.area.AreaState;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.world.ArenaPolicy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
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

    /** A match waiting for its import/prewarm; {@code setup} is null for one to watch. */
    private record Pending(
            MatchRuntime match,
            UUID player,
            ResourceLocation scenario,
            @Nullable SkirmishSetup setup,
            @Nullable List<StartSlot> startsOverride,
            ObserverScope observerScope) {}

    private static final Logger LOG = LoggerFactory.getLogger(Skirmishes.class);

    private final List<Pending> pending = new ArrayList<>();

    /** Once {@code match} runs, it plays {@code scenario} bot against bot, {@code observer} watching. */
    public void observe(MatchRuntime match, UUID observer, ResourceLocation scenario) {
        observe(match, observer, scenario, ObserverScope.ALL);
    }

    public void observe(MatchRuntime match, UUID observer, ResourceLocation scenario, ObserverScope scope) {
        pending.add(new Pending(match, observer, scenario, null, null, scope));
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
     * {@code player}'s skirmish on a {@link AreaState#READY} open-world area (MAP-06, M13 §2.7): uses the map
     * package's rules and roster without importing its tiles, places slot 0 at the commander's position inside the
     * area and AI slots from the manifest or spread across the mask.
     */
    public MatchRuntime startOnArea(StrategosServer server, SkirmishSetup setup, AreaRecord area, ServerPlayer player) {
        server.lobby().requireSoloStartAllowed();
        if (area.state() != AreaState.READY) {
            throw new MatchRefusedException("area '" + area.name() + "' is " + area.state() + ", not READY");
        }
        UUID playerId = player.getUUID();
        if (server.matches().occupiesMatchStart(playerId)
                || pending.stream().anyMatch(p -> p.player().equals(playerId))) {
            throw new MatchRefusedException("you already play a match");
        }
        ResourceLocation map = ResourceLocation.tryParse(setup.map());
        if (map == null || !MapPackageLoader.list(server.server()).contains(map)) {
            throw new MatchRefusedException("no map " + setup.map());
        }
        ResourceLocation scenarioId = scenarioFor(server, map);
        if (scenarioId == null) {
            throw new MatchRefusedException("no scenario is made for " + map);
        }
        ServerLevel level = server.server().getLevel(area.level());
        if (level == null) {
            throw new MatchRefusedException("area '" + area.name() + "' level is not loaded");
        }
        Scenario scenario = Scenarios.load(server.server(), scenarioId);
        MapManifest manifest = MapPackageLoader.manifest(server.server(), map);
        MatchOptions base = MatchOptions.generated(player.getY());
        MatchOptions options = base.withPlay(play(setup))
                .withCivs(civs(setup, base.factions(), server.templates().set()))
                .withMap(map, player.getY());
        int minY = level.getMinBuildHeight();
        // every step that can throw comes before the match is created: nothing to roll back
        StartSites.Scanned scanned = areaScan(server, area, minY);
        ChunkMask mask = area.shape().mask();
        AreaStarts placed = areaStartsChecked(
                area.shape(),
                manifest.startSlots(),
                scenario.slots().size(),
                player.getX(),
                player.getY(),
                player.getZ(),
                minY,
                level.getMaxBuildHeight() - 1,
                areaFloors(server, area, minY),
                scanned.ground((x, z) -> mask.contains(x >> 4, z >> 4)),
                scanned.resources());
        List<StartSlot> starts = placed.starts();
        if (!placed.unqualified().isEmpty()) {
            LOG.warn(
                    "Area '{}': no start with wood and stone in reach for AI slots {}; the AI may not build",
                    area.name(),
                    placed.unqualified());
            player.sendSystemMessage(Component.translatable("strategos.skirmish.area.no_start_resources"));
        }
        MatchRuntime rt = server.matches().create(level, area, options);
        pending.add(new Pending(rt, playerId, scenarioId, setup, starts, ObserverScope.ALL));
        LOG.info("Open-world skirmish {} on area '{}' with {} for {}: {}", rt.id(), area.name(), map, playerId, setup);
        return rt;
    }

    /** Smallest distance between two start sites, in blocks: a manifest start closer to an earlier one is dropped. */
    public static final int MIN_START_DISTANCE = 64;

    /** The absolute Y a unit stands at in the area-local column {@code (x, z)}, or empty when the area has no floor there. */
    @FunctionalInterface
    public interface Floors {
        OptionalInt floorY(int x, int z, int referenceY);
    }

    /**
     * The area's captured surface as {@link Floors}: the stored page's standable floor at the column nearest to {@code
     * referenceY} (columns without a surface fall back to the nearest column of the page that has one). Each page is
     * rebuilt once per lookup object.
     */
    static Floors areaFloors(StrategosServer server, AreaRecord area, int minY) {
        Map<Integer, @Nullable TerrainPage> pages = new HashMap<>();
        int chunksX = area.shape().chunksX();
        return (x, z, referenceY) -> {
            int pageIndex = (z >> 4) * chunksX + (x >> 4);
            TerrainPage page =
                    pages.computeIfAbsent(pageIndex, i -> server.areas().capturedPage(area.id(), i));
            return page == null ? OptionalInt.empty() : floorAt(page, x & 15, z & 15, minY, referenceY);
        };
    }

    /**
     * The area's captured pages read once for {@link StartSites} (AI-16): each page's slice is decoded once and dropped
     * after its columns' floors and land and its wood and stone nodes are taken. 2,048 x 2,048 blocks take about 2.7 s,
     * 1,024 x 1,024 about 0.6 s (StartSitesScaleTest), on the server thread, as the match's own import.
     */
    static StartSites.Scanned areaScan(StrategosServer server, AreaRecord area, int minY) {
        return StartSites.scan(
                area.shape().chunksX(),
                area.shape().chunksZ(),
                minY,
                i -> server.areas().capturedSlice(area.id(), i));
    }

    /** The floor in page column {@code (x, z)}, or in the nearest column with one, whose Y is nearest {@code refY}. */
    static OptionalInt floorAt(TerrainPage terrain, int x, int z, int minY, int refY) {
        SurfacePage page = terrain.page();
        for (int radius = 0; radius < VoxelSlice.SIDE; radius++) {
            int best = Integer.MIN_VALUE;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int cx = x + dx;
                    int cz = z + dz;
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius
                            || cx < 0
                            || cz < 0
                            || cx >= VoxelSlice.SIDE
                            || cz >= VoxelSlice.SIDE) {
                        continue;
                    }
                    int column = SurfacePage.column(cx, cz);
                    for (int layer = 0; layer < page.count(column); layer++) {
                        int y = minY + (page.absFloor(column, layer) >> 4);
                        if (best == Integer.MIN_VALUE || Math.abs(y - refY) < Math.abs(best - refY)) {
                            best = y;
                        }
                    }
                }
            }
            if (best != Integer.MIN_VALUE) {
                return OptionalInt.of(best);
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Computes deterministic start sites inside {@code shape} for {@code slotCount} slots (area-local X and Z, absolute
     * Y): slot 0 at the commander's position (clamped inside the mask if outside) at the commander's Y; the AI slots
     * from {@code manifestStarts} (map-relative X and Z; the map sits at the area's origin, so they are area-local)
     * when one is inside the mask and at least {@link #MIN_START_DISTANCE} blocks from every earlier start, slot 0
     * included, otherwise at mask chunk centres farthest apart (ties broken by ascending chunk index). Each AI start's
     * Y is the area's captured floor at its column nearest the commander's Y ({@code floors}), the commander's Y where
     * the area has none.
     */
    public static List<StartSlot> areaStarts(
            AreaShape shape,
            List<StartSlot> manifestStarts,
            int slotCount,
            double playerX,
            double playerY,
            double playerZ,
            int minY,
            int maxY,
            Floors floors) {
        return areaStarts(
                shape, manifestStarts, slotCount, playerX, playerY, playerZ, minY, maxY, floors, null, List.of());
    }

    /**
     * As above; with a {@code ground} (AI-16, M13 T15) the AI slots no manifest start serves go to {@link
     * StartSites}: the flattest reachable window of the mask with wood and stone ({@code resources}) in reach, 160
     * blocks from every other start. Where it finds none, the chunks farthest apart.
     */
    public static List<StartSlot> areaStarts(
            AreaShape shape,
            List<StartSlot> manifestStarts,
            int slotCount,
            double playerX,
            double playerY,
            double playerZ,
            int minY,
            int maxY,
            Floors floors,
            StartSites.@Nullable Ground ground,
            List<StartSites.Resource> resources) {
        return areaStartsChecked(
                        shape,
                        manifestStarts,
                        slotCount,
                        playerX,
                        playerY,
                        playerZ,
                        minY,
                        maxY,
                        floors,
                        ground,
                        resources)
                .starts();
    }

    /**
     * The starts of {@link #areaStarts} and the AI slots whose start is not known to have wood and stone in reach
     * ({@link AreaStarts}): the commander is told, the match still starts.
     *
     * @param starts one start per slot
     * @param unqualified the AI slot indexes whose start has no wood and stone in reach: one {@link StartSites} reports
     *     unqualified, or a farthest-chunk fallback (a manifest start is the map author's choice and is trusted)
     */
    public record AreaStarts(List<StartSlot> starts, List<Integer> unqualified) {}

    /** As the 11-argument {@link #areaStarts}, with the unqualified AI slots. */
    public static AreaStarts areaStartsChecked(
            AreaShape shape,
            List<StartSlot> manifestStarts,
            int slotCount,
            double playerX,
            double playerY,
            double playerZ,
            int minY,
            int maxY,
            Floors floors,
            StartSites.@Nullable Ground ground,
            List<StartSites.Resource> resources) {
        List<Integer> unqualified = new ArrayList<>();
        ChunkMask mask = shape.mask();
        int ox = shape.minBlockX();
        int oz = shape.minBlockZ();
        int y = Math.max(minY, Math.min(maxY, (int) Math.floor(playerY)));
        List<StartSlot> starts = new ArrayList<>(slotCount);
        if (slotCount <= 0) {
            return new AreaStarts(starts, unqualified);
        }
        double lx = playerX - ox;
        double lz = playerZ - oz;
        if (!mask.containsBlock(lx, lz)) {
            Vec2d clamped = mask.clamp(new Vec2d(lx, lz), 8.0);
            lx = clamped.x();
            lz = clamped.z();
        }
        starts.add(new StartSlot((int) Math.floor(lx), y, (int) Math.floor(lz), ScenarioSetup.KIT_YAW));

        // The manifest's starts first, in slot order, each kept when inside the mask and MIN_START_DISTANCE from the
        // ones before it: the generated starts of the other slots keep their distance from all of them, those of later
        // slots too.
        StartSlot[] bySlot = new StartSlot[slotCount];
        bySlot[0] = starts.get(0);
        List<StartSlot> served = new ArrayList<>(starts);
        for (int k = 1; k < slotCount && k < manifestStarts.size(); k++) {
            StartSlot ms = manifestStarts.get(k);
            if (mask.containsBlock(ms.x(), ms.z()) && farFromAll(served, ms.x(), ms.z())) {
                bySlot[k] =
                        new StartSlot(ms.x(), floors.floorY(ms.x(), ms.z(), y).orElse(y), ms.z(), ms.yaw());
                served.add(bySlot[k]);
            }
        }
        StartSites.Picked sited = null; // StartSites' picks for the slots no manifest start serves, found once
        int nextPick = served.size(); // the picks follow the served starts
        List<StartSlot> placed = new ArrayList<>(served);
        int chunksX = mask.chunksX();
        int chunksZ = mask.chunksZ();
        for (int k = 1; k < slotCount; k++) {
            if (bySlot[k] != null) {
                continue;
            }
            if (ground != null) {
                if (sited == null) {
                    sited = StartSites.pickQualified(ground, resources, served, slotCount, 90f);
                }
                if (sited.starts().size() > nextPick) {
                    if (!sited.qualified().get(nextPick)) {
                        unqualified.add(k);
                    }
                    bySlot[k] = sited.starts().get(nextPick++);
                    placed.add(bySlot[k]);
                    continue;
                }
                unqualified.add(k);
            }
            int bestCx = -1;
            int bestCz = -1;
            long bestMinDistSq = -1;
            for (int cx = 0; cx < chunksX; cx++) {
                for (int cz = 0; cz < chunksZ; cz++) {
                    if (!mask.contains(cx, cz)) {
                        continue;
                    }
                    int sx = cx * ChunkMask.CHUNK + ChunkMask.CHUNK / 2;
                    int sz = cz * ChunkMask.CHUNK + ChunkMask.CHUNK / 2;
                    long minDistSq = Long.MAX_VALUE;
                    for (StartSlot existing : placed) {
                        long dx = (long) sx - existing.x();
                        long dz = (long) sz - existing.z();
                        long d = dx * dx + dz * dz;
                        if (d < minDistSq) {
                            minDistSq = d;
                        }
                    }
                    if (minDistSq > bestMinDistSq) {
                        bestMinDistSq = minDistSq;
                        bestCx = cx;
                        bestCz = cz;
                    }
                }
            }
            int aiX = bestCx * ChunkMask.CHUNK + ChunkMask.CHUNK / 2;
            int aiZ = bestCz * ChunkMask.CHUNK + ChunkMask.CHUNK / 2;
            bySlot[k] = new StartSlot(aiX, floors.floorY(aiX, aiZ, y).orElse(y), aiZ, 90f);
            placed.add(bySlot[k]);
        }
        starts.clear();
        starts.addAll(Arrays.asList(bySlot));
        return new AreaStarts(starts, unqualified);
    }

    private static boolean farFromAll(List<StartSlot> starts, int x, int z) {
        long min = (long) MIN_START_DISTANCE * MIN_START_DISTANCE;
        for (StartSlot s : starts) {
            long dx = (long) x - s.x();
            long dz = (long) z - s.z();
            if (dx * dx + dz * dz < min) {
                return false;
            }
        }
        return true;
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
        if (map == null || !MapPackageLoader.listArena(server.server()).contains(map)) {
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
        pending.add(new Pending(rt, player, scenario, setup, null, ObserverScope.ALL));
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

    /** Conquest under the setup's visibility (MATCH-07), day and night (MATCH-16), commander hero (CMB-14) and shared vision (MATCH-11); the computer does not see through fog. */
    static PlayRules play(SkirmishSetup setup) {
        return new PlayRules(
                        Victory.CONQUEST,
                        setup.visibility() == SkirmishSetup.Visibility.REVEALED,
                        setup.visibility() == SkirmishSetup.Visibility.EXPLORED,
                        false,
                        setup.dayNight(),
                        setup.commanderHero())
                .withTechVision(setup.techVision());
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

    /**
     * The scenario's first {@code factions} slots: a map of four starts (the lake) watched in a match of two seats plays
     * its first two, as a full setup of two players does, instead of setting up factions the match does not have.
     */
    static Scenario fitted(Scenario scenario, int factions) {
        if (scenario.slots().size() <= factions) {
            return scenario;
        }
        return new Scenario(
                scenario.map(),
                scenario.victory(),
                List.copyOf(scenario.slots().subList(0, factions)),
                scenario.script());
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
        apply(
                server,
                p.match(),
                fitted(
                        new Scenario(scenario.map(), scenario.victory(), computers, scenario.script()),
                        core.queries().config().factions()),
                core,
                p.startsOverride());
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
                p.startsOverride(),
                profile -> profile.equals(Levels.PROFILE)
                        ? Levels.resolve(skirmish, level)
                        : Scenarios.script(server.server(), profile),
                setup::startResources);
        if (setup.commanderHero() || Victory.of(scenario.victory()).hasRegicide()) {
            ResourceLocation map = p.match().map();
            MapManifest manifest = map == null ? null : MapPackageLoader.manifest(server.server(), map);
            List<StartSlot> starts = p.startsOverride() != null
                    ? p.startsOverride()
                    : (manifest == null ? List.of() : manifest.startSlots());
            for (Command cmd : ScenarioSetup.commanderHeroes(scenario.slots().size(), starts, templates, civs)) {
                p.match().submit(PlayerSlot.ADMIN, cmd);
            }
        }
        p.match().submit(PlayerSlot.ADMIN, new RuleChange("populationMax", String.valueOf(setup.populationCap())));
        seat(server, p.match(), p.player(), new PlayerSlot(0), ObserverScope.ALL);
    }

    private static void apply(
            StrategosServer server,
            MatchRuntime rt,
            Scenario scenario,
            MatchCore core,
            @Nullable List<StartSlot> startsOverride) {
        apply(
                server,
                rt,
                scenario,
                core,
                startsOverride,
                profile -> Scenarios.script(server.server(), profile),
                r -> r);
    }

    private static void apply(
            StrategosServer server,
            MatchRuntime rt,
            Scenario scenario,
            MatchCore core,
            @Nullable List<StartSlot> startsOverride,
            Function<String, @Nullable String> scripts,
            UnaryOperator<Map<String, Long>> scale) {
        ResourceLocation map = rt.map();
        MapManifest manifest = map == null ? null : MapPackageLoader.manifest(server.server(), map);
        List<StartSlot> starts =
                startsOverride != null ? startsOverride : (manifest == null ? List.of() : manifest.startSlots());
        Scenarios.apply(rt, scenario, starts, core.queries().templates(), scripts, scale);
        if (manifest != null && rt.areaId() == null) {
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
