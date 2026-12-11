package dev.strategos.core.sim.diplomacy;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.PlayerSlot;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Immutable core authority state, updated by the match's single writer. Mutation methods return a new state;
 * previous views remain valid snapshots. All iteration is by faction/player slot, never insertion order.
 *
 * <p>Bindings are setup authority, not connection status: disconnecting does not unbind a seat. The caller must
 * authenticate setup/grant intents. A grantor can delegate only its primary faction, never an inherited grant.
 * MatchState owns the current immutable value; journaled setup and schema 4 preserve it. Asset command authority,
 * private-query routing and UUID roster integration retain their separate M7 T8/T9/T5 gates.
 *
 * <p>An open match (MATCH-11) also carries a relation matrix: faction {@code a}'s stance toward {@code b}, ALLY,
 * NEUTRAL or ENEMY. A pair is hostile when either side's stance is ENEMY, allied when both are ALLY, else neutral.
 * Locked and legacy states have no matrix: they are saved and hashed as before and answer from their teams.
 */
@CoreApi
public final class DiplomacyState implements DiplomacyView {
    private static final int SEATS = FactionSlot.MAX + 1;
    private static final int UNBOUND = -1;
    /** A stance toward a faction: allied, neither (no automatic fighting), or at war. */
    public static final int ALLY = 0;

    public static final int NEUTRAL = 1;
    public static final int ENEMY = 2;
    private static final long RELATIONS_TAG = 0x52454c4154494f4eL; // RELATION

    private final int[] teams;
    private final int[] enemyMasks;
    private final int @Nullable [] stances; // a's stance toward b at a * factions + b; null: locked or legacy
    private final int[]
            hostileMasks; // per faction, the factions hostile to it; the teams' enemy masks without a matrix
    private final int[] allyMasks; // per faction, itself and the factions allied to it
    private final int[] bindings;
    private final int[] grants; // receiving player -> bitset of granting factions
    private final boolean locked;
    private final boolean legacyIdentity;

    /** Creates configured factions with distinct teams and no player bindings, including no implicit identity map. */
    public DiplomacyState(int factions) {
        if (factions < 1 || factions > SEATS) {
            throw new IllegalArgumentException("factions outside 1.." + SEATS);
        }
        teams = new int[factions];
        for (int f = 0; f < factions; f++) {
            teams[f] = f;
        }
        enemyMasks = enemyMasks(teams);
        stances = null;
        hostileMasks = enemyMasks;
        allyMasks = allyMasks(enemyMasks);
        bindings = new int[SEATS];
        Arrays.fill(bindings, UNBOUND);
        grants = new int[SEATS];
        locked = false;
        legacyIdentity = false;
    }

