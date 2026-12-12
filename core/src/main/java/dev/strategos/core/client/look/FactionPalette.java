package dev.strategos.core.client.look;

import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.FactionDyes;
import java.util.Objects;

/** Selected vanilla dye palette, with exact released appearance for legacy matches. */
public record FactionPalette(FactionPresentation presentation) {
    public FactionPalette {
        Objects.requireNonNull(presentation);
    }

    public boolean hasExplicitColour(int faction) {
        return faction >= 0
                && faction < presentation.styles().size()
                && presentation.style(faction).colour() >= 0;
    }

    public int colour(int faction) {
        return hasExplicitColour(faction)
                ? (0xFF000000 | FactionDyes.rgb(presentation.style(faction).colour()))
                : HudTheme.DEFAULT.faction(faction);
    }

    public String dyeName(int faction) {
        return hasExplicitColour(faction)
                ? FactionDyes.name(presentation.style(faction).colour())
                : FactionDyes.legacyName(faction);
    }

    /** Opaque ARGB faction colour under accessibility mode {@code mode}. */
    public int colour(int faction, PaletteMode mode) {
        Objects.requireNonNull(mode);
        return mode == PaletteMode.DEFAULT ? colour(faction) : mode.faction(faction);
    }

    /** Nearest vanilla dye name for shield banners under accessibility mode {@code mode}. */
    public String dyeName(int faction, PaletteMode mode) {
        Objects.requireNonNull(mode);
        return mode == PaletteMode.DEFAULT ? dyeName(faction) : mode.dyeName(faction);
    }
}
