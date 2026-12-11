package dev.strategos.core.sim.diplomacy;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import java.util.Optional;

/**
 * An immutable authority view. A control grant authorizes orders, not treasury/research/queue visibility or shared
 * vision. Adapters must derive the issuer from an authenticated binding; ADMIN is a trusted server-only issuer.
 */
@CoreApi
public interface DiplomacyView {
    int factions();

    Optional<FactionSlot> factionOf(PlayerSlot player);

    int teamOf(FactionSlot faction);

    boolean teamsLocked();

    /** False if either faction is outside this match, including two equal absent factions. */
    boolean allied(FactionSlot first, FactionSlot second);

    /**
     * Whether factions {@code first} and {@code second} fight: in an open match one side's ENEMY stance is enough; else
     * "not allied", Gaia and absent factions included.
     */
    boolean hostile(int first, int second);

    /** Two present factions that are neither allied nor hostile: only an open match has them. */
    boolean neutral(int first, int second);

    /** Whether this match has a stance matrix (an open match). */
    boolean hasRelations();

    /** {@code from}'s own stance toward {@code to} ({@code SetRelation}'s ALLY, NEUTRAL or ENEMY); needs a matrix and two present factions. */
    int stance(int from, int to);

    /** Whether this match plays by teams or relations: locked teams or an open relation matrix, not the legacy free-for-all. */
    boolean teamPlay();

    /** Primary ownership or an explicit grant from an ally; absent participants never gain numeric authority. */
    boolean controls(PlayerSlot player, FactionSlot faction);
}
