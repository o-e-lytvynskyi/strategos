package dev.strategos.mod.server.command;

import static dev.strategos.mod.server.command.StrategosCommands.DEFAULT_SIZE;
import static dev.strategos.mod.server.command.StrategosCommands.byId;
import static dev.strategos.mod.server.command.StrategosCommands.coreOf;
import static dev.strategos.mod.server.command.StrategosCommands.registry;
import static dev.strategos.mod.server.command.StrategosCommands.run;
import static dev.strategos.mod.server.command.StrategosCommands.spaceAround;
import static dev.strategos.mod.server.command.StrategosCommands.withMatch;
import static dev.strategos.mod.server.command.StrategosCommands.withMatchAtSource;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.strategos.core.content.Herd;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.protocol.Resign;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.scenario.ScenarioValidation;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.area.AreaRecord;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.content.Scenarios;
import dev.strategos.mod.server.match.MatchOptions;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchRegistry;
import dev.strategos.mod.server.match.MatchRuntime;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.ArenaPolicy;
import dev.strategos.mod.server.world.ArenaWorld;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

/** The {@code /strategos match} and {@code journal} subtrees: creating, listing, pausing, seating and journals. */
final class MatchCommands {
    private MatchCommands() {}

    private static final Pattern JOURNAL_NAME = Pattern.compile("[a-z0-9_-]{1,64}");

