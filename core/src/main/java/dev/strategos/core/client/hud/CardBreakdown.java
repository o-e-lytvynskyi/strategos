package dev.strategos.core.client.hud;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import java.util.ArrayList;
import java.util.List;

/** A template's tooltip breakdown (UI-08, DATA-02). Split out of {@link CommandCard} in M11 T2. */
public final class CardBreakdown {
    private CardBreakdown() {}

    /** One line of a template's breakdown (DATA-02): its label, the value path read, the value in the set. */
    public record Line(String label, String path, double value) {}

    /**
     * Template {@code template}'s breakdown for a tooltip (UI-08, DATA-02): the values a player weighs, read from the
     * set as the server's {@code StatService} reads a faction's template with no modifier: hit points, the melee blow by
     * damage type, the armour, the walk speed in blocks a second, the build or training time, population and housing.
     * Values the template has not are left out.
     */
    public static List<Line> of(TemplateSet templates, int template) {
        List<Line> out = new ArrayList<>();
        line(out, templates, template, "Health", "Health/max", 1);
        line(out, templates, template, "Hack", "Attack/Melee/hack", 1);
        line(out, templates, template, "Pierce", "Attack/Melee/pierce", 1);
        line(out, templates, template, "Crush", "Attack/Melee/crush", 1);
        if (hasRanged(templates, template)) {
            line(out, templates, template, "Hack, ranged", CorePaths.RANGED_HACK, 1);
            line(out, templates, template, "Pierce, ranged", CorePaths.RANGED_PIERCE, 1);
            line(out, templates, template, "Crush, ranged", CorePaths.RANGED_CRUSH, 1);
            line(out, templates, template, "Fire, ranged", CorePaths.RANGED_FIRE, 1);
            line(out, templates, template, "Range, blocks", CorePaths.RANGED_RANGE, 1);
            line(out, templates, template, "High ground, % range a block", CorePaths.HIGH_RANGE, 100);
            line(out, templates, template, "High ground, % damage a block", CorePaths.HIGH_DAMAGE, 100);
            line(out, templates, template, "High ground, up to blocks", CorePaths.HIGH_MAX, 1);
        }
        line(out, templates, template, "Armour, hack", "Resistance/hack", 1);
        line(out, templates, template, "Armour, pierce", "Resistance/pierce", 1);
        line(out, templates, template, "Armour, crush", "Resistance/crush", 1);
        line(out, templates, template, "Speed, blocks a second", "UnitMotion/walkSpeed", 20);
        line(out, templates, template, "Time, seconds", "Cost/time", 1);
        line(out, templates, template, "Population", "Cost/population", 1);
        line(out, templates, template, "Houses", "Housing/capacity", 1);
        return out;
    }

    /** Whether the template has a ranged weapon: a positive range and some ranged damage. */
    private static boolean hasRanged(TemplateSet templates, int template) {
        if (!(value(templates, template, CorePaths.RANGED_RANGE) > 0)) return false;
        return value(templates, template, CorePaths.RANGED_HACK) > 0
                || value(templates, template, CorePaths.RANGED_PIERCE) > 0
                || value(templates, template, CorePaths.RANGED_CRUSH) > 0
                || value(templates, template, CorePaths.RANGED_FIRE) > 0;
    }

    private static double value(TemplateSet templates, int template, String path) {
        ValuePath p = templates.valuePaths().byPath(path);
        return p == null || !templates.has(template) ? Double.NaN : templates.value(template, p.id());
    }

    private static void line(
            List<Line> out, TemplateSet templates, int template, String label, String path, double unit) {
        ValuePath p = templates.valuePaths().byPath(path);
        double v = p == null || !templates.has(template) ? Double.NaN : templates.value(template, p.id());
        if (Double.isFinite(v) && v != 0) {
            out.add(new Line(label, path, v * unit));
        }
    }
}
