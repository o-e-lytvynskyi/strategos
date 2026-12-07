package dev.strategos.mod.server.area;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import dev.strategos.mod.StrategosServer;
import dev.strategos.mod.server.match.MatchRefusedException;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/**
 * The {@code /strategos area} command subtree (MAP-06, M13 §2.7): {@code claim <name> <from> <to> [mask <file>]},
 * {@code release <name>}, {@code list}, {@code info <name>}. Requires permission level 2 (inherited from {@code
 * /strategos}).
 */
public final class AreaCommands {
    private AreaCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> area() {
        return Commands.literal("area")
                .then(Commands.literal("claim")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(Commands.argument("from", BlockPosArgument.blockPos())
                                        .then(Commands.argument("to", BlockPosArgument.blockPos())
                                                .executes(ctx -> claim(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        BlockPosArgument.getBlockPos(ctx, "from"),
                                                        BlockPosArgument.getBlockPos(ctx, "to"),
                                                        null))
                                                .then(Commands.literal("mask")
                                                        .then(Commands.argument("file", StringArgumentType.string())
                                                                .executes(ctx -> claim(
                                                                        ctx.getSource(),
                                                                        StringArgumentType.getString(ctx, "name"),
                                                                        BlockPosArgument.getBlockPos(ctx, "from"),
                                                                        BlockPosArgument.getBlockPos(ctx, "to"),
                                                                        StringArgumentType.getString(
                                                                                ctx, "file")))))))))
                .then(Commands.literal("release")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests((ctx, builder) -> suggestLiveNames(builder))
                                .executes(ctx -> release(ctx.getSource(), StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(Commands.literal("info")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests((ctx, builder) -> suggestLiveNames(builder))
                                .executes(ctx -> info(ctx.getSource(), StringArgumentType.getString(ctx, "name")))));
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestLiveNames(
            SuggestionsBuilder builder) {
        StrategosServer server = StrategosServer.getOrNull();
        if (server == null) {
            return builder.buildFuture();
        }
        List<String> names =
                server.areas().live().stream().map(AreaRecord::name).toList();
        return SharedSuggestionProvider.suggest(names, builder);
    }

    private static int claim(
            CommandSourceStack source, String name, BlockPos from, BlockPos to, @Nullable String maskFile) {
        return runArea(source, () -> {
            StrategosServer server = StrategosServer.get();
            ServerLevel level = source.getLevel();
            AreaShapes.validateName(name);
            AreaShape shape = AreaShapes.parseShape(
                    from, to, maskFile == null ? null : AreaShapes.masksDirectory(server.server()), maskFile);
            AreaRecord record = server.areas().claim(level.dimension(), name, shape);
            source.sendSuccess(
                    () -> Component.translatable(
                            "strategos.area.claimed",
                            record.name(),
                            record.id(),
                            shape.chunksX(),
                            shape.chunksZ(),
                            shape.chunkCount(),
                            level.dimension().location().toString()),
                    false);
            return 1;
        });
    }

    private static int release(CommandSourceStack source, String name) {
        return runArea(source, () -> {
            AreaRecord released = StrategosServer.get().areas().release(name);
            source.sendSuccess(
                    () -> Component.translatable("strategos.area.released", released.name(), released.id()), false);
            return 1;
        });
    }

    private static int list(CommandSourceStack source) {
        return runArea(source, () -> {
            List<AreaRecord> all = StrategosServer.get().areas().all();
            if (all.isEmpty()) {
                source.sendSuccess(() -> Component.translatable("strategos.area.list.empty"), false);
                return 0;
            }
            for (AreaRecord r : all) {
                source.sendSuccess(
                        () -> Component.translatable(
                                "strategos.area.list.entry",
                                r.id(),
                                r.name(),
                                r.state().name(),
                                r.level().location().toString(),
                                r.shape().chunksX(),
                                r.shape().chunksZ(),
                                r.pregenCursor(),
                                r.shape().chunkCount()),
                        false);
            }
            return all.size();
        });
    }

    private static int info(CommandSourceStack source, String name) {
        return runArea(source, () -> {
            AreaRecord r = StrategosServer.get().areas().byName(name);
            if (r == null) {
                throw new AreaShapes.Refusal(
                        "no live area named '" + name + "'", "strategos.area.error.not_found", name);
            }
            source.sendSuccess(
                    () -> Component.translatable(
                            "strategos.area.info",
                            r.name(),
                            r.id(),
                            r.state().name(),
                            r.level().location().toString(),
                            r.shape().originChunkX(),
                            r.shape().originChunkZ(),
                            r.shape().chunksX(),
                            r.shape().chunksZ(),
                            r.shape().chunkCount(),
                            r.pregenCursor(),
                            r.shape().chunkCount()),
                    false);
            return 1;
        });
    }

    @FunctionalInterface
    private interface Action {
        int run();
    }

    private static int runArea(CommandSourceStack source, Action action) {
        try {
            return action.run();
        } catch (AreaShapes.Refusal e) {
            source.sendFailure(e.toComponent());
            return 0;
        } catch (MatchRefusedException | IllegalStateException e) {
            source.sendFailure(Component.translatable("strategos.area.error.refused", String.valueOf(e.getMessage())));
            return 0;
        }
    }
}
