package dev.strategos.core.sim.order;

import org.jspecify.annotations.Nullable;

/**
 * What an order asks a unit to do, as the code its queue stores and the name a save uses. M1 has moves; M2 adds the
 * player's attack on a unit and attack-move to a place (ORD-04), the engagement a unit takes up itself: on an enemy it
 * noticed idle or walking and fighting, or on one that hit it (CMB-02), and following a commander in first person
 * (CAM-07); M3 adds fleeing from a blow (UNIT-04), gathering at a resource node (ECO-05) and building (BLD-03).
 */
public final class OrderKind {
    /** No order: an empty queue's current kind. */
    public static final int NONE = 0;

    public static final int MOVE = 1;
    /** The player's attack on a unit: chased until it dies or the order ends. */
    public static final int ATTACK = 2;
    /** Walking to a place, fighting the enemies met on the way. */
    public static final int ATTACK_MOVE = 3;
    /** An attack the unit took up itself, put before its orders: given up when the target leaves its sight. */
    public static final int ENGAGE = 4;
    /** Keeping a place behind a commander in first person (CAM-07), whose player slot the queue holds as the target. */
    public static final int FOLLOW = 5;
    /** Running from a blow (UNIT-04), put before the unit's orders, so it goes back to them once it is away. */
    public static final int FLEE = 6;
    /** Gathering at a resource node (ECO-05), whose id the queue holds as the target: carried back, then gathered again. */
    public static final int GATHER = 7;
    /** Building a foundation or a site (BLD-03), whose handle the queue holds as the target. */
    public static final int BUILD = 8;
    /** Burning a building with a torch (CMB-03), whose handle the queue holds as the target. */
    public static final int BURN = 9;
    /** Going into a building (BLD-16), whose handle the queue holds as the target: done once the unit is inside. */
    public static final int GARRISON = 10;
    /** Capturing a building (CMB-10), whose handle the queue holds as the target: done when it changes hands or is lost. */
    public static final int CAPTURE = 11;
    /**
     * Using an ability (UNIT-10): the queue's slot holds the ability's index in the template set, the target a unit it
     * is aimed at (0 for none) and the place a point it is aimed at (the user's own for an aimless one); done once it
     * has fired, or when it can no longer.
     */
    public static final int ABILITY = 12;
    /**
     * Keeping a place in a formation (ORD-06): the queue's target is the formation's id, its slot the unit's place in
     * it and its ground place where that place will be a moment from now; done when the unit leaves the formation.
     */
    public static final int FORMATION = 13;
    /**
     * Patrolling between points (ORD-07): walking each leg as an attack-move does and starting the next at its end,
     * for ever. The queue's anchors are the points, its slot the leg being walked and its place that leg's end.
     */
    public static final int PATROL = 14;
    /** Guarding a friendly unit or building (ORD-07), whose handle the queue holds as the target: done when it is gone or changes hands. */
    public static final int GUARD = 15;
    /**
     * Bombarding a ground cell (CMB-15): the order's anchor holds the cell's centre, its slot the cell's Y, and its place
     * the approach point the unit walks to (which starts at the cell's centre). Ground fire goes on until Stop or a new
     * order when it is the unit's last order; with another order queued behind it, it is done after one volley and the
     * queue advances.
     */
    public static final int ATTACK_GROUND = 16;
    /**
     * Taking a relic off the ground (MATCH-10): the order's place is the relic's cell centre, its slot the relic's id.
     * It is walked as a move is, and when the unit arrives it takes the relic if it still lies there, then the order is
     * done (failed when it could not).
     */
    public static final int PICK_UP = 17;
    /**
     * Running a trade route between two markets (ECO-13): the queue's target holds the far market's handle, its slot
     * the home market's. Never done by itself: it goes on until another order, a death or a market's loss ends it.
     */
    public static final int TRADE = 18;

    private OrderKind() {}

    /** The name a save gives an order of {@code kind}. */
    public static String name(int kind) {
        return switch (kind) {
            case MOVE -> "move";
            case ATTACK -> "attack";
            case ATTACK_MOVE -> "attack_move";
            case ENGAGE -> "engage";
            case FOLLOW -> "follow";
            case FLEE -> "flee";
            case GATHER -> "gather";
            case BUILD -> "build";
            case BURN -> "burn";
            case GARRISON -> "garrison";
            case CAPTURE -> "capture";
            case ABILITY -> "ability";
            case FORMATION -> "formation";
            case PATROL -> "patrol";
            case GUARD -> "guard";
            case ATTACK_GROUND -> "attack_ground";
            case PICK_UP -> "pick_up";
            case TRADE -> "trade";
            default -> throw new IllegalArgumentException("no order kind " + kind);
        };
    }

    /** The kind a save names {@code name}, or null for any other name. */
    public static @Nullable Integer of(String name) {
        return switch (name) {
            case "move" -> MOVE;
            case "attack" -> ATTACK;
            case "attack_move" -> ATTACK_MOVE;
            case "engage" -> ENGAGE;
            case "follow" -> FOLLOW;
            case "flee" -> FLEE;
            case "gather" -> GATHER;
            case "build" -> BUILD;
            case "burn" -> BURN;
            case "garrison" -> GARRISON;
            case "capture" -> CAPTURE;
            case "ability" -> ABILITY;
            case "formation" -> FORMATION;
            case "patrol" -> PATROL;
            case "guard" -> GUARD;
            case "attack_ground" -> ATTACK_GROUND;
            case "pick_up" -> PICK_UP;
            case "trade" -> TRADE;
            default -> null;
        };
    }

    /** Whether an order of {@code kind} attacks a unit, which its queue holds as the order's target. */
    public static boolean attacks(int kind) {
        return kind == ATTACK || kind == ENGAGE;
    }

    /**
     * Whether an order of {@code kind} holds a target: the unit it attacks, the player slot it follows, the unit it
     * flees from, the node it gathers at, the building it builds, burns, captures or goes into, the formation it keeps a place in, the charge it guards, or the far market it trades with.
     */
    public static boolean targets(int kind) {
        return attacks(kind)
                || kind == FOLLOW
                || kind == FLEE
                || kind == GATHER
                || kind == BUILD
                || kind == BURN
                || kind == GARRISON
                || kind == CAPTURE
                || kind == ABILITY
                || kind == FORMATION
                || kind == GUARD
                || kind == TRADE;
    }
}
