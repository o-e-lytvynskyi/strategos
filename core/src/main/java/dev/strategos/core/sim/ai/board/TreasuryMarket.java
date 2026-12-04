package dev.strategos.core.sim.ai.board;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.AiView;
import java.util.List;

/** What the treasury reads of the world: the tick, the resources in order, the stock and what a standing item costs. */
public interface TreasuryMarket {
    long tick();

    List<String> resources();

    /** Its stock of resource number {@code r}, in thousandths. */
    long stock(int r);

    /** The cost per resource of a standing request's {@code item}, as category {@code category} reads it. */
    long[] cost(int category, String item);

    /** The market a view makes. */
    static TreasuryMarket of(AiView view) {
        List<String> resources = view.resources();
        return new TreasuryMarket() {
            @Override
            public long tick() {
                return view.tick();
            }

            @Override
            public List<String> resources() {
                return resources;
            }

            @Override
            public long stock(int r) {
                return view.stock(resources.get(r));
            }

            @Override
            public long[] cost(int category, String item) {
                long[] cost = new long[resources.size()];
                if (TreasuryTerms.tech(category)) {
                    TechDef tech = view.templates().tech(new TechId(item));
                    for (int r = 0; tech != null && r < cost.length; r++) {
                        cost[r] = view.cost(tech, resources.get(r));
                    }
                } else if (view.templates().byId(new TemplateId(item)) != null) {
                    for (int r = 0; r < cost.length; r++) {
                        cost[r] = view.cost(new TemplateId(item), resources.get(r));
                    }
                }
                return cost;
            }
        };
    }
}
