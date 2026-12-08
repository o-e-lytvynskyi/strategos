package dev.strategos.core.sim;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.sim.nav.MobilityClass;
import dev.strategos.core.sim.nav.PageSummary;
import org.jspecify.annotations.Nullable;

/**
 * Persisted {@link PageSummary} entries by page index and mobility class, for restoring evicted pages of an
 * open-world match. A page whose summary is missing or does not match the saved hash becomes unpublished until the
 * adapter re-captures it.
 */
@CoreApi
@FunctionalInterface
public interface SummarySource {
    SummarySource NONE = (page, mobility) -> null;

    @Nullable PageSummary summary(int page, MobilityClass mobility);
}
