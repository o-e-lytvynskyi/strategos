package dev.strategos.mod.server.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.content.MapManifest;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Finds and reads map packages (04 §3.3): an exported {@code <world>/strategos/maps/<ns>/<path>.json}
 * with its tiles in {@code <path>/} wins over one in the data packs ({@code data/<ns>/strategos/maps/<path>.json}, tiles
 * in {@code data/<ns>/structure/strategos/maps/<path>/}). Tiles are named {@code x<i>_z<j>.nbt}.
 */
public final class MapPackageLoader {
    private static final String MAPS = "strategos/maps";

    private MapPackageLoader() {}

    /** The folder of this world's exported packages. */
    public static Path exports(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(MapExportPaths.ROOT);
    }

    /** Every package id the data packs and this world's exports hold. */
    public static List<ResourceLocation> list(MinecraftServer server) {
        TreeSet<ResourceLocation> ids = new TreeSet<>();
        server.getResourceManager()
                .listResources(MAPS, rl -> rl.getPath().endsWith(".json"))
                .keySet()
                .forEach(rl -> ids.add(ResourceLocation.fromNamespaceAndPath(
                        rl.getNamespace(),
                        rl.getPath().substring(MAPS.length() + 1, rl.getPath().length() - 5))));
        try {
            Path root = new MapExportPaths(server.getWorldPath(LevelResource.ROOT)).root();
            if (Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                listExports(root, ids);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot list world map exports", e);
        }
        return new ArrayList<>(ids);
    }

    /**
     * Whether {@code id} has terrain tiles to import: false for an open-world map such as {@code strategos:open_skirmish},
     * whose terrain is the area's own and which only an area match may use. Open-world maps are packaged resources;
     * a world export is always an arena package, so a missing exported tile stays {@link #load}'s "cannot read tile".
     */
    public static boolean hasTiles(MinecraftServer server, ResourceLocation id) {
        if (Files.isRegularFile(exports(server).resolve(id.getNamespace()).resolve(id.getPath() + ".json"))) {
            return true;
        }
        return server.getResourceManager().getResource(tileLocation(id, 0, 0)).isPresent();
    }

    /** {@link #list} without the open-world maps: the packages an arena match can import. */
    public static List<ResourceLocation> listArena(MinecraftServer server) {
        return list(server).stream().filter(id -> hasTiles(server, id)).toList();
    }

    private static void listExports(Path root, Set<ResourceLocation> ids) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) throws IOException {
                return dir.toRealPath().equals(dir) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                String name = file.getFileName().toString();
                Path relative = root.relativize(file);
                int segments = relative.getNameCount();
                if (segments >= 2
                        && attributes.isRegularFile()
                        && name.endsWith(".json")
                        && file.toRealPath().equals(file)) {
                    String path = relative.subpath(1, segments).toString().replace(File.separatorChar, '/');
                    ResourceLocation id = ResourceLocation.tryBuild(
                            relative.getName(0).toString(), path.substring(0, path.length() - 5));
                    if (id != null && MapExportPaths.safeId(id)) {
                        ids.add(id);
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Metadata only: validates the manifest, not its block states or tiles. Full creation still calls load. */
    public static MapManifest manifest(MinecraftServer server, ResourceLocation id) {
        Path file = exportManifest(exportPaths(server, id), id);
        return readManifest(server, id, file, Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS));
    }

    private static MapExportPaths exportPaths(MinecraftServer server, ResourceLocation id) {
        try {
            return new MapExportPaths(server.getWorldPath(LevelResource.ROOT));
        } catch (IOException e) {
            throw new IllegalArgumentException("map " + id + ": invalid export directory: " + e.getMessage(), e);
        }
    }

    private static Path exportManifest(MapExportPaths paths, ResourceLocation id) {
        try {
            return paths.manifest(id);
        } catch (IOException e) {
            throw new IllegalArgumentException("map " + id + ": invalid manifest path: " + e.getMessage(), e);
        }
    }

    private static MapManifest readManifest(MinecraftServer server, ResourceLocation id, Path file, boolean inWorld) {
        try {
            return decode(id, inWorld ? read(file) : readResource(server, manifestLocation(id)));
        } catch (IOException e) {
            throw new IllegalArgumentException("map " + id + ": cannot read its manifest: " + e.getMessage(), e);
        }
    }

    public static MapPackage load(MinecraftServer server, ResourceLocation id) {
        MapExportPaths paths = exportPaths(server, id);
        Path file = exportManifest(paths, id);
        boolean inWorld = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
        MapManifest manifest = readManifest(server, id, file, inWorld);
        if (!hasTiles(server, id)) {
            throw new IllegalArgumentException(
                    "map " + id
                            + " is an open-world map without terrain tiles: it is played on an area (skirmish ... area=<name>), never imported");
        }
        List<List<MapTile.Placed>> tiles = new ArrayList<>();
        for (int j = 0; j < manifest.tilesZ(); j++) {
            for (int i = 0; i < manifest.tilesX(); i++) {
                String tile = MapManifest.tileName(i, j) + ".nbt";
                CompoundTag tag;
                try {
                    tag = inWorld
                            ? readNbt(Files.newInputStream(paths.tile(id, i, j), LinkOption.NOFOLLOW_LINKS))
                            : readNbt(resource(server, tileLocation(id, i, j)).open());
                } catch (IOException e) {
                    throw new IllegalArgumentException(
                            "map " + id + ": cannot read tile " + tile + ": " + e.getMessage(), e);
                }
                tiles.add(MapTile.read(tag, BuiltInRegistries.BLOCK.asLookup()));
            }
        }
        List<BlockState> palette = new ArrayList<>();
        for (String state : manifest.palette()) {
            palette.add(parse(id, state));
        }
        return new MapPackage(manifest, tiles, parse(id, manifest.baseBlock()), palette);
    }

    public static ResourceLocation manifestLocation(ResourceLocation id) {
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), MAPS + "/" + id.getPath() + ".json");
    }

    public static ResourceLocation tileLocation(ResourceLocation id, int i, int j) {
        return ResourceLocation.fromNamespaceAndPath(
                id.getNamespace(),
                "structure/" + MAPS + "/" + id.getPath() + "/" + MapManifest.tileName(i, j) + ".nbt");
    }

    private static MapManifest decode(ResourceLocation id, JsonElement json) {
        return MapManifest.CODEC
                .parse(JsonOps.INSTANCE, json)
                .getOrThrow(message -> new IllegalArgumentException("map " + id + ": " + message));
    }

    private static BlockState parse(ResourceLocation id, String state) {
        return parse(id.toString(), state);
    }

    static BlockState parse(String id, String state) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), state, false)
                    .blockState();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException("map " + id + ": not a block state: " + state, e);
        }
    }

    private static JsonElement read(Path file) throws IOException {
        try (Reader reader =
                new InputStreamReader(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader);
        }
    }

    private static JsonElement readResource(MinecraftServer server, ResourceLocation location) throws IOException {
        try (Reader reader = resource(server, location).openAsReader()) {
            return JsonParser.parseReader(reader);
        }
    }

    private static Resource resource(MinecraftServer server, ResourceLocation location) throws IOException {
        Optional<Resource> resource = server.getResourceManager().getResource(location);
        if (resource.isEmpty()) {
            throw new IOException("no " + location + " in the data packs");
        }
        return resource.get();
    }

    private static CompoundTag readNbt(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            return NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
        }
    }
}
