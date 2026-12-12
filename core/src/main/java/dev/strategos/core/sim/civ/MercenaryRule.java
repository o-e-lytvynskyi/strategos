package dev.strategos.core.sim.civ;

import com.google.gson.JsonObject;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.econ.EconomyRules;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The immutable hiring contract and per-kill income for a faction. The data names a match {@code resource},
 * a {@code bounty} per hostile kill and {@code hires} with a {@code building}, {@code unit}, {@code cost} and
 * training {@code ticks} each. Data gives costs in whole units, converted to thousandths for the treasury.
 */
public record MercenaryRule(String resource, long bounty, List<Hire> hires) {
    static final MercenaryRule DEFAULT = new MercenaryRule("", 0, List.of());

    public MercenaryRule {
        hires = List.copyOf(hires);
    }

    public record Hire(TemplateId building, TemplateId unit, long cost, int ticks) {}

    static MercenaryRule decode(JsonObject params) {
        String resource = RuleParams.string(params, "resource", "");
        if (!resource.matches("[a-z0-9_]+")) {
            throw new RuleFactory.BadParams("/params/resource: expected a resource name");
        }
        long bounty = RuleParams.positiveInteger(params, "bounty") * Amount.UNIT;
        List<Hire> hires = new ArrayList<>();
        var units = new LinkedHashSet<TemplateId>();
        for (var entry : RuleParams.objects(params, "hires")) {
            var building = new TemplateId(RuleParams.string(entry, "building", ""));
            var unit = new TemplateId(RuleParams.string(entry, "unit", ""));
            if (!units.add(unit)) {
                throw new RuleFactory.BadParams("each mercenary unit must be distinct");
            }
            hires.add(new Hire(
                    building,
                    unit,
                    RuleParams.positiveInteger(entry, "cost") * Amount.UNIT,
                    RuleParams.positiveInteger(entry, "ticks")));
        }
        return new MercenaryRule(resource, bounty, hires);
    }

    @Nullable String problem(CivDef civ, TemplateSet set, EconomyRules economy) {
        if (hires.isEmpty()) {
            return null;
        }
        if (economy.indexOf(resource) < 0) {
            return "unknown premium resource " + resource;
        }
        var roster = civ.roster();
        for (Hire hire : hires) {
            var building = set.byId(hire.building());
            var unit = set.byId(hire.unit());
            if (building == null
                    || !building.isBuilding()
                    || unit == null
                    || unit.isBuilding()
                    || !roster.hasTemplate(hire.building())
                    || !roster.hasTemplate(hire.unit())) {
                return "expected a roster building and unit for mercenary hire " + hire;
            }
        }
        return null;
    }

    int hints() {
        return hires.isEmpty() ? 0 : AiHint.MERCENARIES.mask();
    }

    public boolean premium(String resourceName) {
        return resource.equals(resourceName);
    }

    public @Nullable Hire hire(TemplateId unit) {
        for (Hire hire : hires) {
            if (hire.unit().equals(unit)) {
                return hire;
            }
        }
        return null;
    }

    /** Called once from the authoritative hostile-victim death path. */
    public void reward(MatchState s, int faction) {
        if (bounty != 0) {
            int index = s.config().rules().economy().indexOf(resource);
            s.treasury().loot(faction, index, bounty);
        }
    }
}
