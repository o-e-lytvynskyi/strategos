package dev.strategos.core.protocol;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.PlayerSlot;

/**
 * Recipient-specific command rights. Primary identity alone determines private data and fog. The relations the
 * recipient's faction stands in (MATCH-11): {@code alliedMask} its allies, {@code neutralMask} the factions neither
 * allied nor hostile to it (only an open match has them); every other faction is hostile. An {@code open} match has a
 * stance matrix: {@code allyStanceMask} and {@code enemyStanceMask} are the factions the recipient's faction itself
 * says ALLY and ENEMY to (NEUTRAL is neither), whatever they say back; both are 0 without a matrix.
 */
@CoreApi
public record PlayerAuthority(
        int matchId,
        PlayerSlot player,
        long tick,
        int primaryFaction,
        int controlMask,
        int alliedMask,
        int neutralMask,
        boolean open,
        int allyStanceMask,
        int enemyStanceMask) {
    private static final int ALL = 65535;

    /** On the wire the neutral mask's varint carries the open flag in this bit, so a match without a matrix keeps its form. */
    private static final int OPEN_BIT = 1 << 16;

    /** An authority of a match without a stance matrix. */
    public PlayerAuthority(
            int matchId,
            PlayerSlot player,
            long tick,
            int primaryFaction,
            int controlMask,
            int alliedMask,
            int neutralMask) {
        this(matchId, player, tick, primaryFaction, controlMask, alliedMask, neutralMask, false, 0, 0);
    }

    /** An authority of a match without neutral relations. */
    public PlayerAuthority(
            int matchId, PlayerSlot player, long tick, int primaryFaction, int controlMask, int alliedMask) {
        this(matchId, player, tick, primaryFaction, controlMask, alliedMask, 0, false, 0, 0);
    }

    public PlayerAuthority {
        if (matchId <= 0
                || tick < 0
                || (controlMask & ~ALL) != 0
                || (alliedMask & ~ALL) != 0
                || (neutralMask & ~ALL) != 0
                || (neutralMask & alliedMask) != 0
                || (allyStanceMask & ~ALL) != 0
                || (enemyStanceMask & ~ALL) != 0
                || (allyStanceMask & enemyStanceMask) != 0
                || (!open && (allyStanceMask | enemyStanceMask) != 0)) {
            throw new IllegalArgumentException("authority context or masks outside bounds");
        }
        if (player.isAdmin()) {
            if (primaryFaction != -1
                    || controlMask != 0
                    || alliedMask != 0
                    || neutralMask != 0
                    || allyStanceMask != 0
                    || enemyStanceMask != 0) {
                throw new IllegalArgumentException("an observer has no primary command authority");
            }
        } else if (primaryFaction < 0
                || primaryFaction >= 16
                || (controlMask & (1 << primaryFaction)) == 0
                || (controlMask & ~alliedMask) != 0) {
            throw new IllegalArgumentException("a participant needs its own primary bit and only allied control");
        }
    }

    public boolean controlsFaction(int faction) {
        return faction >= 0 && faction < 16 && (controlMask & (1 << faction)) != 0;
    }

    public boolean alliedFaction(int faction) {
        return faction >= 0 && faction < 16 && (alliedMask & (1 << faction)) != 0;
    }

    /** Whether {@code faction} is neither allied nor hostile to the recipient's faction. */
    public boolean neutralFaction(int faction) {
        return faction >= 0 && faction < 16 && (neutralMask & (1 << faction)) != 0;
    }

    /** Whether {@code faction} is at war with the recipient's faction: no one else's, neither allied nor neutral. */
    public boolean hostileFaction(int faction) {
        return faction >= 0
                && faction < 16
                && faction != primaryFaction
                && !alliedFaction(faction)
                && !neutralFaction(faction);
    }

    /** Tick-free equality for sending changes only; identity and the complete public authority are included. */
    public boolean sameAuthority(PlayerAuthority other) {
        return matchId == other.matchId
                && player.equals(other.player)
                && primaryFaction == other.primaryFaction
                && controlMask == other.controlMask
                && alliedMask == other.alliedMask
                && neutralMask == other.neutralMask
                && open == other.open
                && allyStanceMask == other.allyStanceMask
                && enemyStanceMask == other.enemyStanceMask;
    }

    public static final WireCodec<PlayerAuthority> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, PlayerAuthority value) {
            out.writeVarInt(value.matchId());
            WireCodecs.PLAYER_SLOT.write(out, value.player());
            out.writeVarLong(value.tick())
                    .writeZigZag(value.primaryFaction())
                    .writeVarInt(value.controlMask())
                    .writeVarInt(value.alliedMask())
                    .writeVarInt(value.neutralMask() | (value.open() ? OPEN_BIT : 0));
            if (value.open()) {
                out.writeVarInt(value.allyStanceMask()).writeVarInt(value.enemyStanceMask());
            }
        }

        @Override
        public PlayerAuthority read(WireReader in) {
            try {
                int matchId = in.readVarInt();
                PlayerSlot player = WireCodecs.PLAYER_SLOT.read(in);
                long tick = in.readVarLong();
                int primary = in.readZigZagInt();
                int control = in.readVarInt();
                int allied = in.readVarInt();
                int neutral = in.readVarInt(ALL | OPEN_BIT);
                boolean open = (neutral & OPEN_BIT) != 0;
                int ally = open ? in.readVarInt(ALL) : 0;
                int enemy = open ? in.readVarInt(ALL) : 0;
                return new PlayerAuthority(
                        matchId, player, tick, primary, control, allied, neutral & ALL, open, ally, enemy);
            } catch (IllegalArgumentException ex) {
                throw new WireException("invalid player authority: " + ex.getMessage());
            }
        }

        @Override
        public int maxSize() {
            return 5 + 1 + 9 + 1 + 3 + 3 + 3 + 3 + 3;
        }
    };
}
