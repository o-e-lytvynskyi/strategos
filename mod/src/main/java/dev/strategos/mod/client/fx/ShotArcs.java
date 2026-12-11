package dev.strategos.mod.client.fx;

import dev.strategos.core.client.fx.ShotArc;
import dev.strategos.core.protocol.Fx;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The shots in flight on this client (CMB-04): a launch {@code fx} event starts an arc, its landing time or the
 * matching impact event (same two ends) ends it, and a different match, the match's end or a logout clears them all.
 * At most {@value #CAP} at once, the oldest dropped first. Client thread only, no Minecraft types.
 */
public final class ShotArcs {
    public static final int CAP = 512;

    /**
     * A shot in flight: its path in world coordinates, the event's ends for matching, its times and its splash radius
     * in blocks, 0 for an arrow; a shot with a splash is a boulder (CMB-15).
     */
    public record Flight(ShotArc arc, Fx.Event ends, long launchTime, int flightTicks, int splashRadius) {
        /** The fraction of the flight done at {@code time} (game ticks and a part), unclamped. */
        public double fraction(double time) {
            return (time - launchTime) / flightTicks;
        }
    }

    /** How long past its landing time a boulder waits for its impact event, in ticks. */
    private static final int IMPACT_GRACE = 100;

    private final ArrayDeque<Flight> flights = new ArrayDeque<>();
    private final ArrayDeque<Flight> boulders = new ArrayDeque<>(); // the splash shots, kept until their impact
    private int match = Integer.MIN_VALUE;

    /** An arrow's launch of {@code matchId}, its ends offset by the match's origin, seen at client time {@code now}. */
    public void launch(int matchId, Fx.Event e, double originX, double originY, double originZ, long now) {
        launch(matchId, e, originX, originY, originZ, now, 0);
    }

    /** As above for a shot with a splash of {@code splashRadius} blocks, 0 for an arrow. */
    public void launch(
            int matchId, Fx.Event e, double originX, double originY, double originZ, long now, int splashRadius) {
        if (matchId != match) {
            clear();
            match = matchId;
        }
        if (flights.size() >= CAP) {
            flights.removeFirst();
        }
        Flight flight = new Flight(
                new ShotArc(
                        originX + e.x8() / 8.0,
                        originY + e.y8() / 8.0,
                        originZ + e.z8() / 8.0,
                        originX + e.toX8() / 8.0,
                        originY + e.toY8() / 8.0,
                        originZ + e.toZ8() / 8.0),
                e,
                now,
                e.flightTicks(),
                splashRadius);
        flights.addLast(flight);
        if (splashRadius > 0) {
            if (boulders.size() >= CAP) {
                boulders.removeFirst();
            }
            boulders.addLast(flight);
        }
    }

    /**
     * An impact of {@code matchId}: ends the oldest arc with the same two ends, if one is still in the air, and returns
     * the splash radius of the oldest boulder with those ends, 0 for an arrow or one not seen launched.
     */
    public int impact(int matchId, Fx.Event e) {
        if (matchId != match) {
            return 0;
        }
        takeMatching(flights, e);
        Flight boulder = takeMatching(boulders, e);
        return boulder == null ? 0 : boulder.splashRadius();
    }

    private static @Nullable Flight takeMatching(ArrayDeque<Flight> from, Fx.Event e) {
        for (Iterator<Flight> it = from.iterator(); it.hasNext(); ) {
            Flight flight = it.next();
            Fx.Event ends = flight.ends();
            if (ends.x8() == e.x8()
                    && ends.y8() == e.y8()
                    && ends.z8() == e.z8()
                    && ends.toX8() == e.toX8()
                    && ends.toY8() == e.toY8()
                    && ends.toZ8() == e.toZ8()) {
                it.remove();
                return flight;
            }
        }
        return null;
    }

    /** The match's end, a logout or a new match. */
    public void clear() {
        flights.clear();
        boulders.clear();
        match = Integer.MIN_VALUE;
    }

    /** The match whose arcs are held; a join of another match clears them. */
    public void joined(int matchId) {
        if (matchId != match) {
            clear();
            match = matchId;
        }
    }

    /** Drops the arcs landed by client time {@code now} and returns those still in flight, oldest first. */
    public List<Flight> active(long now) {
        flights.removeIf(f -> now >= f.launchTime() + f.flightTicks());
        boulders.removeIf(f -> now >= f.launchTime() + f.flightTicks() + IMPACT_GRACE);
        return new ArrayList<>(flights);
    }

    public int size() {
        return flights.size();
    }
}
