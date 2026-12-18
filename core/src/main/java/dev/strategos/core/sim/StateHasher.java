package dev.strategos.core.sim;

import dev.strategos.core.shared.Hasher;
import dev.strategos.core.shared.HotPath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.nav.PathStore;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.order.OrderQueues;
import dev.strategos.core.sim.space.ChunkMask;
import java.util.ArrayDeque;

/**
 * The hash of a match's whole state, in a fixed order: the tick; the seed and the bounds; per index up to the high-water
 * mark, its generation and liveness, and for live units the template index, faction, x, y, z, yaw, the code of its
 * machine's leaf (IDLE and WALKING keep M0's codes) and, once either is set, its two data words, then its order,
 * and, once the unit has asked for a path, the path (request, last request, repath flag, status, cursor, waypoints),
 * and, once it has touched terrain, its velocity, floor, step, stuck monitor and arrival latch, and, once hurt, the
 * damage it has taken;
 * then, once any path was requested, the next request id, the last tick a page changed and each request in flight (id, unit, due tick); then,
 * once a faction holds or spent anything, every treasury counter (ECO-01), and once the core edited its terrain, every
 * edit; then every pending command. A match that never asks for a path, such as one without terrain, hashes as in M0. The match id is
 * left out, so the L1 twin of a GameTest match agrees; so are the terrain grid, which the twin rebuilds from the same
 * pages, and the results in flight, which a job may not have computed yet. The unit loop mixes a plain {@code long},
 * so a hash without pending commands or path requests in flight allocates nothing.
 * <p>Non-default diplomacy contributes in fixed slot order; exact legacy identity is omitted to preserve released
 * hashes. Its immutable value caches that predicate, and its primitive mixer allocates nothing.
 */
@HotPath
public final class StateHasher {
    private StateHasher() {}

