package dev.strategos.mod.server.match;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.MapPopulation;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.map.MapAuthoring;
import dev.strategos.core.sim.map.MapChecker;
import dev.strategos.mod.server.content.MapExportPaths;
import dev.strategos.mod.server.world.BlockClassTable;
import dev.strategos.mod.server.world.MaterialTable;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Writes a region of a level as a map package into this world's exports (04 §3.3, {@code /strategos map export}): its
 * tiles with {@code StructureTemplate#fillFromWorld} and {@code save} (StructureTemplate.java:83, 609), and a manifest
 * with the region's palette, in order of first appearance, and its terrain hash. Every block is stored, so the base
 * block is air: an import fills nothing below.
 */
public final class MapExporter {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_REPORT_LINES = 32;
    private static final int MAX_REPORT_LINE_LENGTH = 256;

    private MapExporter() {}

    /** Exports the box from {@code from} to {@code to}, both corners included; returns the manifest. */
    public static MapManifest export(ServerLevel level, ResourceLocation id, BlockPos from, BlockPos to) {
        BlockPos min = new BlockPos(
                Math.min(from.getX(), to.getX()), Math.min(from.getY(), to.getY()), Math.min(from.getZ(), to.getZ()));
        int sizeX = Math.abs(to.getX() - from.getX()) + 1;
        int sizeZ = Math.abs(to.getZ() - from.getZ()) + 1;
        int height = Math.abs(to.getY() - from.getY()) + 1;
        return writePackage(level, id, min, sizeX, sizeZ, height, List.of(), MapPopulation.EMPTY, Optional.empty());
    }

    /** Validates an authored draft against the level before writing any files; refuses invalid arenas cleanly. */
    public static MapManifest export(
            ServerLevel level,
            ResourceLocation id,
            MapAuthoring draft,
            TemplateSet templates,
            BlockClassTable classes,
            MaterialTable materials,
            EconomyRules economy) {
        MapChecker.Report report = MapAuthoringValidator.validate(level, draft, templates, classes, materials, economy);
        if (!report.ok()) {
            throw new MatchRefusedException("map validation failed: " + String.join("; ", report.problems()));
        }
        MapAuthoring.Bounds bounds = draft.bounds();
        BlockPos min = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());
        return writePackage(
                level,
                id,
                min,
                bounds.width(),
                bounds.depth(),
                bounds.height(),
                draft.starts(),
                draft.population(),
                Optional.of(report));
    }

    private static MapManifest writePackage(
            ServerLevel level,
            ResourceLocation id,
            BlockPos min,
            int sizeX,
            int sizeZ,
            int height,
            List<StartSlot> starts,
            MapPopulation population,
            Optional<MapChecker.Report> report) {
        int tile = 32;
        Map<BlockState, Integer> indices = new HashMap<>();
        List<String> palette = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        String hash = TerrainHash.of(sizeX, sizeZ, height, (x, y, z) -> {
            BlockState state = level.getBlockState(pos.set(min.getX() + x, min.getY() + y, min.getZ() + z));
            return indices.computeIfAbsent(state, s -> {
                palette.add(BlockStateParser.serialize(s));
                return palette.size() - 1;
            });
        });
        if (!palette.contains("minecraft:air")) {
            palette.add("minecraft:air");
        }
        MapManifest manifest = new MapManifest(
                id.toString(),
                sizeX,
                sizeZ,
                min.getY(),
                height,
                "minecraft:air",
                tile,
                palette,
                starts,
                Map.of(),
                1,
                hash,
                List.of(),
                List.of(),
                population,
                Optional.empty());
        try {
            writeFiles(level, id, min, manifest, report);
        } catch (IllegalArgumentException | IOException e) {
            throw new MatchRefusedException("cannot export map " + id + ": " + e.getMessage());
        }
        return manifest;
    }

    private static void writeFiles(
            ServerLevel level,
            ResourceLocation id,
            BlockPos min,
            MapManifest manifest,
            Optional<MapChecker.Report> report)
            throws IOException {
        MapExportPaths paths = new MapExportPaths(level.getServer().getWorldPath(LevelResource.ROOT));
        Path manifestFile = paths.manifest(id);
        Path reportFile = paths.report(id);
        List<Path> tileFiles = new ArrayList<>();
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                tileFiles.add(paths.tile(id, i, j));
            }
        }
        Files.createDirectories(Objects.requireNonNull(reportFile.getParent()));
        int tile = manifest.tileSize();
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                StructureTemplate template = new StructureTemplate();
                template.fillFromWorld(
                        level,
                        min.offset(i * tile, 0, j * tile),
                        new Vec3i(
                                Math.min(tile, manifest.sizeX() - i * tile),
                                manifest.height(),
                                Math.min(tile, manifest.sizeZ() - j * tile)),
                        false,
                        null);
                Path file = tileFiles.get(j * manifest.tilesX() + i);
                try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(
                        file,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.DSYNC,
                        LinkOption.NOFOLLOW_LINKS))) {
                    NbtIo.writeCompressed(template.save(new CompoundTag()), out);
                }
            }
        }
        if (report.isPresent()) {
            writeJson(reportFile, validationReport(report.orElseThrow()));
        } else {
            Files.deleteIfExists(reportFile);
        }
        writeJson(
                manifestFile,
                MapManifest.CODEC.encodeStart(JsonOps.INSTANCE, manifest).getOrThrow());
    }

    private static void writeJson(Path file, JsonElement json) throws IOException {
        Files.writeString(
                file,
                JSON.toJson(json) + "\n",
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
                LinkOption.NOFOLLOW_LINKS);
    }

    static JsonObject validationReport(MapChecker.Report report) {
        JsonObject result = new JsonObject();
        result.addProperty("ok", report.ok());
        result.add("problems", boundedLines(report.problems()));
        result.add("measures", boundedLines(report.measures()));
        result.addProperty("problemCount", report.problems().size());
        result.addProperty("measureCount", report.measures().size());
        return result;
    }

    private static JsonArray boundedLines(List<String> lines) {
        JsonArray result = new JsonArray();
        for (int i = 0; i < Math.min(lines.size(), MAX_REPORT_LINES); i++) {
            String line = lines.get(i);
            result.add(
                    line.length() <= MAX_REPORT_LINE_LENGTH
                            ? line
                            : line.substring(0, MAX_REPORT_LINE_LENGTH - 3) + "...");
        }
        return result;
    }
}
