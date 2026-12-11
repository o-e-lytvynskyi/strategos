package dev.strategos.mod.server.command;

import static dev.strategos.mod.server.command.StrategosCommands.run;
import static dev.strategos.mod.server.command.StrategosCommands.template;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.econ.TreasureTemplate;
import dev.strategos.core.sim.map.MapAuthoring;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.content.MapPackage;
import dev.strategos.mod.server.content.MapPackageLoader;
import dev.strategos.mod.server.match.MapAuthoringValidator;
import dev.strategos.mod.server.match.MapExporter;
import dev.strategos.mod.server.match.MapImporter;
import dev.strategos.mod.server.match.MatchRefusedException;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/** The {@code /strategos map} subtree: listing, importing, exporting, and creative map authoring. */
final class MapCommands {
    private MapCommands() {}

    /** {@code map list|import|export|bounds|mark|validate|clear}: map packages and creative authoring (MAP-02..05). */
    static LiteralArgumentBuilder<CommandSourceStack> map() {
        return Commands.literal("map")
                .requires(MapCommands::canAuthor)
                .then(Commands.literal("list")
                        .requires(StrategosCommands::isOperator)
                        .executes(ctx -> listMaps(ctx.getSource())))
                .then(Commands.literal("import")
                        .requires(StrategosCommands::isOperator)
                        .then(Commands.argument("map", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        MapPackageLoader.listArena(
                                                ctx.getSource().getServer()),
                                        builder))
                                .then(Commands.argument("at", BlockPosArgument.blockPos())
                                        .executes(ctx -> importMap(
                                                ctx.getSource(),
                                                ResourceLocationArgument.getId(ctx, "map"),
                                                BlockPosArgument.getLoadedBlockPos(ctx, "at"))))))
                .then(Commands.literal("bounds")
                        .requires(MapCommands::canAuthor)
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> setBounds(
                                                ctx.getSource(),
                                                BlockPosArgument.getLoadedBlockPos(ctx, "from"),
                                                BlockPosArgument.getLoadedBlockPos(ctx, "to"))))))
                .then(Commands.literal("mark")
                        .requires(MapCommands::canAuthor)
                        .then(Commands.literal("start")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> markStart(
                                                ctx.getSource(), BlockPosArgument.getLoadedBlockPos(ctx, "pos"), 0f))
                                        .then(Commands.argument("yaw", FloatArgumentType.floatArg())
                                                .executes(ctx -> markStart(
                                                        ctx.getSource(),
                                                        BlockPosArgument.getLoadedBlockPos(ctx, "pos"),
                                                        FloatArgumentType.getFloat(ctx, "yaw"))))))
                        .then(Commands.literal("resource")
                                .then(Commands.argument("template", ResourceLocationArgument.id())
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(ctx -> markResource(
                                                        ctx.getSource(),
                                                        template(ctx),
                                                        BlockPosArgument.getLoadedBlockPos(ctx, "pos"))))))
                        .then(Commands.literal("treasure")
                                .then(Commands.argument("template", ResourceLocationArgument.id())
                                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                                .executes(ctx -> markTreasure(
                                                        ctx.getSource(),
                                                        template(ctx),
                                                        BlockPosArgument.getLoadedBlockPos(ctx, "pos")))))))
                .then(Commands.literal("validate")
                        .requires(MapCommands::canAuthor)
                        .executes(ctx -> validateDraft(ctx.getSource())))
                .then(Commands.literal("clear")
                        .requires(MapCommands::canAuthor)
                        .executes(ctx -> clearDraft(ctx.getSource())))
                .then(Commands.literal("export")
                        .then(Commands.argument("map", ResourceLocationArgument.id())
                                .executes(
                                        ctx -> exportDraft(ctx.getSource(), ResourceLocationArgument.getId(ctx, "map")))
                                .then(Commands.argument("from", BlockPosArgument.blockPos())
                                        .requires(StrategosCommands::isOperator)
                                        .then(Commands.argument("to", BlockPosArgument.blockPos())
                                                .executes(ctx -> exportMap(
                                                        ctx.getSource(),
                                                        ResourceLocationArgument.getId(ctx, "map"),
                                                        BlockPosArgument.getLoadedBlockPos(ctx, "from"),
                                                        BlockPosArgument.getLoadedBlockPos(ctx, "to")))))));
    }

    static boolean canAuthor(CommandSourceStack source) {
        if (StrategosCommands.isOperator(source)) {
            return true;
        }
        ServerPlayer player = source.getPlayer();
        return player != null && player.gameMode.getGameModeForPlayer() == GameType.CREATIVE;
    }

    private static ServerPlayer requireAuthor(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            throw new MatchRefusedException("map authoring commands require a player");
        }
        if (!canAuthor(source)) {
            throw new MatchRefusedException("map authoring commands require operator permission or creative mode");
        }
        return player;
    }

    private static String dimension(CommandSourceStack source) {
        return source.getLevel().dimension().location().toString();
    }

    private static int listMaps(CommandSourceStack source) {
        List<ResourceLocation> maps = MapPackageLoader.listArena(source.getServer());
        String line = maps.isEmpty() ? "no map packages" : "maps: " + maps;
        source.sendSuccess(() -> Component.literal(line), false);
        return maps.size();
    }

    /** A map imported at {@code at}, outside any match; it finishes over the next ticks. */
    private static int importMap(CommandSourceStack source, ResourceLocation map, BlockPos at) {
        return run(source, () -> {
            MapPackage pkg;
            try {
                pkg = MapPackageLoader.load(source.getServer(), map);
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException(String.valueOf(e.getMessage()));
            }
            StrategosServer server = StrategosServer.get();
            server.mapImports().start(new MapImporter(source.getLevel(), pkg, at, 0, server.writer()), source);
            return "importing " + map + " at " + at.toShortString();
        });
    }

    private static int setBounds(CommandSourceStack source, BlockPos from, BlockPos to) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            MapAuthoring.Bounds bounds;
            try {
                bounds = MapAuthoring.Bounds.between(
                        from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ());
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException(String.valueOf(e.getMessage()));
            }
            StrategosServer.get().mapDrafts().begin(player.getUUID(), dimension(source), bounds);
            return "map bounds set: "
                    + bounds.width()
                    + " x "
                    + bounds.height()
                    + " x "
                    + bounds.depth()
                    + " from ("
                    + bounds.minX()
                    + ", "
                    + bounds.minY()
                    + ", "
                    + bounds.minZ()
                    + ")";
        });
    }

    private static int markStart(CommandSourceStack source, BlockPos pos, float yaw) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            String dim = dimension(source);
            try {
                StrategosServer.get()
                        .mapDrafts()
                        .markStart(player.getUUID(), dim, pos.getX(), pos.getY(), pos.getZ(), yaw);
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException(String.valueOf(e.getMessage()));
            }
            int count = StrategosServer.get()
                    .mapDrafts()
                    .require(player.getUUID(), dim)
                    .starts()
                    .size();
            return "marked start " + count + " at " + pos.toShortString() + " (yaw " + yaw + ")";
        });
    }

    private static int markResource(CommandSourceStack source, TemplateId id, BlockPos pos) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            StrategosServer server = StrategosServer.get();
            TemplateSet templates = server.templates().set();
            UnitTemplate unit = templates.byId(id);
            if (unit == null || !MapAuthoringValidator.isDeposit(templates, unit)) {
                throw new MatchRefusedException("not a deposit template: " + id);
            }
            try {
                server.mapDrafts()
                        .markResource(player.getUUID(), dimension(source), id, pos.getX(), pos.getY(), pos.getZ());
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException(String.valueOf(e.getMessage()));
            }
            return "marked resource " + id + " at " + pos.toShortString();
        });
    }

    private static int markTreasure(CommandSourceStack source, TemplateId id, BlockPos pos) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            StrategosServer server = StrategosServer.get();
            if (TreasureTemplate.resolve(server.templates().set(), server.economy(), id) == null) {
                throw new MatchRefusedException("not a valid treasure template: " + id);
            }
            try {
                server.mapDrafts()
                        .markTreasure(player.getUUID(), dimension(source), id, pos.getX(), pos.getY(), pos.getZ());
            } catch (IllegalArgumentException e) {
                throw new MatchRefusedException(String.valueOf(e.getMessage()));
            }
            return "marked treasure " + id + " at " + pos.toShortString();
        });
    }

    private static int validateDraft(CommandSourceStack source) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            StrategosServer server = StrategosServer.get();
            MapAuthoring draft = server.mapDrafts().require(player.getUUID(), dimension(source));
            MapChecker.Report report = MapAuthoringValidator.validate(
                    source.getLevel(),
                    draft,
                    server.templates().set(),
                    server.blockClasses(),
                    server.materials(),
                    server.economy());
            if (!report.ok()) {
                throw new MatchRefusedException("map invalid: " + String.join("; ", report.problems()));
            }
            return report.measures().isEmpty() ? "map valid" : "map valid: " + String.join("; ", report.measures());
        });
    }

    private static int clearDraft(CommandSourceStack source) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            boolean cleared = StrategosServer.get().mapDrafts().clear(player.getUUID(), dimension(source));
            return cleared ? "cleared map draft" : "no map draft in this dimension";
        });
    }

    private static int exportDraft(CommandSourceStack source, ResourceLocation map) {
        return run(source, () -> {
            ServerPlayer player = requireAuthor(source);
            StrategosServer server = StrategosServer.get();
            MapAuthoring draft = server.mapDrafts().require(player.getUUID(), dimension(source));
            MapManifest m = MapExporter.export(
                    source.getLevel(),
                    map,
                    draft,
                    server.templates().set(),
                    server.blockClasses(),
                    server.materials(),
                    server.economy());
            return "exported "
                    + map
                    + ": "
                    + m.sizeX()
                    + " x "
                    + m.height()
                    + " x "
                    + m.sizeZ()
                    + ", "
                    + m.startSlots().size()
                    + " starts, "
                    + m.population().nodes().size()
                    + " resources, "
                    + m.population().treasures().size()
                    + " treasures, terrain "
                    + m.terrainHash().substring(0, 12);
        });
    }

    private static int exportMap(CommandSourceStack source, ResourceLocation map, BlockPos from, BlockPos to) {
        return run(source, () -> {
            MapManifest m = MapExporter.export(source.getLevel(), map, from, to);
            return "exported " + map + ": " + m.sizeX() + " x " + m.height() + " x " + m.sizeZ() + ", "
                    + m.tilesX() * m.tilesZ() + " tiles, terrain "
                    + m.terrainHash().substring(0, 12);
        });
    }
}