    public static long hash(MatchState s) {
        long h = Hasher.start(0);
        h = Hasher.mix(h, s.tick());
        MatchConfig config = s.config();
        MatchBounds bounds = config.bounds();
        h = Hasher.mix(h, config.seed());
        h = Hasher.mix(h, bounds.sizeX());
        h = Hasher.mix(h, bounds.sizeZ());
        h = Hasher.mix(h, bounds.minY());
        h = Hasher.mix(h, bounds.maxY());
        h = Hasher.mix(h, Double.doubleToLongBits(bounds.flatFloorY()));
        ChunkMask mask = bounds.mask();
        if (mask != null) { // an area's mask only: arena hashes stay as they were (M13 §0.3)
            h = mask.mix(h);
        }
        PageResidency residency = s.terrain().residency();
        if (residency != null) {
            h = residency.mix(h);
            h = s.terrain().mixPace(h);
        }

        EntityStore entities = s.entities();
        IdentityStore identity = s.identity();
        MotionStore motion = s.motion();
        OrderQueues orders = s.orders();
        AiStateStore ai = s.ai();
        PathStore paths = s.paths();
        int highWater = entities.highWater();
        h = Hasher.mix(h, highWater);
        for (int i = 0; i < highWater; i++) {
            h = Hasher.mix(h, entities.generationAt(i));
            boolean alive = entities.aliveAt(i);
            h = Hasher.mix(h, alive ? 1L : 0L);
            if (alive) {
                h = Hasher.mix(h, identity.templateIndex(i));
                h = Hasher.mix(h, identity.faction(i));
                h = Hasher.mix(h, Double.doubleToLongBits(motion.x(i)));
                h = Hasher.mix(h, Double.doubleToLongBits(motion.y(i)));
                h = Hasher.mix(h, Double.doubleToLongBits(motion.z(i)));
                h = Hasher.mix(h, Float.floatToIntBits(motion.yaw(i)));
                h = Hasher.mix(h, ai.code(i));
                if (!ai.plain(i)) {
                    h = Hasher.mix(h, ai.data0(i));
                    h = Hasher.mix(h, ai.data1(i));
                }
                h = Hasher.mix(h, orders.kind(i));
                h = Hasher.mix(h, Double.doubleToLongBits(orders.targetX(i)));
                h = Hasher.mix(h, Double.doubleToLongBits(orders.targetZ(i)));
                if (paths.lastRequest(i) != PathStore.NEVER) {
                    h = mixPath(h, paths, i);
                }
                if (paths.wanted(i)) { // a path asked for after this tick's request pass, for the next (row 26)
                    h = Hasher.mix(h, 0x57A47EDL);
                }
                if (!motion.untouched(i)) {
                    h = mixMotion(h, motion, i);
                }
                if (orders.size(i) > 1
                        || orders.group(i) != 0
                        || orders.slot(i) != 0
                        || (orders.kind(i) == OrderKind.BUILD && orders.anchorCount(i) != 0)) {
                    h = mixQueue(h, orders, i); // ordinary single orders keep their original hash
                }
                if (s.health().damage(i) != 0) { // only once a unit is hurt, so older states keep their hashes
                    h = Hasher.mix(h, Double.doubleToLongBits(s.health().damage(i)));
                }
                if (!s.abstractTravel().empty()) { // only while a unit holds a stretch: arenas never do (CORE-09)
                    h = s.abstractTravel().mix(h, i, entities.handleAt(i));
                }
            }
        }

        if (s.nextGroup() != MatchState.FIRST_GROUP) {
            h = Hasher.mix(h, s.nextGroup());
        }

        if (paths.peekNextRequestId() != 1 || !paths.pending().isEmpty()) {
            h = Hasher.mix(h, paths.peekNextRequestId());
            h = Hasher.mix(h, paths.lastPageChange());
            h = Hasher.mix(h, paths.pending().size());
            if (!paths.pending().isEmpty()) {
                for (PathStore.Pending p : paths.pending()) {
                    h = Hasher.mix(h, p.request().id());
                    h = Hasher.mix(h, p.request().handle());
                    h = Hasher.mix(h, p.due());
                }
            }
            if (!paths.waiting()
                    .isEmpty()) { // only while requests wait for admission, so older states keep their hashes
                h = Hasher.mix(h, paths.waiting().size());
                for (PathStore.Waiting w : paths.waiting()) {
                    h = Hasher.mix(h, w.id());
                    h = Hasher.mix(h, w.handle());
                    if (w.group() != 0) {
                        h = Hasher.mix(h, w.group());
                    }
                }
            }
        }

        if (!s.treasury().empty()) { // only once a faction holds or spent something, so older states keep their
            // hashes
            h = s.treasury().mix(h);
        }
        if (!s.terrainEdits().empty()) { // only once the core edited its terrain (M3)
            h = s.terrainEdits().mix(h);
        }
        h = s.terrain().mixBaseline(h);
        h = s.terrain().mixEvictedFloors(h);
        if (s.nodes().count() > 0) { // only once a match found resource nodes (ECO-02)
            h = s.nodes().mix(h);
        }
        if (!s.buildings().empty()) { // only once a building stood (BLD-01)
            h = s.buildings().mix(h);
        }
        if (!s.carry().empty()) { // only while a unit carries something (ECO-05)
            h = s.carry().mix(h, s.entities().highWater());
        }
        h = s.outcome().mix(h); // only once a centre stood or someone lost (MATCH-01)
        h = s.aiSlots().mix(h); // only once the computer plays a faction (AI-01)
        h = s.progress().mix(h); // only once a faction researched a tech (TECH-01)
        Victory victory = config.rules().play().victory();
        if (!victory.isNone() && !victory.equals(Victory.CIVIC_CENTRE)) {
            h = s.matchStats().mix(h);
        }
        if (s.visionSystem() != null) { // explored cells and hysteresis, once any exist (FOW-01)
            h = s.visionSystem().mix(h);
            h = s.visionSystem().mixReceived(h);
        }
        h = mixBuildingMemories(h, s);
        if (!s.stances().empty()) { // only once a stance was set or a defensive unit holds a spot (CMB-05)
            h = s.stances().mix(h);
        }
        if (!s.play().gates().empty()) { // only while a gate stands (PATH-12)
            h = s.play().gates().mix(h);
        }
        if (!s.play().breaches().empty()) { // only once a unit breached a wall (BLD-13)
            h = s.play().breaches().mix(h, s.entities()::isAlive);
        }
        if (!s.play().capture().empty()) { // only while a building is being captured (CMB-10)
            h = s.play().capture().mix(h);
        }
        if (!s.play().abilities().empty()) { // only while an ability is on cooldown or its modifiers last (UNIT-10)
            h = s.play().abilities().mix(h, s.entities());
        }
        if (!s.play().auras().empty()) { // only while an aura covers any unit (CMB-14)
            h = s.play().auras().mix(h, s.entities());
        }
        if (!s.play().heroes().empty()) { // only once a hero was trained or spawned (CMB-14)
            h = s.play().heroes().mix(h);
        }
        if (!s.play().victory().empty()) { // only while a victory countdown is active (MATCH-10)
            h = s.play().victory().mix(h);
        }
        if (!s.play().relics().empty()) { // only once a relic was placed (MATCH-10)
            h = s.play().relics().mix(h);
        }
        if (!s.play().sites().empty()) { // only once a sacred site was placed (MATCH-15)
            h = s.play().sites().mix(h);
        }
        if (!s.play().herds().empty()) { // only once a corral trained an animal (ECO-12)
            h = s.play().herds().mix(h);
        }
        if (!s.play().market().empty()) { // only once a barter was struck (ECO-13)
            h = s.play().market().mix(h);
        }
        if (!s.play().trade().empty()) { // only while a trader runs a route (ECO-13)
            h = s.play().trade().mix(h);
        }
        if (!s.play().experience().empty()) { // only once a unit has earned experience (CMB-11)
            h = s.play().experience().mix(h, s.entities());
        }
        if (!s.play().formations().empty()) { // only while a formation exists (ORD-06)
            h = s.play().formations().mix(h);
        }
        if (!s.garrison().empty()) { // only once a unit is inside a building (BLD-16)
            h = s.garrison().mix(h);
        }
        h = s.play().treasures().mix(h);
        ShotStore shots = s.shots();
        if (!shots.pristine()) {
            h = Hasher.mix(h, 0x53484f5453L);
            h = Hasher.mix(h, shots.nextId());
            h = Hasher.mix(h, shots.count());
            for (int i = 0; i < shots.count(); i++) {
                ShotStore.Shot shot = shots.shot(i);
                h = Hasher.mix(h, shot.id());
                h = Hasher.mix(h, shot.shooter());
                h = Hasher.mix(h, shot.target());
                h = Hasher.mix(h, shot.landTick());
                h = Hasher.mix(h, Double.doubleToLongBits(shot.landingX()));
                h = Hasher.mix(h, Double.doubleToLongBits(shot.landingY()));
                h = Hasher.mix(h, Double.doubleToLongBits(shot.landingZ()));
                Damage damage = shot.damage();
                h = Hasher.mix(h, damage.target());
                h = Hasher.mix(h, damage.attacker());
                h = Hasher.mix(h, Float.floatToIntBits(damage.hack()));
                h = Hasher.mix(h, Float.floatToIntBits(damage.pierce()));
                h = Hasher.mix(h, Float.floatToIntBits(damage.crush()));
                h = Hasher.mix(h, Float.floatToIntBits(damage.fire()));
                h = Hasher.mix(h, damage.bonuses().size());
                for (int j = 0; j < damage.bonuses().size(); j++) {
                    Damage.Bonus bonus = damage.bonuses().get(j);
                    String token = bonus.token();
                    h = Hasher.mix(h, token.length());
                    for (int k = 0; k < token.length(); k++) h = Hasher.mix(h, token.charAt(k));
                    h = Hasher.mix(h, Float.floatToIntBits(bonus.multiplier()));
                }
                h = Hasher.mix(h, damage.lethal() ? 1 : 0);
                if (damage.sourceFaction() != Damage.UNATTRIBUTED) {
                    h = Hasher.mix(h, 0x534F55524345L);
                    h = Hasher.mix(h, damage.sourceFaction());
                }
                if (damage.siege()) { // only a frozen siege shot adds to its hash (BLD-14)
                    h = Hasher.mix(h, 0x534945474CL);
                }
                ShotStore.Release release = shot.release();
                if (release != null) { // a release-less shot hashes as before
                    h = Hasher.mix(h, 1);
                    h = Hasher.mix(h, Double.doubleToLongBits(release.x()));
                    h = Hasher.mix(h, Double.doubleToLongBits(release.y()));
                    h = Hasher.mix(h, Double.doubleToLongBits(release.z()));
                    h = Hasher.mix(h, release.tick());
                }
                if (shot.splashRadius() > 0) { // splashless shots keep their exact legacy hash
                    h = Hasher.mix(h, 0x53504C415348L);
                    h = Hasher.mix(h, shot.splashRadius());
                    h = Hasher.mix(h, shot.splashFriendlyFire() ? 1 : 0);
                }
            }
        }
        MatchRules rules = config.rules();
        if (!rules.play().equals(PlayRules.DEFAULTS)
                || rules.economy().populationMax() != EconomyRules.POPULATION_MAX) { // rules a scenario or a change set
            Victory v = rules.play().victory();
            if (v.equals(Victory.NONE)) {
                h = Hasher.mix(h, 1);
            } else if (v.equals(Victory.CIVIC_CENTRE)) {
                h = Hasher.mix(h, 2);
            } else if (v.equals(Victory.CONQUEST)) {
                h = Hasher.mix(h, 3);
            } else {
                h = Hasher.mix(h, 0x56494354L);
                h = Hasher.mix(h, v.mask());
            }
            h = Hasher.mix(h, rules.play().revealMap() ? 1 : 0);
            h = Hasher.mix(h, rules.play().explored() ? 1 : 0);
            h = Hasher.mix(h, rules.play().aiVision() ? 1 : 0);
            if (rules.play().dayNight()) { // appended, so every rule set without it hashes as before (MATCH-16)
                h = Hasher.mix(h, 1);
            }
            if (rules.play().commanderHero()) { // appended only when true (CMB-14)
                h = Hasher.mix(h, 0x4845524F4D4F4445L);
            }
            if (rules.play().techVision()) { // appended only when true (MATCH-11): shared sight by technology
                h = Hasher.mix(h, 0x5445434856495349L);
            }
            h = rules.play().victoryRules().mix(h);
            h = rules.play().territoryRules().mix(h); // TERR-04: only once a decay rate is tuned
            h = Hasher.mix(h, rules.economy().populationMax());
        }
        if (rules.residentPages() != MatchRules.DEFAULT_RESIDENT_PAGES) { // M13 §2.3: hashed only off its default
            h = Hasher.mix(h, 0x5245534944454E54L);
            h = Hasher.mix(h, rules.residentPages());
        }
        if (rules.followTickets() != MatchRules.DEFAULT_FOLLOW_TICKETS) { // M13 §2.6: likewise
            h = Hasher.mix(h, 0x464F4C4C4F574B54L);
            h = Hasher.mix(h, rules.followTickets());
        }

        if (config.hasCustomCivs()) { // the civilisations by id string, in faction order; the default hashes
            // as before
            for (int f = 0; f < config.factions(); f++) {
                String civ = config.civ(f).value();
                h = Hasher.mix(h, civ.length());
                for (int k = 0; k < civ.length(); k++) h = Hasher.mix(h, civ.charAt(k));
            }
        }

        ArrayDeque<CommandEnvelope> pending = s.pendingCommands();
        h = Hasher.mix(h, pending.size());
        if (!pending.isEmpty()) {
            Hasher hasher = Hasher.resume(h);
            for (CommandEnvelope envelope : pending) {
                envelope.hashInto(hasher);
            }
            h = hasher.state();
        }
        if (!s.diplomacy().isLegacyIdentity()) {
            h = s.diplomacy().mixHash(h);
        }
        if (!s.presentation().isLegacy()) h = s.presentation().mixHash(h);
        return Hasher.finish(s.scenario().mix(h));
    }

