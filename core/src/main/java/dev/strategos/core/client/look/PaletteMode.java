package dev.strategos.core.client.look;

import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.shared.CoreApi;
import java.util.Locale;
import java.util.Objects;

/**
 * Accessibility colour-vision palettes for faction outlines, HUD swatches, minimap blips and unit tints (UI-19). No
 * Minecraft here; {@link #DEFAULT} preserves {@link HudTheme#DEFAULT} and {@link UnitLook#dyeName(int)} bit for bit.
 */
@CoreApi
public enum PaletteMode {
    DEFAULT("default", new int[0], new String[0]),
    DEUTERANOPIA(
            "deuteranopia",
            new int[] {0x0072B2, 0xD55E00, 0xE69F00, 0xF0E442, 0xCC79A7, 0x56B4E9, 0x1B1B22},
            new String[] {"blue", "orange", "orange", "yellow", "pink", "light_blue", "black"}),
    PROTANOPIA(
            "protanopia",
            new int[] {0x0072B2, 0xD55E00, 0xE69F00, 0xF0E442, 0xCC79A7, 0x56B4E9, 0x1B1B22},
            new String[] {"blue", "orange", "orange", "yellow", "pink", "light_blue", "black"}),
    TRITANOPIA(
            "tritanopia",
            new int[] {0xD55E00, 0x009E73, 0xE69F00, 0x56B4E9, 0xCC79A7, 0x004D40, 0x1B1B22},
            new String[] {"orange", "cyan", "orange", "light_blue", "pink", "green", "black"}),
    HIGH_CONTRAST(
            "high_contrast",
            new int[] {0x005AB5, 0xDC3220, 0x009E73, 0xFFD700, 0xAA4499, 0xFF7F00, 0x111111},
            new String[] {"blue", "red", "cyan", "yellow", "purple", "orange", "black"});

    private final String id;
    private final int[] rgb;
    private final String[] dyes;

    PaletteMode(String id, int[] rgb, String[] dyes) {
        this.id = id;
        this.rgb = rgb;
        this.dyes = dyes;
    }

    /** Stable config identifier. */
    public String id() {
        return id;
    }

    /** Translation key under {@code strategos.accessibility.palette.*}. */
    public String langKey() {
        return "strategos.accessibility.palette." + id;
    }

    /** Opaque ARGB faction colour in this mode; factions beyond seven use white. */
    public int faction(int faction) {
        if (this == DEFAULT) {
            return HudTheme.DEFAULT.faction(faction);
        }
        if (faction >= 0 && faction < rgb.length) {
            return 0xFF000000 | rgb[faction];
        }
        return 0xFFFFFFFF;
    }

    /** Nearest vanilla dye name for banner patterns and item tinting in this mode. */
    public String dyeName(int faction) {
        if (this == DEFAULT) {
            return UnitLook.dyeName(faction);
        }
        if (faction >= 0 && faction < dyes.length) {
            return dyes[faction];
        }
        return "white";
    }

    /** ARGB colour for own-territory borders on terrain ({@code 0xD0} alpha). */
    public int ownBorder() {
        return this == DEFAULT ? 0xD03B82F6 : (0xD0000000 | (faction(0) & 0xFFFFFF));
    }

    /** ARGB colour for allied-territory borders on terrain ({@code 0xD0} alpha). */
    public int allyBorder() {
        return this == DEFAULT ? 0xD022C55E : (0xD0000000 | (faction(2) & 0xFFFFFF));
    }

    /** ARGB colour for enemy-territory borders on terrain ({@code 0xD0} alpha). */
    public int enemyBorder() {
        return this == DEFAULT ? 0xD0EF4444 : (0xD0000000 | (faction(1) & 0xFFFFFF));
    }

    /** Look up a palette mode by its {@link #id()}, case-insensitively. */
    public static PaletteMode byId(String id) {
        String normalized = Objects.requireNonNull(id).toLowerCase(Locale.ROOT);
        for (PaletteMode mode : values()) {
            if (mode.id.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown palette mode: " + id);
    }
}