    private DiplomacyState(int[] teams, int[] bindings, int[] grants, boolean locked, int @Nullable [] stances) {
        this.teams = teams;
        enemyMasks = enemyMasks(teams);
        this.stances = stances;
        if (stances == null) {
            hostileMasks = enemyMasks;
            allyMasks = allyMasks(enemyMasks);
        } else {
            hostileMasks = new int[teams.length];
            allyMasks = new int[teams.length];
            int n = teams.length;
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < n; b++) {
                    if (a == b) {
                        allyMasks[a] |= 1 << b;
                    } else if (stances[a * n + b] == ENEMY || stances[b * n + a] == ENEMY) {
                        hostileMasks[a] |= 1 << b;
                    } else if (stances[a * n + b] == ALLY && stances[b * n + a] == ALLY) {
                        allyMasks[a] |= 1 << b;
                    }
                }
            }
        }
        this.bindings = bindings;
        this.grants = grants;
        this.locked = locked;
        legacyIdentity = stances == null && legacyIdentity(teams, bindings, grants, locked);
    }

    private static int[] allyMasks(int[] enemyMasks) {
        int all = (1 << enemyMasks.length) - 1;
        int[] result = new int[enemyMasks.length];
        for (int f = 0; f < result.length; f++) result[f] = all & ~enemyMasks[f];
        return result;
    }

    /** Explicit migration/default setup for the legacy one-player-per-faction authority model. */
    public static DiplomacyState identity(int factions) {
        DiplomacyState state = new DiplomacyState(factions);
        for (int f = 0; f < factions; f++) {
            state = state.bind(new PlayerSlot(f), new FactionSlot(f));
        }
        return state;
    }

    @Override
    public int factions() {
        return teams.length;
    }

    @Override
    public Optional<FactionSlot> factionOf(PlayerSlot player) {
        int faction = primaryFaction(player);
        return faction == UNBOUND ? Optional.empty() : Optional.of(new FactionSlot(faction));
    }

    @Override
    public int teamOf(FactionSlot faction) {
        return teams[requireFaction(faction)];
    }

    @Override
    public boolean teamsLocked() {
        return locked;
    }

    @Override
    public boolean allied(FactionSlot first, FactionSlot second) {
        return alliedFactions(first.value(), second.value());
    }

    /** Primitive kernel query; absent factions, including Gaia, are never allies. */
    public boolean alliedFactions(int first, int second) {
        if (first < 0 || second < 0 || first >= factions() || second >= factions()) return false;
        return stances == null ? teams[first] == teams[second] : (allyMasks[first] & (1 << second)) != 0;
    }

    @Override
    public boolean hostile(int first, int second) {
        if (first < 0 || second < 0 || first >= factions() || second >= factions()) return true; // as "not allied"
        return stances == null ? teams[first] != teams[second] : (hostileMasks[first] & (1 << second)) != 0;
    }

    @Override
    public boolean neutral(int first, int second) {
        return stances != null
                && first >= 0
                && second >= 0
                && first < factions()
                && second < factions()
                && ((hostileMasks[first] | allyMasks[first]) & (1 << second)) == 0;
    }

    @Override
    public boolean teamPlay() {
        return locked || stances != null;
    }

    /** Whether this match has a relation matrix (an open match). */
    @Override
    public boolean hasRelations() {
        return stances != null;
    }

    /** {@code from}'s own stance toward {@code to} (ALLY, NEUTRAL or ENEMY); needs a matrix and two present factions. */
    @Override
    public int stance(int from, int to) {
        int[] matrix = Objects.requireNonNull(stances, "no relation matrix");
        return matrix[requireIndex(from) * factions() + requireIndex(to)];
    }

    /** The opponents of a configured faction: hostile ones in an open match. An absent source has no team. */
    public int enemyMask(int faction) {
        return faction >= 0 && faction < teams.length ? hostileMasks[faction] : (1 << teams.length) - 1;
    }

    /** Whether every two factions of {@code mask} (bit {@code f} for faction {@code f}) are allied: one coalition. */
    public boolean pairwiseAllied(int mask) {
        for (int a = 0; a < teams.length; a++) {
            if ((mask & (1 << a)) != 0 && (mask & ~allyMasks[a] & ((1 << teams.length) - 1)) != 0) return false;
        }
        return (mask >>> teams.length) == 0;
    }

    /**
     * The largest set of factions of {@code candidates} that, with {@code holder}, are all allied to each other, as a
     * mask without the holder: on a tie the one with the lowest faction indices (the first found by taking each
     * candidate, lowest first, before leaving it out).
     */
    public int largestCoalition(int holder, int candidates) {
        int pool = candidates & allyMask(holder) & ~(1 << holder);
        int[] best = {0};
        extend(holder, pool, 0, 1 << holder, 0, best);
        return best[0];
    }

    private void extend(int holder, int pool, int from, int chosen, int count, int[] best) {
        if (count > Integer.bitCount(best[0])) best[0] = chosen & ~(1 << holder);
        for (int f = from; f < teams.length; f++) {
            if ((pool & (1 << f)) != 0 && (chosen & ~allyMasks[f]) == 0) {
                extend(holder, pool, f + 1, chosen | (1 << f), count + 1, best);
            }
        }
    }

    /** The faction itself and the factions allied to it (mutual ALLY in an open match). */
    public int allyMask(int faction) {
        return faction >= 0 && faction < teams.length ? allyMasks[faction] : 0;
    }

    private static int[] enemyMasks(int[] teams) {
        int[] allies = new int[SEATS];
        for (int f = 0; f < teams.length; f++) allies[teams[f]] |= 1 << f;
        int all = (1 << teams.length) - 1;
        int[] result = new int[teams.length];
        for (int f = 0; f < teams.length; f++) result[f] = all & ~allies[teams[f]];
        return result;
    }

    /** Allocation-free primary-faction query; admin and unbound players have no primary faction. */
    public int primaryFaction(PlayerSlot player) {
        return player.isAdmin() ? UNBOUND : bindings[player.value()];
    }

    /** Lowest bound primary controller, or -1. AI never impersonates a numeric faction seat. */
    public int firstPrimaryPlayer(int faction) {
        if (faction < 0 || faction >= factions()) return UNBOUND;
        for (int p = 0; p < SEATS; p++) {
            if (bindings[p] == faction) return p;
        }
        return UNBOUND;
    }

    @Override
    public boolean controls(PlayerSlot player, FactionSlot faction) {
        return controlsFaction(player, faction.value());
    }

    /** Allocation-free command authority. Gaia and absent factions remain outside diplomacy. */
    public boolean controlsFaction(PlayerSlot player, int faction) {
        if (faction < 0 || faction >= factions()) return false;
        if (player.isAdmin()) return true;
        int primary = primaryFaction(player);
        return primary != UNBOUND && (primary == faction || (grants[player.value()] & (1 << faction)) != 0);
    }

    public DiplomacyState withTeam(FactionSlot faction, int team) {
        int f = requireFaction(faction);
        if (team < 0 || team >= SEATS) {
            throw new IllegalArgumentException("team outside 0.." + FactionSlot.MAX);
        }
        if (teams[f] == team) {
            return this;
        }
        if (locked || stances != null) {
            throw new IllegalStateException("teams are locked");
        }
        int[] nextTeams = teams.clone();
        nextTeams[f] = team;
        return normalized(nextTeams, bindings, grants, locked, null);
    }

    public DiplomacyState lockTeams() {
        if (stances != null) {
            throw new IllegalStateException("relations are open");
        }
        return locked ? this : new DiplomacyState(teams, bindings, grants, true, null);
    }

    /**
     * Opens the match's diplomacy (MATCH-11): teams stay unlocked and a relation matrix starts from them, factions of
     * a team ALLY and the others ENEMY, as a locked match's teams read. Needs the teams set first.
     */
    public DiplomacyState openRelations() {
        if (locked) {
            throw new IllegalStateException("teams are locked");
        }
        if (stances != null) {
            return this;
        }
        int n = teams.length;
        int[] matrix = new int[n * n];
        for (int a = 0; a < n; a++) {
            for (int b = 0; b < n; b++) matrix[a * n + b] = teams[a] == teams[b] ? ALLY : ENEMY;
        }
        return normalized(teams, bindings, grants, false, matrix);
    }

    /**
     * {@code from}'s stance toward {@code to} set to {@code stance}: effective at once. Control grants between factions
     * no longer allied are dropped, so none survives between non-allies.
     */
    public DiplomacyState withStance(int from, int to, int stance) {
        int[] matrix = Objects.requireNonNull(stances, "no relation matrix");
        int a = requireIndex(from);
        int b = requireIndex(to);
        if (a == b || stance < ALLY || stance > ENEMY) {
            throw new IllegalArgumentException("a stance toward another present faction: ALLY, NEUTRAL or ENEMY");
        }
        if (matrix[a * factions() + b] == stance) {
            return this;
        }
        int[] next = matrix.clone();
        next[a * factions() + b] = stance;
        return normalized(teams, bindings, grants, false, next);
    }

    /** A changed seat loses all received grants; removing a faction's last primary seat revokes its grants too. */
    public DiplomacyState bind(PlayerSlot player, FactionSlot faction) {
        return bindTo(requirePlayer(player), requireFaction(faction));
    }

    public DiplomacyState unbind(PlayerSlot player) {
        return bindTo(requirePlayer(player), UNBOUND);
    }

    private DiplomacyState bindTo(int player, int faction) {
        if (bindings[player] == faction) {
            return this;
        }
        int[] nextBindings = bindings.clone();
        nextBindings[player] = faction;
        int[] nextGrants = grants.clone();
        nextGrants[player] = 0;
        return normalized(teams, nextBindings, nextGrants, locked, stances);
    }

    public DiplomacyState grant(PlayerSlot grantor, PlayerSlot recipient) {
        int faction = requirePrimary(grantor);
        return grantFrom(faction, requirePlayer(recipient));
    }

    public DiplomacyState revoke(PlayerSlot grantor, PlayerSlot recipient) {
        int faction = requirePrimary(grantor);
        int player = requirePlayer(recipient);
        int[] next = grants.clone();
        next[player] &= ~(1 << faction);
        return new DiplomacyState(teams, bindings, next, locked, stances);
    }

    private DiplomacyState grantFrom(int faction, int player) {
        int primary = bindings[player];
        if (primary == UNBOUND
                || primary == faction
                || !alliedIn(teams, stances, primary, faction)
                || !hasPrimary(bindings, faction)) {
            throw new IllegalArgumentException("control grants require distinct, present allied participants");
        }
        int[] next = grants.clone();
        next[player] |= 1 << faction;
        return new DiplomacyState(teams, bindings, next, locked, stances);
    }

    private static DiplomacyState normalized(
            int[] teams, int[] bindings, int[] grants, boolean locked, int @Nullable [] stances) {
        int[] next = grants.clone();
        for (int p = 0; p < SEATS; p++) {
            for (int f = 0; f < teams.length; f++) {
                int primary = bindings[p];
                if (primary == UNBOUND
                        || primary == f
                        || !alliedIn(teams, stances, primary, f)
                        || !hasPrimary(bindings, f)) {
                    next[p] &= ~(1 << f);
                }
            }
        }
        return new DiplomacyState(teams, bindings, next, locked, stances);
    }

    /** Whether two present factions are allied under these teams, or under the matrix when there is one. */
    private static boolean alliedIn(int[] teams, int @Nullable [] stances, int a, int b) {
        if (stances == null) return teams[a] == teams[b];
        int n = teams.length;
        return stances[a * n + b] == ALLY && stances[b * n + a] == ALLY;
    }

    private static boolean hasPrimary(int[] bindings, int faction) {
        for (int primary : bindings) {
            if (primary == faction) {
                return true;
            }
        }
        return false;
    }

    /** Canonical slot order; this contract does not choose or change the match save schema. */
    public Snapshot snapshot() {
        List<Integer> teamList = new ArrayList<>(teams.length);
        for (int team : teams) {
            teamList.add(team);
        }
        List<Binding> bindingList = new ArrayList<>();
        List<Grant> grantList = new ArrayList<>();
        for (int p = 0; p < SEATS; p++) {
            PlayerSlot player = new PlayerSlot(p);
            if (bindings[p] != UNBOUND) {
                bindingList.add(new Binding(player, new FactionSlot(bindings[p])));
            }
            for (int f = 0; f < teams.length; f++) {
                if ((grants[p] & (1 << f)) != 0) {
                    grantList.add(new Grant(new FactionSlot(f), player));
                }
            }
        }
        List<Integer> relations = new ArrayList<>();
        if (stances != null) {
            for (int stance : stances) relations.add(stance);
        }
        return new Snapshot(teamList, bindingList, grantList, locked, relations);
    }

    /** Validates the complete contract before publishing a reconstructed state; malformed authority is rejected. */
    public static DiplomacyState restore(Snapshot saved) {
        int n = saved.teams().size();
        if (n < 1 || n > SEATS) throw new IllegalArgumentException("factions outside 1.." + SEATS);
        int[] teams = new int[n];
        int[] bindings = new int[SEATS];
        int[] grants = new int[SEATS];
        Arrays.fill(bindings, UNBOUND);
        for (int f = 0; f < n; f++) {
            int team = saved.teams().get(f);
            if (team < 0 || team >= SEATS) throw new IllegalArgumentException("invalid saved team");
            teams[f] = team;
        }
        int[] stances = null;
        if (!saved.relations().isEmpty()) {
            if (saved.teamsLocked() || saved.relations().size() != n * n) {
                throw new IllegalArgumentException("invalid saved relations");
            }
            stances = new int[n * n];
            for (int k = 0; k < stances.length; k++) {
                int stance = saved.relations().get(k);
                if (stance < ALLY || stance > ENEMY || (k / n == k % n && stance != ALLY)) {
                    throw new IllegalArgumentException("invalid saved relations");
                }
                stances[k] = stance;
            }
        }
        for (Binding binding : saved.bindings()) {
            int p = requirePlayer(binding.player());
            int f = binding.faction().value();
            if (bindings[p] != UNBOUND) throw new IllegalArgumentException("duplicate player binding");
            if (f >= n) throw new IllegalArgumentException("faction outside this match");
            bindings[p] = f;
        }
        for (Grant grant : saved.grants()) {
            int f = grant.faction().value();
            int p = requirePlayer(grant.recipient());
            int primary = bindings[p];
            if (f >= n
                    || primary == UNBOUND
                    || primary == f
                    || !alliedIn(teams, stances, primary, f)
                    || !hasPrimary(bindings, f)) {
                throw new IllegalArgumentException("control grants require distinct, present allied participants");
            }
            if ((grants[p] & (1 << f)) != 0) throw new IllegalArgumentException("duplicate control grant");
            grants[p] |= 1 << f;
        }
        return new DiplomacyState(teams, bindings, grants, saved.teamsLocked(), stances);
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return this == other
                || (other instanceof DiplomacyState d
                        && locked == d.locked
                        && Arrays.equals(teams, d.teams)
                        && Arrays.equals(bindings, d.bindings)
                        && Arrays.equals(grants, d.grants)
                        && Arrays.equals(stances, d.stances));
    }

    @Override
    public int hashCode() {
        int hash = Arrays.hashCode(teams);
        hash = 31 * hash + Arrays.hashCode(bindings);
        hash = 31 * hash + Arrays.hashCode(grants);
        hash = 31 * hash + Arrays.hashCode(stances);
        return 31 * hash + (locked ? 1 : 0);
    }

    public boolean isLegacyIdentity() {
        return legacyIdentity;
    }

    private static boolean legacyIdentity(int[] teams, int[] bindings, int[] grants, boolean locked) {
        if (locked) return false;
        for (int f = 0; f < teams.length; f++) {
            if (teams[f] != f) return false;
        }
        for (int p = 0; p < SEATS; p++) {
            if (bindings[p] != (p < teams.length ? p : UNBOUND) || grants[p] != 0) return false;
        }
        return true;
    }

    /** Allocation-free contribution for the running match hash; order matches hashInto. */
    public long mixHash(long hash) {
        long h = Hasher.mix(Hasher.mix(hash, factions()), locked ? 1 : 0);
        for (int team : teams) h = Hasher.mix(h, team);
        for (int p = 0; p < SEATS; p++) {
            h = Hasher.mix(Hasher.mix(h, bindings[p]), grants[p]);
        }
        if (stances != null) { // only an open match: locked and legacy hashes keep their bytes
            h = Hasher.mix(h, RELATIONS_TAG);
            for (int stance : stances) h = Hasher.mix(h, stance);
        }
        return h;
    }

    /** Fixed slot order includes absence, teams, grants and the lock; T2b must wire it into the match hash. */
    public void hashInto(Hasher hasher) {
        hasher.putInt(factions()).putBoolean(locked);
        for (int team : teams) {
            hasher.putInt(team);
        }
        for (int p = 0; p < SEATS; p++) {
            hasher.putInt(bindings[p]).putInt(grants[p]);
        }
        if (stances != null) {
            hasher.putLong(RELATIONS_TAG);
            for (int stance : stances) hasher.putInt(stance);
        }
    }

    private int requireIndex(int faction) {
        if (faction < 0 || faction >= factions()) {
            throw new IllegalArgumentException("faction outside this match");
        }
        return faction;
    }

    private int requireFaction(FactionSlot faction) {
        if (faction.value() >= factions()) {
            throw new IllegalArgumentException("faction outside this match");
        }
        return faction.value();
    }

    private static int requirePlayer(PlayerSlot player) {
        if (player.isAdmin()) {
            throw new IllegalArgumentException("ADMIN is not a player binding");
        }
        return player.value();
    }

    private int requirePrimary(PlayerSlot player) {
        int faction = bindings[requirePlayer(player)];
        if (faction == UNBOUND) {
            throw new IllegalArgumentException("player has no primary faction");
        }
        return faction;
    }

    @CoreApi
    public record Binding(PlayerSlot player, FactionSlot faction) {}

    @CoreApi
    public record Grant(FactionSlot faction, PlayerSlot recipient) {}

    @CoreApi
    public record Snapshot(
            List<Integer> teams,
            List<Binding> bindings,
            List<Grant> grants,
            boolean teamsLocked,
            List<Integer> relations) {
        public Snapshot {
            teams = List.copyOf(teams);
            bindings = List.copyOf(bindings);
            grants = List.copyOf(grants);
            relations = List.copyOf(relations);
        }

        /** A snapshot without a relation matrix: locked or legacy teams. */
        public Snapshot(List<Integer> teams, List<Binding> bindings, List<Grant> grants, boolean teamsLocked) {
            this(teams, bindings, grants, teamsLocked, List.of());
        }
    }
}
