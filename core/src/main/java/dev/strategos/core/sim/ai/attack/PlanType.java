package dev.strategos.core.sim.ai.attack;

import org.jspecify.annotations.Nullable;

/**
 * What an attack plan is for (M11 §2.6): the rush, the raid, the wave ({@link #ATTACK}) and the all-in. The shipped
 * script turns the rush off (M11 §1.6 row 21); the code is what a saved plan stores.
 */
public enum PlanType {
    /** Early and small, at the enemy's economy. */
    RUSH(0),
    /** A fast group at an exposed dropsite or field. */
    RAID(1),
    /** The announced wave at the enemy's nearest centre or building. */
    ATTACK(2),
    /** Everything but a home guard. */
    ALL_IN(3);

    private final int code;

    PlanType(int code) {
        this.code = code;
    }

    /** The number a saved plan stores for its type. */
    public int code() {
        return code;
    }

    /** The plan's id in the planner's table: one plan per type, so the type fixes it. */
    public int id() {
        return code + 1;
    }

    /** The type saved as {@code code}, null for a number no type has. */
    public static @Nullable PlanType of(int code) {
        for (PlanType t : values()) {
            if (t.code == code) {
                return t;
            }
        }
        return null;
    }
}
