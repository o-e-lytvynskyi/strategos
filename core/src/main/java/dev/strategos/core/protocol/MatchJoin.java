package dev.strategos.core.protocol;

import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.MatchConfig;
import java.util.ArrayList;
import java.util.List;

/**
 * The {@code match_join} payload: the match a player now sits in, its space (the origin's block, its size and its
 * vertical band), faction count, authenticated player/primary/control view, canonical rules JSON and, appended and
 * optional (CIV-01), each faction's civilisation id in faction order: empty means every faction plays the default.
 */
@CoreApi
public record MatchJoin(
        int matchId,
        int originX,
        int originY,
        int originZ,
        int sizeX,
        int sizeZ,
        int minY,
        int maxY,
        int factions,
        PlayerSlot slot,
        String rules,
        PlayerAuthority authority,
        List<String> civs) {
    /** UTF-8 bytes of the rules' JSON. */
    public static final int RULES_BYTES = 3_072;

    /** UTF-8 bytes of one civilisation id. */
    public static final int CIV_BYTES = CivId.MAX_BYTES;

    public MatchJoin {
        int allowed = factions >= 16 ? 65535 : factions <= 0 ? 0 : (1 << factions) - 1;
        if (authority.matchId() != matchId
                || !authority.player().equals(slot)
                || authority.primaryFaction() >= factions
                || ((authority.controlMask()
                                        | authority.alliedMask()
                                        | authority.neutralMask()
                                        | authority.allyStanceMask()
                                        | authority.enemyStanceMask())
                                & ~allowed)
                        != 0) {
            throw new IllegalArgumentException("joined authority differs from its player, match or faction bounds");
        }
        civs = List.copyOf(civs);
        if (civs.size() > MatchConfig.MAX_FACTIONS) {
            throw new IllegalArgumentException("a join of " + civs.size() + " civilisations");
        }
    }

    /** A join whose factions all play the default civilisation. */
    public MatchJoin(
            int matchId,
            int originX,
            int originY,
            int originZ,
            int sizeX,
            int sizeZ,
            int minY,
            int maxY,
            int factions,
            PlayerSlot slot,
            String rules,
            PlayerAuthority authority) {
        this(matchId, originX, originY, originZ, sizeX, sizeZ, minY, maxY, factions, slot, rules, authority, List.of());
    }

    /** Legacy identity-only fixture constructor, with civilisations. Production joins supply authority explicitly. */
    public MatchJoin(
            int matchId,
            int originX,
            int originY,
            int originZ,
            int sizeX,
            int sizeZ,
            int minY,
            int maxY,
            int factions,
            PlayerSlot slot,
            String rules,
            List<String> civs) {
        this(
                matchId,
                originX,
                originY,
                originZ,
                sizeX,
                sizeZ,
                minY,
                maxY,
                factions,
                slot,
                rules,
                identity(matchId, slot),
                civs);
    }

    /** Legacy identity-only fixture constructor. Production joins supply authenticated authority explicitly. */
    public MatchJoin(
            int matchId,
            int originX,
            int originY,
            int originZ,
            int sizeX,
            int sizeZ,
            int minY,
            int maxY,
            int factions,
            PlayerSlot slot,
            String rules) {
        this(matchId, originX, originY, originZ, sizeX, sizeZ, minY, maxY, factions, slot, rules, List.of());
    }

    private static PlayerAuthority identity(int matchId, PlayerSlot slot) {
        return new PlayerAuthority(
                matchId,
                slot,
                0,
                slot.isAdmin() ? -1 : slot.value(),
                slot.isAdmin() ? 0 : 1 << slot.value(),
                slot.isAdmin() ? 0 : 1 << slot.value());
    }

    public int primaryFaction() {
        return authority.primaryFaction();
    }

    public boolean controlsFaction(int faction) {
        return authority.controlsFaction(faction);
    }

    public boolean alliedFaction(int faction) {
        return authority.alliedFaction(faction);
    }

    /** Whether {@code faction} is at war with this player's faction (MATCH-11): the HUD's hostile colour. */
    public boolean hostileFaction(int faction) {
        return authority.hostileFaction(faction);
    }

    public boolean neutralFaction(int faction) {
        return authority.neutralFaction(faction);
    }

    /** Faction {@code faction}'s civilisation: its entry, or the default when none is listed. */
    public CivId civ(int faction) {
        return faction >= 0 && faction < civs.size() ? new CivId(civs.get(faction)) : CivId.DEFAULT;
    }

    /** Permission updates cannot rebind a join or restore a stale grant. A rejoin supplies a new initial context. */
    public MatchJoin withAuthority(PlayerAuthority next) {
        int allowed = factions >= 16 ? 65535 : factions <= 0 ? 0 : (1 << factions) - 1;
        if (next.matchId() != matchId
                || !next.player().equals(slot)
                || next.tick() <= authority.tick()
                || next.primaryFaction() != primaryFaction()
                || ((next.controlMask()
                                        | next.alliedMask()
                                        | next.neutralMask()
                                        | next.allyStanceMask()
                                        | next.enemyStanceMask())
                                & ~allowed)
                        != 0) return this;
        return new MatchJoin(
                matchId, originX, originY, originZ, sizeX, sizeZ, minY, maxY, factions, slot, rules, next, civs);
    }

    public static final WireCodec<MatchJoin> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, MatchJoin value) {
            out.writeVarInt(value.matchId());
            out.writeZigZag(value.originX());
            out.writeZigZag(value.originY());
            out.writeZigZag(value.originZ());
            out.writeVarInt(value.sizeX());
            out.writeVarInt(value.sizeZ());
            out.writeZigZag(value.minY());
            out.writeZigZag(value.maxY());
            out.writeVarInt(value.factions());
            WireCodecs.PLAYER_SLOT.write(out, value.slot());
            out.writeString(value.rules(), RULES_BYTES);
            PlayerAuthority.WIRE.write(out, value.authority());
            if (!value.civs().isEmpty()) { // appended: a join with no civilisations is as it was
                out.writeVarInt(value.civs().size());
                for (String civ : value.civs()) {
                    out.writeString(civ, CIV_BYTES);
                }
            }
        }

        @Override
        public MatchJoin read(WireReader in) {
            try {
                return new MatchJoin(
                        in.readVarInt(),
                        in.readZigZagInt(),
                        in.readZigZagInt(),
                        in.readZigZagInt(),
                        in.readVarInt(),
                        in.readVarInt(),
                        in.readZigZagInt(),
                        in.readZigZagInt(),
                        in.readVarInt(),
                        WireCodecs.PLAYER_SLOT.read(in),
                        in.readString(RULES_BYTES),
                        PlayerAuthority.WIRE.read(in),
                        readCivs(in));
            } catch (IllegalArgumentException ex) {
                throw new WireException("invalid joined authority: " + ex.getMessage());
            }
        }

        @Override
        public int maxSize() {
            return 9 * 5
                    + WireCodecs.PLAYER_SLOT.maxSize()
                    + 2
                    + RULES_BYTES
                    + PlayerAuthority.WIRE.maxSize()
                    + 1
                    + MatchConfig.MAX_FACTIONS * (1 + CIV_BYTES);
        }
    };

    /** An id that is none reads as the default, so a corrupt entry cannot fail the join. */
    private static String safe(String id) {
        try {
            return new CivId(id).value();
        } catch (IllegalArgumentException e) {
            return CivId.DEFAULT.value();
        }
    }

    private static List<String> readCivs(WireReader in) {
        if (in.remaining() == 0) {
            return List.of();
        }
        int n = in.readVarInt(MatchConfig.MAX_FACTIONS);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(safe(in.readString(CIV_BYTES)));
        }
        return out;
    }
}
