package dev.strategos.core.client.hud;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import java.util.List;

/**
 * The command card's attack-ground button (CMB-15): for a selection with a unit that has a ranged attack and a deploy,
 * the siege engines that pack and unpack. A click arms the targeting, whose click sends the order to those units.
 */
public final class GroundFireCard {
    /** The cell the button takes: the fourth ability cell, so at most three abilities show when it does. */
    static final int SLOT = 4;

    private GroundFireCard() {}

    /** Whether units of template {@code netIndex} have {@code Attack/Ranged} and {@code Deploy}. */
    public static boolean canFire(TemplateSet templates, int netIndex) {
        ValuePath range = templates.valuePaths().byPath(CorePaths.RANGED_RANGE);
        ValuePath pack = templates.valuePaths().byPath(CorePaths.DEPLOY_PACK_TICKS);
        return range != null
                && pack != null
                && templates.has(netIndex)
                && templates.value(netIndex, range.id()) > 0
                && !Double.isNaN(templates.value(netIndex, pack.id()));
    }

    /** Whether the card offers the button for units of {@code unitTemplates}, one entry for each selected unit. */
    static boolean offered(TemplateSet templates, List<Integer> unitTemplates) {
        for (int t : unitTemplates) {
            if (canFire(templates, t)) {
                return true;
            }
        }
        return false;
    }

    static CommandCard.Button button() {
        return new CommandCard.Button(CommandCard.Kind.ATTACK_GROUND, SLOT, -1, List.of(), true);
    }
}
