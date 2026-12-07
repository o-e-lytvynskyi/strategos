package dev.strategos.core.sim.nav;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a {@link PathJob} found for one request: its status, the waypoints, and the expansions it spent; for a group's
 * request (PATH-09), also each member's own path, built from the group's ({@link GroupPaths}); when the route crosses
 * non-resident summary pages (PATH-13), also the first {@link CoarseStretch}.
 */
public record PathResult(
        int requestId,
        PathStatus status,
        PathStore.Waypoints waypoints,
        int expansions,
        List<MemberPath> members,
        @Nullable CoarseStretch coarse) {
    public PathResult {
        members = List.copyOf(members);
    }

    /** A result without a coarse stretch. */
    public PathResult(
            int requestId, PathStatus status, PathStore.Waypoints waypoints, int expansions, List<MemberPath> members) {
        this(requestId, status, waypoints, expansions, members, null);
    }

    /** A single unit's result without a coarse stretch. */
    public PathResult(int requestId, PathStatus status, PathStore.Waypoints waypoints, int expansions) {
        this(requestId, status, waypoints, expansions, List.of(), null);
    }
}