    private static long mixBuildingMemories(long h, MatchState state) {
        boolean present = false;
        int factions = state.config().factions();
        var memories = state.buildingMemories();
        for (int f = 0; f < factions; f++) {
            if (!memories.hasMemory(f)) continue;
            if (!present) {
                h = Hasher.mix(Hasher.mix(h, 0x4255494c444d454dL), factions); // BUILDMEM
                present = true;
            }
            h = Hasher.mix(h, memories.digest(f));
        }
        return present ? Hasher.mix(h, 0x454e444d454dL) : h; // ENDMEM
    }

    private static long mixQueue(long h, OrderQueues orders, int i) {
        h = Hasher.mix(h, orders.size(i));
        for (int k = 0; k < orders.size(i); k++) {
            OrderQueues.Order o = orders.order(i, k);
            h = Hasher.mix(h, o.kind());
            h = Hasher.mix(h, Double.doubleToLongBits(o.x()));
            h = Hasher.mix(h, Double.doubleToLongBits(o.z()));
            h = Hasher.mix(h, o.group());
            h = Hasher.mix(h, o.slot());
            if (OrderKind.targets(o.kind())) { // only attacks and follows hold one: older queues hash as before
                h = Hasher.mix(h, o.target());
            }
            if (!o.anchors().isEmpty()) { // orders without anchor points keep their original hash
                h = Hasher.mix(h, o.anchors().size());
                for (Vec2d anchor : o.anchors()) {
                    h = Hasher.mix(h, Double.doubleToLongBits(anchor.x()));
                    h = Hasher.mix(h, Double.doubleToLongBits(anchor.z()));
                }
            }
        }
        return h;
    }

