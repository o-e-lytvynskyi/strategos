package dev.strategos.core.client.hud;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TechEffect;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TokenLists;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.FactionState;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Why a card's unit, building or tech button is unavailable: housing, limits, roster and build lists. Split out of {@link CommandCard} in M11 T2. */
final class CardGate {
    private CardGate() {}

    /** Whether the faction's free population holds a unit of {@code template}: its {@code Cost/population}. */
    static boolean houses(CommandCard.Input in, int template) {
        FactionState f = in.faction();
        ValuePath path = in.templates().valuePaths().byPath("Cost/population");
        double need = path == null ? Double.NaN : in.templates().value(template, path.id());
        return f == null || !(need > 0) || f.populationUsed() + need <= f.populationCap();
    }

    /** Whether the faction has as many buildings of {@code template} as its {@code Limit/count} allows (BLD-08). */
    static boolean atLimit(CommandCard.Input in, int template) {
        ValuePath path = in.templates().valuePaths().byPath("Limit/count");
        double limit = path == null ? Double.NaN : in.templates().value(template, path.id());
        if (!(limit > 0)) {
            return false;
        }
        int own = 0;
        for (BuildingState.Entry e : in.buildings()) {
            own += e.own() && e.template() == template ? 1 : 0;
        }
        return own >= limit;
    }

    /** Whether {@code civ}'s roster lacks template {@code template}; a null civilisation lacks nothing. */
    static boolean outside(@Nullable CivDef civ, TemplateSet templates, int template) {
        return civ != null
                && !civ.roster().hasTemplate(templates.byIndex(template).id());
    }

    /** What {@link #gate} returns for a building no list the faction can reach names. */
    static final String HIDDEN = "";

    /**
     * Why the faction's workers cannot place {@code template} yet (BLD-17, CMB-09): null when a selected builder's
     * {@code Builder/buildings} names it, or a tech the faction has researched added it; "Needs the Town phase" when a
     * phase not yet reached would add it; {@link #HIDDEN} when nothing does. A set with no build list gates nothing.
     */
    static @Nullable String gate(
            TemplateSet templates,
            @Nullable FactionState f,
            @Nullable CivDef civ,
            List<Integer> unitTemplates,
            int template) {
        if (outside(civ, templates, template)) {
            return HIDDEN; // the civilisation's roster lacks it (CIV-01)
        }
        ValuePath path = templates.tokenPaths().byPath("Builder/buildings");
        if (path == null) {
            return null;
        }
        String id = templates.byIndex(template).id().value();
        for (int t : unitTemplates) {
            if (templates.has(t) && templates.byIndex(t).classes().contains("Builder")) {
                List<Integer> researched = f == null ? List.of() : f.researched();
                if (TokenLists.effective(templates, t, "Builder/buildings", civ, researched)
                        .contains(id)) {
                    return null; // the base list, as the civilisation's bonuses and researched techs leave it
                }
            }
        }
        String reason = HIDDEN;
        for (TechDef tech : templates.techs()) {
            for (TechEffect e : tech.effects()) {
                if (e.op() != TechEffect.Op.TOKENS
                        || !path.path().equals(e.path())
                        || e.tokens() == null
                        || !List.of(e.tokens().trim().split("\\s+")).contains("+" + id)) {
                    continue;
                }
                if (f != null && f.researched().contains(tech.netIndex())) {
                    return null;
                }
                if (tech.isPhase()) {
                    String name = tech.id().value().substring(tech.id().value().indexOf('_') + 1);
                    reason = "Needs the " + Character.toUpperCase(name.charAt(0)) + name.substring(1) + " phase";
                } else if (HIDDEN.equals(reason)) {
                    reason = "Needs research";
                }
            }
        }
        return reason;
    }
}
