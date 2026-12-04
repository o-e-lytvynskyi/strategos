package dev.strategos.core.sim.map;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.nav.VoxelSlice;
import java.util.Objects;

/** Immutable ground-top columns, indexed Z then X, in a map-local vertical band. No Minecraft state. */
@CoreApi
public final class HeightField {
    private final int width;
    private final int depth;
    private final int height;
    private final int[] tops;

    /** Ground tops leave three air blocks above them, enough for every current mobility class. */
    public HeightField(int width, int depth, int height, int[] tops) {
        if (width < 1 || width > 512 || depth < 1 || depth > 512 || height < 4 || height > VoxelSlice.MAX_HEIGHT) {
            throw new IllegalArgumentException("height field dimensions outside the generation bounds");
        }
        if (tops.length != width * depth) {
            throw new IllegalArgumentException("height field column count does not match its dimensions");
        }
        this.width = width;
        this.depth = depth;
        this.height = height;
        this.tops = tops.clone();
        for (int top : this.tops) {
            if (top < 0 || top > height - 4) {
                throw new IllegalArgumentException("ground top outside the band or without three blocks of headroom");
            }
        }
    }

    public int width() {
        return width;
    }

    public int depth() {
        return depth;
    }

    public int height() {
        return height;
    }

    public int groundTop(int x, int z) {
        Objects.checkIndex(x, width);
        Objects.checkIndex(z, depth);
        return tops[z * width + x];
    }
}