    private static long mixMotion(long h, MotionStore motion, int i) {
        h = Hasher.mix(h, Double.doubleToLongBits(motion.vx(i)));
        h = Hasher.mix(h, Double.doubleToLongBits(motion.vz(i)));
        h = Hasher.mix(h, motion.floor(i));
        h = Hasher.mix(h, motion.rising(i) ? 1L : 0L);
        h = Hasher.mix(h, Double.doubleToLongBits(motion.aimX(i)));
        h = Hasher.mix(h, Double.doubleToLongBits(motion.aimZ(i)));
        h = Hasher.mix(h, Double.doubleToLongBits(motion.best(i)));
        h = Hasher.mix(h, motion.stuck(i));
        h = Hasher.mix(h, motion.latched(i) ? 1L : 0L);
        h = Hasher.mix(h, Double.doubleToLongBits(motion.latchX(i)));
        h = Hasher.mix(h, Double.doubleToLongBits(motion.latchZ(i)));
        if (motion.pushed(i) != 0) {
            h = Hasher.mix(h, motion.pushed(i)); // only once avoidance pushed it, so older states keep their hashes
        }
        if (motion.detourTicks(i) != 0 || motion.ghostTicks(i) != 0) { // only on the stuck ladder's rungs
            h = Hasher.mix(h, Double.doubleToLongBits(motion.detourX(i)));
            h = Hasher.mix(h, Double.doubleToLongBits(motion.detourZ(i)));
            h = Hasher.mix(h, motion.detourTicks(i));
            h = Hasher.mix(h, motion.ghostTicks(i));
        }
        if (motion.net(i) != 0) { // QA-12's backstop, only while a unit walks: standing units hash as they did
            h = Hasher.mix(h, Double.doubleToLongBits(motion.netX(i)));
            h = Hasher.mix(h, Double.doubleToLongBits(motion.netZ(i)));
            h = Hasher.mix(h, motion.net(i));
            h = Hasher.mix(h, motion.netOrder(i));
            h = Hasher.mix(h, Double.doubleToLongBits(motion.netBest(i)));
            h = Hasher.mix(h, Double.doubleToLongBits(motion.netAimX(i)));
            h = Hasher.mix(h, Double.doubleToLongBits(motion.netAimZ(i)));
        }
        if (motion.settle(i) != 0) { // QA-12's crowd-settle count, only while a unit walks near its place
            h = Hasher.mix(h, motion.settle(i));
        }
        return h;
    }

    private static long mixPath(long h, PathStore paths, int i) {
        h = Hasher.mix(h, paths.request(i));
        h = Hasher.mix(h, paths.lastRequest(i));
        h = Hasher.mix(h, paths.repath(i) ? 1L : 0L);
        h = Hasher.mix(h, paths.status(i).code());
        h = Hasher.mix(h, paths.cursor(i));
        PathStore.Waypoints w = paths.path(i);
        h = Hasher.mix(h, w.count());
        h = Hasher.mix(h, w.truncated() ? 1L : 0L);
        for (int k = 0; k < w.count(); k++) {
            h = Hasher.mix(h, Double.doubleToLongBits(w.x(k)));
            h = Hasher.mix(h, Double.doubleToLongBits(w.z(k)));
            h = Hasher.mix(h, w.floor(k));
        }
        return h;
    }
}
