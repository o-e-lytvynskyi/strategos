package dev.strategos.core.sim.map;

import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TerrainHash;
import dev.strategos.core.shared.CoreApi;
import java.util.Objects;

/** An immutable seeded map package with map-local voxel palette indices. */
@CoreApi
public final class GeneratedMap implements TerrainHash.Voxels {
    private final MapManifest manifest;
    private final HeightField heightField;
    private final byte[] voxels;
    private final String packageHash;

    GeneratedMap(MapManifest manifest, HeightField heightField, byte[] voxels) {
        if (manifest.sizeX() != heightField.width()
                || manifest.sizeZ() != heightField.depth()
                || manifest.height() != heightField.height()
                || voxels.length != manifest.sizeX() * manifest.sizeZ() * manifest.height()) {
            throw new IllegalArgumentException("generated map dimensions do not match the manifest");
        }
        this.manifest = manifest;
        this.heightField = heightField;
        this.voxels = voxels.clone();
        this.packageHash = manifest.packageHash();
    }

    public MapManifest manifest() {
        return manifest;
    }

    public HeightField heightField() {
        return heightField;
    }

    public String packageHash() {
        return packageHash;
    }

    @Override
    public int indexAt(int x, int y, int z) {
        Objects.checkIndex(x, manifest.sizeX());
        Objects.checkIndex(y, manifest.height());
        Objects.checkIndex(z, manifest.sizeZ());
        return Byte.toUnsignedInt(voxels[offset(x, y, z, manifest.sizeZ(), manifest.height())]);
    }

    static int offset(int x, int y, int z, int sizeZ, int height) {
        return (x * sizeZ + z) * height + y;
    }
}
