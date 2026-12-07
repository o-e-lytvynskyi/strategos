package dev.strategos.mod.server.content;

import dev.strategos.core.content.MapManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.Pattern;
import net.minecraft.resources.ResourceLocation;

/** Resolves world-local map files from resource identifiers without following filesystem aliases. */
public final class MapExportPaths {
    static final Path ROOT = Path.of("strategos", "maps");
    private static final Pattern WINDOWS_DEVICE = Pattern.compile("(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?");

    private final Path world;
    private final Path root;

    public MapExportPaths(Path world) throws IOException {
        this.world = world.toRealPath();
        root = checked(ROOT, true);
    }

    Path root() {
        return root;
    }

    public Path manifest(ResourceLocation id) throws IOException {
        Path path = mapPath(id);
        return checked(path.resolveSibling(path.getFileName() + ".json"), false);
    }

    public Path tile(ResourceLocation id, int i, int j) throws IOException {
        return checked(mapPath(id).resolve(MapManifest.tileName(i, j) + ".nbt"), false);
    }

    public Path report(ResourceLocation id) throws IOException {
        // @ is outside the resource-location alphabet, so the report cannot shadow a nested map.
        return checked(mapPath(id).resolve("@validation.json"), false);
    }

    static boolean safeId(ResourceLocation id) {
        if (!safeSegment(id.getNamespace())) {
            return false;
        }
        for (String segment : id.getPath().split("/", -1)) {
            if (!safeSegment(segment)) {
                return false;
            }
        }
        return true;
    }

    private static boolean safeSegment(String segment) {
        return !segment.isEmpty()
                && !segment.endsWith(".")
                && !WINDOWS_DEVICE.matcher(segment).matches();
    }

    private static Path mapPath(ResourceLocation id) {
        if (!safeId(id)) {
            throw new IllegalArgumentException("unsafe map path " + id);
        }
        return ROOT.resolve(id.getNamespace()).resolve(id.getPath());
    }

    private Path checked(Path relative, boolean directory) throws IOException {
        Path target = world.resolve(relative).normalize();
        if (!target.startsWith(world)) {
            throw new IOException("map path lies outside the world");
        }
        Path current = world;
        for (Path segment : relative) {
            current = current.resolve(segment);
            try {
                BasicFileAttributes attributes =
                        Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isSymbolicLink() || !current.toRealPath().equals(current)) {
                    throw new IOException("map path contains a filesystem alias: " + segment);
                }
                boolean needsDirectory = directory || !current.equals(target);
                if (needsDirectory ? !attributes.isDirectory() : !attributes.isRegularFile()) {
                    throw new IOException("unexpected map path entry: " + segment);
                }
            } catch (NoSuchFileException e) {
                // A missing component can be created for export; existing aliases were checked above.
                break;
            }
        }
        return target;
    }
}
