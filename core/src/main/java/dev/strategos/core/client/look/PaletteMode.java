package dev.strategos.core.client.look;

import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.territory.BorderGeometry;
import dev.strategos.core.shared.CoreApi;
import java.util.Locale;
import java.util.Objects;

/**
 * Accessibility colour-vision palettes for faction outlines, HUD swatches, minimap blips and unit tints (UI-19). No
 * Minecraft here; {@link #DEFAULT} preserves {@link HudTheme#DEFAULT} and {@link UnitLook#dyeName(int)} bit for bit.
 */
@CoreApi
public enum PaletteMode {
    DEFAULT("default"),
    DEUTERANOPIA("deuteranopia"),
    PROTANOPIA("protanopia"),
    TRITANOPIA("tritanopia"),
    HIGH_CONTRAST("high_contrast");

    private final String id;

    PaletteMode(String id) {
        this.id = id;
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
        return switch (this) {
            case DEFAULT -> HudTheme.DEFAULT.faction(faction);
            case DEUTERANOPIA, PROTANOPIA -> 0xFF000000 | okabeItoRgb(faction);
            case TRITANOPIA -> 0xFF000000 | tritanopiaRgb(faction);
            case HIGH_CONTRAST -> 0xFF000000 | highContrastRgb(faction);
        };
    }

    /** Nearest vanilla dye name for banner patterns and item tinting in this mode. */
    public String dyeName(int faction) {
        return switch (this) {
            case DEFAULT -> UnitLook.dyeName(faction);
            case DEUTERANOPIA, PROTANOPIA -> okabeItoDye(faction);
            case TRITANOPIA -> tritanopiaDye(faction);
            case HIGH_CONTRAST -> highContrastDye(faction);
        };
    }

    /** ARGB colour for own-territory borders on terrain ({@code 0xD0} alpha). */
    public int ownBorder() {
        return switch (this) {
            case DEFAULT -> BorderGeometry.OWN;
            case DEUTERANOPIA, PROTANOPIA -> 0xD048A2F0;
            case TRITANOPIA -> 0xD026B0D2;
            case HIGH_CONTRAST -> 0xD0329EFF;
        };
    }

    /** ARGB colour for allied-territory borders on terrain ({@code 0xD0} alpha). */
    public int allyBorder() {
        return switch (this) {
            case DEFAULT -> BorderGeometry.ALLY;
            case DEUTERANOPIA, PROTANOPIA -> 0xD0F0BE8C;
            case TRITANOPIA -> 0xD096A000;
            case HIGH_CONTRAST -> 0xD000FA14;
        };
    }

    /** ARGB colour for enemy-territory borders on terrain ({@code 0xD0} alpha). */
    public int enemyBorder() {
        return switch (this) {
            case DEFAULT -> BorderGeometry.ENEMY;
            case DEUTERANOPIA, PROTANOPIA -> 0xD0FD5A6C;
            case TRITANOPIA -> 0xD0D97B00;
            case HIGH_CONTRAST -> 0xD0FD5A6A;
        };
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

    private static int okabeItoRgb(int faction) {
        return switch (faction) {
            case 0 -> 0x0072B2;
            case 1 -> 0xD55E00;
            case 2 -> 0xE69F00;
            case 3 -> 0xF0E442;
            case 4 -> 0xCC79A7;
            case 5 -> 0x56B4E9;
            case 6 -> 0x1B1B22;
            default -> 0xFFFFFF;
        };
    }

    private static String okabeItoDye(int faction) {
        return switch (faction) {
            case 0 -> "blue";
            case 1 -> "red";
            case 2 -> "orange";
            case 3 -> "yellow";
            case 4 -> "pink";
            case 5 -> "light_blue";
            case 6 -> "black";
            default -> "white";
        };
    }

    private static int tritanopiaRgb(int faction) {
        return switch (faction) {
            case 0 -> 0xD55E00;
            case 1 -> 0x009E73;
            case 2 -> 0xE69F00;
            case 3 -> 0x56B4E9;
            case 4 -> 0xCC79A7;
            case 5 -> 0x8441FF;
            case 6 -> 0x1B1B22;
            default -> 0xFFFFFF;
        };
    }

    private static String tritanopiaDye(int faction) {
        return switch (faction) {
            case 0 -> "red";
            case 2 -> "orange";
            case 1 -> "cyan";
            case 3 -> "light_blue";
            case 4 -> "pink";
            case 5 -> "purple";
            case 6 -> "black";
            default -> "white";
        };
    }

    private static int highContrastRgb(int faction) {
        return switch (faction) {
            case 0 -> 0x005AB5;
            case 1 -> 0xDC3220;
            case 2 -> 0x009E73;
            case 3 -> 0xFFD700;
            case 4 -> 0xAA4499;
            case 5 -> 0xFF7F00;
            case 6 -> 0x111111;
            default -> 0xFFFFFF;
        };
    }

    private static String highContrastDye(int faction) {
        return switch (faction) {
            case 0 -> "blue";
            case 1 -> "red";
            case 2 -> "cyan";
            case 3 -> "yellow";
            case 4 -> "purple";
            case 5 -> "orange";
            case 6 -> "black";
            default -> "white";
        };
    }
}
