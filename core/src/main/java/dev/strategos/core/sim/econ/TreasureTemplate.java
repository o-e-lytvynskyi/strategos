package dev.strategos.core.sim.econ;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.TreasureContent;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TemplateId;
import org.jspecify.annotations.Nullable;

/** A neutral map reward. Resolve against this match's resource catalogue and freeze at spawn. */
@CoreApi
public final class TreasureTemplate {
    private TreasureTemplate() {}

    @CoreApi
    public record Definition(int resource, long amount, String block) {}

    public static @Nullable Definition resolve(TemplateSet set, EconomyRules economy, TemplateId id) {
        var t = set.byId(id);
        var amount = set.valuePaths().byPath("Treasure/amount");
        var resource = set.tokenPaths().byPath("Treasure/resource");
        var block = set.tokenPaths().byPath("Treasure/block");
        if (t == null || amount == null || resource == null || block == null) return null;
        int i = t.netIndex();
        double units = set.value(i, amount.id());
        String name = set.text(i, resource.id());
        String marker = set.text(i, block.id());
        int r = name == null ? -1 : economy.indexOf(name);
        long fixed = Amount.of(units);
        return r < 0
                        || fixed <= 0
                        || !(units <= TreasureContent.MAX_UNITS)
                        || marker == null
                        || !TreasureContent.validBlock(marker)
                ? null
                : new Definition(r, fixed, marker);
    }
}
