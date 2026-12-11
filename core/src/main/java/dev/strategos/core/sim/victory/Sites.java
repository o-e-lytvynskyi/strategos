package dev.strategos.core.sim.victory;

import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.FactionDyes;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.IdentityStore;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.Outcome;
import dev.strategos.core.sim.WorldEffect;
import dev.strategos.core.sim.econ.Amount;
import dev.strategos.core.sim.world.WritePriority;
import java.util.ArrayList;
import java.util.List;

/**
 * What happens at sacred sites (MATCH-15, M14 T13), on top of {@link SiteStore}: building them at the start, taking them
 * by presence, paying their owners, and showing the owner as the glass above the beacon. Nothing here runs in a match
 * without sites.
 *
 * <p>A site is a 3 by 3 pad of iron set into the ground (the layer under the standing level), a beacon on its centre, and
 * above the beacon the owner's stained glass, which tints the beam (vanilla's {@code StainedGlassBlock} is a {@code
 * BeaconBeamBlock}); a neutral site has no glass. The blocks are effects the writer protects, owned by {@link
 * #ownerKey}; the core never waits for them.
 *
 * <p>Presence is judged once a second ({@link #SECOND}), by the units of a faction in play within the rules' radius (a
 * cylinder as high as it is wide) that are not inside a building. The side with units there and no unit of a side not
 * allied with it near gains the claim: the faction of the side with the most units is the claimant (ties go to the lowest
 * faction number) and the side's allies count as one. A side that already owns the site only pushes a rival's claim
 * back. A contested site does not change. The owner of a site is changed only by a claim that reaches the points of the
 * rules, or by the owner's defeat, which leaves the site neutral.
 */
@CoreApi
public final class Sites {
    /** Ticks in a capture second: presence is judged on every tick that divides by it. */
    public static final int SECOND = 20;

    /** The writer's site number of site {@code id}, apart from the buildings' and nodes' (handle indexes stay under 2^20). */
    public static final int WRITE_SITE = 1 << 27;

    static final String IRON = "minecraft:iron_block";
    static final String BEACON = "minecraft:beacon";
    private static final String GLASS = "_stained_glass";
    private static final String IRON_RESOURCE = "iron";

    private Sites() {}

    /**
     * Places a match's sites: one on each of {@code cells} ({@code {x, z}} pairs) where a pad fits, and {@code seeded}
     * more where the match's seed puts them ({@link SitePlacement}), builds each, and returns how many were placed.
     */
    public static int place(MatchState s, List<int[]> cells, int seeded) {
        int before = s.play().sites().count();
        int placed = SitePlacement.place(s, cells, seeded);
        for (int id = before; id < before + placed; id++) {
            s.outputs().addAll(pad(s, id));
        }
        return placed;
    }

    /** The owner a site's blocks are protected by: positive and of generation 0, so it names no unit or building. */
    public static int ownerKey(int id) {
        return id + 1;
    }

    /** The blocks of site {@code id}: the iron pad and the beacon, then the cell above (the owner's glass, or air). */
    public static List<WorldEffect> blocks(MatchState s, int id) {
        List<WorldEffect> out = pad(s, id);
        out.add(glass(s, id)); // claimed even when it is air, so a restored older save is put right
        return out;
    }

    private static List<WorldEffect> pad(MatchState s, int id) {
        SiteStore sites = s.play().sites();
        int x = sites.x(id);
        int y = sites.y(id);
        int z = sites.z(id);
        List<WorldEffect> out = new ArrayList<>(10);
        int site = WRITE_SITE + id;
        for (int dx = -SiteStore.REACH; dx <= SiteStore.REACH; dx++) {
            for (int dz = -SiteStore.REACH; dz <= SiteStore.REACH; dz++) {
                out.add(new WorldEffect(site, WritePriority.CONSTRUCTION, x + dx, y - 1, z + dz, IRON, ownerKey(id)));
            }
        }
        out.add(new WorldEffect(site, WritePriority.CONSTRUCTION, x, y, z, BEACON, ownerKey(id)));
        return out;
    }

    /** The block above site {@code id}'s beacon for its owner now: the owner's stained glass, or air when neutral. */
    public static WorldEffect glass(MatchState s, int id) {
        SiteStore sites = s.play().sites();
        int owner = sites.owner(id);
        int site = WRITE_SITE + id;
        if (owner == SiteStore.NEUTRAL) {
            return new WorldEffect(
                    site, WritePriority.COSMETIC, sites.x(id), sites.y(id) + 1, sites.z(id), WorldEffect.AIR, 0);
        }
        String dye = FactionDyes.name(s.presentation().style(owner).colour(), owner);
        return new WorldEffect(
                site,
                WritePriority.COSMETIC,
                sites.x(id),
                sites.y(id) + 1,
                sites.z(id),
                "minecraft:" + dye + GLASS,
                ownerKey(id));
    }

    /** One step of the sites (in the capture phase): defeated owners let go, a second's presence, a payment's turn. */
    public static void step(MatchState s) {
        SiteStore sites = s.play().sites();
        if (sites.empty()) {
            return;
        }
        SiteRules rules = s.config().rules().play().victoryRules().sites();
        Outcome outcome = s.outcome();
        for (int id = 0; id < sites.count(); id++) {
            int owner = sites.owner(id);
            if (owner != SiteStore.NEUTRAL && outcome.defeated(owner)) {
                sites.setOwner(id, SiteStore.NEUTRAL);
                s.outputs().add(glass(s, id));
            }
        }
        long tick = s.tick();
        if (tick % SECOND == 0) {
            for (int id = 0; id < sites.count(); id++) {
                presence(s, sites, id, rules);
            }
        }
        if (tick % rules.incomeTicks() == 0 && rules.income() > 0) {
            pay(s, sites, rules);
        }
    }