    /** {@code match create|list|pause|resume|dispose|join}: matches and their seats. */
    static LiteralArgumentBuilder<CommandSourceStack> match() {
        return Commands.literal("match")
                .then(Commands.literal("create")
                        .executes(ctx -> create(ctx.getSource(), DEFAULT_SIZE, DEFAULT_SIZE))
                        .then(Commands.literal("map")
                                .then(Commands.argument("map", ResourceLocationArgument.id())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                                MapPackageLoader.listArena(
                                                        ctx.getSource().getServer()),
                                                builder))
                                        .executes(ctx -> createOnMap(
                                                ctx.getSource(), ResourceLocationArgument.getId(ctx, "map")))))
                        .then(Commands.argument("sizeX", size())
                                .then(Commands.argument("sizeZ", size())
                                        .executes(ctx -> create(
                                                ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "sizeX"),
                                                IntegerArgumentType.getInteger(ctx, "sizeZ"))))))
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(Commands.literal("scenario")
                        .then(Commands.argument("scenario", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        Scenarios.list(ctx.getSource().getServer()), builder))
                                .executes(ctx -> withMatchAtSource(
                                        ctx.getSource(),
                                        rt -> scenario(
                                                ctx.getSource(),
                                                rt,
                                                ResourceLocationArgument.getId(ctx, "scenario"))))))
                .then(Commands.literal("config")
                        .then(Commands.argument("key", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        List.of(
                                                "populationMax",
                                                "victory",
                                                "revealMap",
                                                "explored",
                                                "aiVision",
                                                "dayNight",
                                                "commanderHero"),
                                        builder))
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .executes(ctx -> withMatchAtSource(ctx.getSource(), rt -> {
                                            StrategosCommands.send(
                                                    ctx.getSource(),
                                                    rt,
                                                    new RuleChange(
                                                            StringArgumentType.getString(ctx, "key"),
                                                            StringArgumentType.getString(ctx, "value")));
                                            return null;
                                        })))))
                .then(Commands.literal("resign")
                        .then(Commands.argument("faction", IntegerArgumentType.integer(0, FactionSlot.MAX))
                                .executes(ctx -> withMatchAtSource(ctx.getSource(), rt -> {
                                    StrategosCommands.send(
                                            ctx.getSource(),
                                            rt,
                                            new Resign(
                                                    new FactionSlot(IntegerArgumentType.getInteger(ctx, "faction"))));
                                    return null;
                                }))))
                .then(withMatch("pause", (source, rt) -> {
                    registry().pause(rt.id());
                    return rt.id() + " paused";
                }))
                .then(withMatch("resume", (source, rt) -> {
                    registry().resume(rt.id());
                    return rt.id() + " resumed";
                }))
                .then(withMatch("dispose", (source, rt) -> {
                    registry().dispose(rt.id());
                    return rt.id() + " disposed";
                }))
                .then(Commands.literal("join")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("slot", IntegerArgumentType.integer(0, FactionSlot.MAX))
                                        .executes(ctx -> {
                                            ServerPlayer player =
                                                    ctx.getSource().getPlayerOrException();
                                            return run(
                                                    ctx.getSource(),
                                                    () -> join(
                                                            StringArgumentType.getString(ctx, "id"),
                                                            IntegerArgumentType.getInteger(ctx, "slot"),
                                                            player));
                                        })
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ctx -> {
                                                    ServerPlayer player = EntityArgument.getPlayer(ctx, "player");
                                                    return run(
                                                            ctx.getSource(),
                                                            () -> join(
                                                                    StringArgumentType.getString(ctx, "id"),
                                                                    IntegerArgumentType.getInteger(ctx, "slot"),
                                                                    player));
                                                })))));
    }

    /** {@code journal save <name> [id]} (CORE-11.4). */
    static LiteralArgumentBuilder<CommandSourceStack> journal() {
        return Commands.literal("journal")
                .then(Commands.literal("save")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(ctx -> withMatchAtSource(
                                        ctx.getSource(),
                                        rt -> saveJournal(rt, StringArgumentType.getString(ctx, "name"))))
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> run(
                                                ctx.getSource(),
                                                () -> saveJournal(
                                                        byId(StringArgumentType.getString(ctx, "id")),
                                                        StringArgumentType.getString(ctx, "name")))))));
    }

    private static IntegerArgumentType size() {
        return IntegerArgumentType.integer(MatchRegistry.MIN_SIZE, MatchRegistry.MAX_SIZE);
    }

    /** In an arena world, in the next slot; elsewhere around the source's feet (M0). Saved with the world either way. */
    private static int create(CommandSourceStack source, int sizeX, int sizeZ) {
        if (ArenaWorld.isArena(source.getServer())) {
            return run(source, () -> {
                MatchRuntime rt = registry().createInArena(sizeX, sizeZ, MatchOptions.generated(ArenaPolicy.FLOOR_Y));
                return rt.id() + " created, " + sizeX + " x " + sizeZ + " in the arena slot at "
                        + rt.space().origin().toShortString();
            });
        }
        ServerLevel level = source.getLevel();
        BlockPos feet = BlockPos.containing(source.getPosition());
        MatchOptions options = MatchOptions.generated(feet.getY());
        return run(source, () -> {
            MatchRuntime rt = registry().create(level, spaceAround(level, feet, sizeX, sizeZ), options);
            return rt.id() + " created, " + sizeX + " x " + sizeZ + " around " + feet.toShortString();
        });
    }

    /** The scenario set up in {@code rt} from its map's start slots (MATCH-01). */
    private static String scenario(CommandSourceStack source, MatchRuntime rt, ResourceLocation id) {
        ResourceLocation map = rt.map();
        if (map == null) {
            throw new MatchRefusedException(rt.id() + " was made on no map: a scenario needs its start slots");
        }
        Scenario scenario;
        List<StartSlot> starts;
        List<Herd> herds;
        try {
            scenario = Scenarios.load(source.getServer(), id);
            MapManifest manifest =
                    MapPackageLoader.load(source.getServer(), map).manifest();
            starts = manifest.startSlots();
            herds = manifest.herds();
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        if (!scenario.map().equals(map.toString())) {
            throw new MatchRefusedException(id + " is made for " + scenario.map() + ", not " + map);
        }
        var core = rt.core();
        if (core == null) {
            throw new MatchRefusedException(rt.id() + " has no core yet");
        }
        int sent;
        try {
            sent = Scenarios.apply(
                            source.getServer(),
                            rt,
                            scenario,
                            starts,
                            core.queries().templates())
                    .size();
        } catch (ScenarioValidation.Rejected rejected) {
            throw new MatchRefusedException(id + ": " + rejected.getMessage());
        }
        sent += Scenarios.herds(rt, scenario, herds, core.queries().templates()).size();
        return rt.id() + " set up as " + id + ": " + sent + " commands";
    }

    /**
     * {@code skirmish <map> [level=easy|normal|hard] [visibility=fog|explored|revealed] [resources=map|low|high]
     * [population=50..200] [civ=<id>[,<id>]] [daynight=on|off]} (MATCH-02, CIV-01: one civilisation for every slot, or one per slot): the caller's skirmish in the arena's next slot, the caller in slot 0. {@code
     * skirmish <map> observe [seed=<n>]} (QA-11.5): a match on the map, as {@code match create map} makes one, with seed
     * {@code n}; once imported it plays the map's first scenario bot against bot and the source watches it as its
     * observer.
     */
    static LiteralArgumentBuilder<CommandSourceStack> skirmish() {
        return Commands.literal("skirmish")
                .then(Commands.argument("map", ResourceLocationArgument.id())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                MapPackageLoader.list(ctx.getSource().getServer()), builder))
                        .executes(ctx -> play(ctx.getSource(), ResourceLocationArgument.getId(ctx, "map"), ""))
                        .then(Commands.argument("options", StringArgumentType.greedyString())
                                .executes(ctx -> play(
                                        ctx.getSource(),
                                        ResourceLocationArgument.getId(ctx, "map"),
                                        StringArgumentType.getString(ctx, "options"))))
                        .then(Commands.literal("observe")
                                .executes(ctx ->
                                        skirmish(ctx.getSource(), ResourceLocationArgument.getId(ctx, "map"), "seed=1"))
                                .then(Commands.argument("seed", StringArgumentType.greedyString())
                                        .executes(ctx -> skirmish(
                                                ctx.getSource(),
                                                ResourceLocationArgument.getId(ctx, "map"),
                                                StringArgumentType.getString(ctx, "seed"))))));
    }

    private static final String OPEN_SKIRMISH = "strategos:open_skirmish";

    /** Parsed {@code /strategos skirmish <map> ...} options, with an optional open-world {@code area=<name>}. */
    record SkirmishArgs(SkirmishSetup setup, @Nullable String area) {}

    private static int play(CommandSourceStack source, ResourceLocation map, String options) {
        return run(source, () -> {
            ServerPlayer player = source.getPlayer();
            if (player == null) {
                throw new MatchRefusedException("a skirmish is played by a player");
            }
            SkirmishArgs args = parseSkirmishArgs(map, options);
            SkirmishSetup setup = args.setup();
            String areaName = args.area();
            if (areaName != null) {
                // as `area claim`: the whole tree is level 2 already, and this branch keeps it if it is
                // ever reached
                // otherwise
                if (!source.hasPermission(2)) {
                    throw new MatchRefusedException("area skirmishes need permission level 2");
                }
                AreaRecord area = StrategosServer.get().areas().byName(areaName);
                if (area == null) {
                    throw new MatchRefusedException("no live area named '" + areaName + "'");
                }
                MatchRuntime rt =
                        StrategosServer.get().skirmishes().startOnArea(StrategosServer.get(), setup, area, player);
                return rt.id() + " created on area '" + area.name() + "' with " + map + " (" + setup.level()
                        + ", "
                        + setup.visibility() + ", " + setup.resources() + " resources, population "
                        + setup.populationCap() + "); you play slot 0";
            }
            if (OPEN_SKIRMISH.equals(map.toString())) {
                throw new MatchRefusedException(OPEN_SKIRMISH + " has no terrain and requires area=<name>");
            }
            MatchRuntime rt = StrategosServer.get().skirmishes().start(StrategosServer.get(), setup, player);
            return rt.id() + " created on " + map + " (" + setup.level() + ", " + setup.visibility()
                    + ", "
                    + setup.resources() + " resources, population " + setup.populationCap()
                    + "); you play slot 0 once it is imported";
        });
    }

    static SkirmishArgs parseSkirmishArgs(ResourceLocation map, String options) {
        String area = null;
        StringBuilder rest = new StringBuilder();
        for (String token : options.trim().split("\\s+", -1)) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.startsWith("area=")) {
                String value = token.substring("area=".length());
                if (value.isEmpty() || area != null) {
                    throw new MatchRefusedException("bad skirmish option " + token);
                }
                area = value;
                continue;
            }
            if ("area".equals(token)) {
                throw new MatchRefusedException("bad skirmish option " + token);
            }
            if (rest.length() > 0) {
                rest.append(' ');
            }
            rest.append(token);
        }
        return new SkirmishArgs(setup(map, rest.toString()), area);
    }

    /** {@code on} or {@code off} (MATCH-16's day and night); anything else is a bad option. */
    private static boolean onOff(String value) {
        return switch (value) {
            case "ON" -> true;
            case "OFF" -> false;
            default -> throw new IllegalArgumentException("neither on nor off: " + value);
        };
    }

    /** The setup that {@code options} (space-separated {@code key=value}) make of the defaults. */
    static SkirmishSetup setup(ResourceLocation map, String options) {
        SkirmishSetup d = SkirmishSetup.DEFAULTS;
        SkirmishSetup.Level level = d.level();
        SkirmishSetup.Visibility visibility = d.visibility();
        SkirmishSetup.StartResources resources = d.resources();
        int population = d.populationCap();
        List<CivId> civs = d.civs();
        boolean dayNight = d.dayNight();
        boolean commanderHero = d.commanderHero();
        for (String token : options.trim().split("\\s+", -1)) {
            if (token.isEmpty()) {
                continue;
            }
            int eq = token.indexOf('=');
            String key = eq < 0 ? token : token.substring(0, eq);
            String value = eq < 0 ? "" : token.substring(eq + 1).toUpperCase(Locale.ROOT);
            try {
                switch (key) {
                    case "level" -> level = SkirmishSetup.Level.valueOf(value);
                    case "visibility" -> visibility = SkirmishSetup.Visibility.valueOf(value);
                    case "resources" -> resources = SkirmishSetup.StartResources.valueOf(value);
                    case "population" -> population = Integer.parseInt(value);
                    case "civ" -> civs = civs(token.substring(eq + 1));
                    case "daynight" -> dayNight = onOff(value);
                    case "commanderhero" -> commanderHero = onOff(value);
                    default -> throw new MatchRefusedException("unknown skirmish option " + key);
                }
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException("bad skirmish option " + token);
            }
        }
        try {
            return new SkirmishSetup(
                    map.toString(), level, resources, population, visibility, civs, dayNight, commanderHero);
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
    }

    /** {@code a:b,c:d} as civilisation ids: one id is every slot's, else one per slot. */
    private static List<CivId> civs(String list) {
        List<CivId> out = new ArrayList<>();
        for (String id : list.split(",", -1)) {
            try {
                out.add(new CivId(id.trim()));
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException("civ=" + list + ": " + e.getMessage());
            }
        }
        return out;
    }

    private static int skirmish(CommandSourceStack source, ResourceLocation map, String seedArg) {
        return run(source, () -> {
            ServerPlayer player = source.getPlayer();
            if (player == null) {
                throw new MatchRefusedException("a skirmish is watched by a player");
            }
            String digits = seedArg.startsWith("seed=") ? seedArg.substring(5) : seedArg;
            long seed;
            try {
                seed = Long.parseLong(digits);
            } catch (NumberFormatException e) {
                throw new MatchRefusedException("the seed is a number, as in seed=5: " + seedArg);
            }
            ResourceLocation scenario = null;
            for (ResourceLocation id : Scenarios.list(source.getServer())) {
                if (Scenarios.load(source.getServer(), id).map().equals(map.toString())) {
                    scenario = id;
                    break;
                }
            }
            if (scenario == null) {
                throw new MatchRefusedException("no scenario is made for " + map);
            }
            MatchRuntime rt = mapMatch(source, map, seed);
            StrategosServer.get().skirmishes().observe(rt, player.getUUID(), scenario);
            return rt.id() + " created on " + map + " with seed " + seed + ", " + scenario
                    + " bot against bot once imported; you watch it";
        });
    }

    /**
     * A match on a map package: in an arena world, in the next slot; elsewhere, its west edge 8 blocks east of the source
     * and its band from 16 blocks under the source's feet. It stays PREPARING while the map imports.
     */
    private static int createOnMap(CommandSourceStack source, ResourceLocation map) {
        return run(source, () -> {
            MatchRuntime rt = mapMatch(source, map, null);
            return rt.id() + " created on " + map + " at " + rt.space().origin().toShortString() + "; importing";
        });
    }

    /** The match on {@code map}, its seed {@code seed} or the registry's own for null. */
    private static MatchRuntime mapMatch(CommandSourceStack source, ResourceLocation map, @Nullable Long seed) {
        if (ArenaWorld.isArena(source.getServer())) {
            MatchOptions options = MatchOptions.generated(ArenaPolicy.FLOOR_Y);
            return registry().createInArena(map, seed == null ? options : options.withSeed(seed));
        }
        ServerLevel level = source.getLevel();
        BlockPos feet = BlockPos.containing(source.getPosition());
        MapManifest m;
        try {
            m = MapPackageLoader.load(source.getServer(), map).manifest();
        } catch (IllegalArgumentException e) {
            throw new MatchRefusedException(String.valueOf(e.getMessage()));
        }
        BlockPos origin = new BlockPos(feet.getX() + 8, feet.getY() - 16, feet.getZ() - m.sizeZ() / 2);
        MatchSpace space = new MatchSpace(
                level.dimension(), origin, m.sizeX(), m.sizeZ(), origin.getY(), origin.getY() + m.height() - 1);
        double floor = origin.getY()
                + (m.startSlots().isEmpty() ? 0 : m.startSlots().get(0).y());
        MatchOptions options = MatchOptions.generated(feet.getY()).withMap(map, floor);
        return registry().create(level, space, seed == null ? options : options.withSeed(seed));
    }

    private static int list(CommandSourceStack source) {
        List<MatchRuntime> all = registry().all();
        if (all.isEmpty()) {
            source.sendSuccess(() -> Component.literal("no matches"), false);
            return 0;
        }
        for (MatchRuntime rt : all) {
            MatchCore core = rt.core();
            String line =
                    rt.id() + " " + rt.lifecycle() + " in " + rt.space().level().location() + " at "
                            + rt.space().origin().toShortString() + ", "
                            + rt.space().sizeX() + " x " + rt.space().sizeZ()
                            + ", tick " + rt.tick() + ", "
                            + (core == null ? 0 : core.queries().unitCount()) + " units, "
                            + rt.bodies().count() + " bodies";
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return all.size();
    }

    /**
     * CORE-11.4: writes the match's journal, from its oldest kept segment to now, to
     * {@code <world>/strategos/journals/<name>.strj}, which {@code ReplayRunner} replays in plain JUnit.
     */
    private static String saveJournal(MatchRuntime rt, String name) {
        Path directory = StrategosServer.get()
                .server()
                .getWorldPath(LevelResource.ROOT)
                .resolve("strategos")
                .resolve("journals");
        return saveJournal(registry(), rt, directory, name);
    }

    static String saveJournal(MatchRegistry registry, MatchRuntime rt, Path directory, String name) {
        if (!JOURNAL_NAME.matcher(name).matches()) {
            throw new MatchRefusedException("journal names are 1 to 64 of a-z, 0-9, _ and -; got '" + name + "'");
        }
        String filename = name + ".strj";
        if (ReplayFiles.isArchiveName(filename)) {
            throw new MatchRefusedException("journal name is reserved for an automatic replay: " + name);
        }
        MatchCore core = coreOf(rt);
        core.flushJournal();
        Path file = directory.resolve(filename);
        JournalExport export = new JournalExport(core.journal(), core.queries().tick(), core.stateHash());
        try {
            Files.createDirectories(directory);
            Files.write(file, JournalFormat.encode(export));
        } catch (IOException e) {
            throw new MatchRefusedException("cannot write " + file + ": " + e.getMessage());
        }
        String warning = "";
        if (registry.isJournalIncomplete(rt.id())) {
            warning = ". Warning: this match's automatic replay archive is incomplete";
            rt.log()
                    .warn(
                            export.liveTick(),
                            "Automatic replay archive is incomplete; saved rolling journal to {}",
                            file);
        }
        return rt.id() + ": journal of ticks " + export.journal().startTick() + "–" + export.liveTick()
                + " saved to strategos/journals/" + filename + warning;
    }

    /**
     * Seats {@code player} in match {@code id} at {@code slot}, makes it the match's commander and tells it so; it
     * leaves any match it sat in.
     */
    private static String join(String id, int slot, ServerPlayer player) {
        MatchRuntime rt = byId(id);
        PlayerSlot seat = new PlayerSlot(slot);
        registry().join(rt, player.getUUID(), seat);
        StrategosServer.get().commanders().enter(player, rt);
        StrategosServer.get().net().joined(rt, player, seat);
        return player.getGameProfile().getName() + " sits in " + rt.id() + " at slot " + slot;
    }
}