    private static void pay(MatchState s, SiteStore sites, SiteRules rules) {
        int iron = s.config().rules().economy().indexOf(IRON_RESOURCE);
        if (iron < 0) {
            return; // an economy without iron: the sites pay nothing
        }
        long amount = rules.income() * Amount.UNIT;
        for (int id = 0; id < sites.count(); id++) {
            int owner = sites.owner(id);
            if (owner != SiteStore.NEUTRAL) {
                s.treasury().site(owner, iron, amount);
            }
        }
    }

    private static final int CONTESTED = -2;

    /** The leading faction of a locked or legacy match: sides opposed at the site contest it. */
    private static int sideLead(MatchState s, int[] counts, int factions) {
        int lead = SiteStore.NEUTRAL;
        for (int f = 0; f < factions; f++) {
            if (counts[f] == 0) {
                continue;
            }
            if (lead == SiteStore.NEUTRAL) {
                lead = f;
            } else if (s.allies().hostile(lead, f)) {
                return CONTESTED;
            } else if (s.allies().allied(lead, f) && counts[f] > counts[lead]) {
                lead = f; // the side's strongest faction takes the claim
            }
        }
        return lead;
    }

    /**
     * The leading faction of an open match (MATCH-11): contested when any two factions present are hostile to each
     * other; else the present faction with the most units among those who may take the site, the lowest index on a
     * tie: anyone when it is unowned, else its owner (who regenerates it) or a faction hostile to the owner. A neutral
     * never takes a site without war.
     */
    private static int openLead(MatchState s, int[] counts, int factions, int owner) {
        for (int a = 0; a < factions; a++) {
            for (int b = a + 1; counts[a] > 0 && b < factions; b++) {
                if (counts[b] > 0 && s.allies().hostile(a, b)) {
                    return CONTESTED;
                }
            }
        }
        int lead = SiteStore.NEUTRAL;
        for (int f = 0; f < factions; f++) {
            boolean may = owner == SiteStore.NEUTRAL || f == owner || s.allies().hostile(owner, f);
            if (counts[f] > 0 && may && (lead == SiteStore.NEUTRAL || counts[f] > counts[lead])) {
                lead = f;
            }
        }
        boolean anyone = false;
        for (int f = 0; f < factions; f++) anyone |= counts[f] > 0;
        return lead == SiteStore.NEUTRAL && anyone ? CONTESTED : lead; // only those who may not take it are there
    }

    /** Counts the units of each faction within the radius of site {@code id} and moves its claim. */
    private static void presence(MatchState s, SiteStore sites, int id, SiteRules rules) {
        int factions = s.config().factions();
        int[] counts = sites.clearedCounts();
        EntityStore entities = s.entities();
        IdentityStore identity = s.identity();
        MotionStore motion = s.motion();
        Outcome outcome = s.outcome();
        double cx = sites.x(id) + 0.5;
        double cz = sites.z(id) + 0.5;
        double cy = sites.y(id);
        double reach = rules.radius();
        double reachSquared = reach * reach;
        for (int i = 0, end = entities.highWater(); i < end; i++) {
            if (!entities.aliveAt(i)) {
                continue;
            }
            int faction = identity.faction(i);
            if (faction < 0
                    || faction >= factions
                    || outcome.defeated(faction)
                    || s.garrison().inside(i)) {
                continue;
            }
            double dx = motion.x(i) - cx;
            double dz = motion.z(i) - cz;
            if (dx * dx + dz * dz <= reachSquared && Math.abs(motion.y(i) - cy) <= reach) {
                counts[faction]++;
            }
        }
        int owner = sites.owner(id);
        int lead = s.diplomacy().hasRelations() ? openLead(s, counts, factions, owner) : sideLead(s, counts, factions);
        if (lead == CONTESTED) {
            return; // two sides at the site, or nobody who may take it: nothing changes
        }
        int claimant = sites.claimant(id);
        int points = sites.points(id);
        if (lead == SiteStore.NEUTRAL) { // nobody near: a claim fades
            if (points > 0) {
                sites.setClaim(id, claimant, Math.max(0, points - rules.decayPerSecond()));
            }
            return;
        }
        if (owner != SiteStore.NEUTRAL && s.allies().allied(owner, lead)) { // its own side pushes a rival's claim back
            if (points > 0) {
                sites.setClaim(id, claimant, Math.max(0, points - rules.capturePerSecond()));
            }
            return;
        }
        if (claimant != SiteStore.NEUTRAL && !s.allies().allied(claimant, lead)) { // pushing another side's claim back
            sites.setClaim(id, claimant, Math.max(0, points - rules.capturePerSecond()));
            return;
        }
        int now = points + rules.capturePerSecond();
        if (now >= rules.maxPoints()) {
            sites.setOwner(id, lead);
            s.outputs().add(glass(s, id));
            s.log().info(s.tick(), "sacred site {} taken by faction {}", id, lead);
        } else {
            sites.setClaim(id, lead, now);
        }
    }
}
