package dev.strategos.core.testkit;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.MapWaypoint;
import dev.strategos.core.content.Scenario;
import dev.strategos.core.content.StartSlot;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.AttackGround;
import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.Demolish;
import dev.strategos.core.protocol.Gather;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.RuleChange;
import dev.strategos.core.protocol.SpawnBuilding;
import dev.strategos.core.protocol.SpawnShoals;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Trade;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.build.BuildingView;
import dev.strategos.core.sim.command.ScenarioSetup;
import java.util.ArrayList;
import java.util.List;

/**
 * PERF-18's scene (M14 spec §2.14) on {@code strategos:lakeside}: four factions at {@code population} units each, played
 * by no computer (everything the scene sends is an admin command, the same for the same match), and on top of the
 * start kits, per faction:
 *
 * <ul>
 *   <li>a battery of {@value #CATAPULTS} catapults ordered to bombard a cell 34 blocks off, where a wave of {@value
 *       #WAVE} enemy spearmen (the next faction's) is spawned again whenever it has thinned, and {@value #GUARDS}
 *       spearmen of the faction between the two, faction 0's with the hero {@code hero_strategos} and its battle cry:
 *       the splash, the melee and the aura are one fight;
 *   <li>two markets {@value #MARKET_GAP} blocks apart and traders on their route: two for factions 0 and 1, one for 2 and
 *       3, six in all;
 *   <li>factions 0 and 1: a dock on the shore, a fishing boat on a shoal beside it (the scene's own, large), and a
 *       transport that shuttles a squad of ten between the shore and the lake's island with LOAD and UNLOAD;
 *   <li>factions 2 and 3: a warship each, in the north of the lake, the two ordered at each other; a sunk one is
 *       replaced.
 * </ul>
 *
 * The rest of each faction is idle spearmen, archers, horsemen and workers. Whatever dies (a catapult, the hero, a hull
 * or its squad) is spawned again and ordered afresh, so the load lasts the whole match. A faction's kit is the
 * scenario's, so the scene needs a map whose slots turn the kit by a quarter each, as the lakeside's.
 */
public final class M14Scene implements SoakScene {
    /** The soak's length: 15 game minutes at 20 ticks a second. */
    public static final int SOAK_TICKS = 18_000;

    /** The stress pass's length: five game minutes. */
    public static final int STRESS_TICKS = 6_000;

    public static final int FACTIONS = 4;
    public static final int CATAPULTS = 8;
    public static final int WAVE = 16;
    public static final int GUARDS = 12;
    public static final int SQUAD = 10;
    public static final int MARKET_GAP = 52;

    public static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");
    public static final TemplateId HERO = new TemplateId("strategos:unit/hero_strategos");
    public static final TemplateId TRADER = new TemplateId("strategos:unit/trader");
    public static final TemplateId BOAT = new TemplateId("strategos:unit/fishing_boat");
    public static final TemplateId TRANSPORT = new TemplateId("strategos:unit/transport");
    public static final TemplateId WARSHIP = new TemplateId("strategos:unit/warship");
    public static final TemplateId DOCK = new TemplateId("strategos:building/dock");
    public static final TemplateId MARKET = new TemplateId("strategos:building/market");

    /** The scene's seats that have a hero, a dock and its ships, a warship; traders per seat. */
    private static final int HERO_SEAT = 0;

    private static final int[] TRADERS = {2, 2, 1, 1};

    /** The scene's spawn points in the first start's frame (x towards the lake, z along its shore), from its start. */
    private static final int[] BATTERY = {-16, -6};

    private static final int[] GUARD_AT = {-14, 20
    }; // clear of the grove's oaks, which stand 3 blocks apart at x -17 and -14
    private static final int[] WAVE_AT = {-14, 28};
    private static final int[] YARD = {0, 16};
    private static final int[] MARKET_A = {14, 26};
    private static final int[] MARKET_B = {14, 26 - MARKET_GAP};
    private static final int[] HOME_LANDING = {-10, 10}; // from the dock site

    /** The warships' places in the lake's north, in match columns, and where each is ordered. */
    private static final double[][] WARSHIPS = {{183.5, 115.5}, {183.5, 135.5}};

    /** The dock's cells in the first start's frame, from its site: the corner and the span the shipped dock needs. */
    private static final int[] DOCK_CORNER = {-4, -2};

    private static final int DOCK_ROTATION = 1;
    private static final int SHOAL_AT = 12;
    private static final int SHOAL_AMOUNT = SpawnShoals.MAX_AMOUNT;
    private static final int POLL = 10;

    /** The pier's cadence: built after {@value #PIER_EVERY} ticks, demolished {@value #PIER_STAYS} ticks later. */
    private static final int PIER_EVERY = 600;

    private static final int PIER_STAYS = 300;
    private static final int PIER_SHIFT = 12;

    /** The ticks between two looks at a wave: a thinned one is spawned again, so the splash has a mass to fall on. */
    private static final int WAVE_EVERY = 200;

    private static final int REORDER = 400;
    private static final long STALL = 2_400;
    private static final double SPREAD = 10;
    private static final double BOAT_AT = 5;
    private static final double HULL_AT = 6;
    private static final double HULL_ABREAST = 10;

    /** {@code scenario}'s four slots, the {@code docks} of the map in slot order, and the units each faction holds. */
    public record Config(Scenario scenario, List<MapWaypoint> docks, int population) implements SoakScene.Spec {
        public Config {
            if (scenario.slots().size() != FACTIONS || docks.size() < FACTIONS || population < 100) {
                throw new IllegalArgumentException("the scene needs four slots, four docks and a population of 100");
            }
            docks = List.copyOf(docks);
        }

        @Override
        public int units() {
            return FACTIONS * population;
        }

        @Override
        public int unitsAtStart() {
            return units();
        }

        @Override
        public SoakScene create(List<StartSlot> starts) {
            return new M14Scene(this, starts);
        }
    }

    /** One transport's shuttle: its hull and squad, which way it goes and since when. */
    private static final class Shuttle {
        int hull;
        int[] squad = new int[0];
        int stage; // 0 find, 1 loading, 2 under way, 3 ashore
        boolean outbound = true;
        long since;
        long lastLoad;
    }

    private final Config config;
    private final List<StartSlot> starts;
    private final Shuttle[] shuttles = new Shuttle[2];
    private final boolean[] traded = new boolean[FACTIONS];
    private final long[] boatsOrdered = new long[2];
    private final int[] crossed = new int[2];
    private int piers;
    private final long[] pierAt = new long[2];
    private final boolean[] pierUp = new boolean[2];
    private int crossings;
    private int waves;
    private int replacements;
    private final java.util.Map<String, Integer> givenUp = new java.util.TreeMap<>();

    private M14Scene(Config config, List<StartSlot> starts) {
        this.config = config;
        this.starts = starts;
        shuttles[0] = new Shuttle();
        shuttles[1] = new Shuttle();
    }

    /** The legs a transport has completed: a squad set ashore. */
    public int crossings() {
        return crossings;
    }

    /** The legs faction {@code f}'s transport (0 or 1) has completed. */
    public int crossingsOf(int f) {
        return crossed[f];
    }

    /** The piers (a second dock on the first's shore) built and demolished again: each changes the shore's footprints. */
    public int piers() {
        return piers;
    }

    /** The units spawned again after they died: catapults, heroes, hulls, squads. */
    public int replacements() {
        return replacements;
    }

    /** An order given up by the stuck ladder or a path that found none: counted by who it was and what it was doing. */
    public void gaveUp(String who) {
        givenUp.merge(who, 1, Integer::sum);
    }

    /** The orders given up so far, by template and state at the notice, in key order. */
    public java.util.Map<String, Integer> givenUp() {
        return java.util.Map.copyOf(givenUp);
    }

    // --- the frame -------------------------------------------------------------------------------------------------

    private int quarters(int faction) {
        return Math.floorMod(Math.round((starts.get(faction).yaw() - ScenarioSetup.KIT_YAW) / 90f), 4);
    }

    /** The offset {@code (dx, dz)} of the first start's frame turned into faction {@code f}'s: (dx, dz) to (-dz, dx). */
    private int[] turn(int faction, int dx, int dz) {
        int x = dx;
        int z = dz;
        for (int q = quarters(faction); q > 0; q--) {
            int turned = -z;
            z = x;
            x = turned;
        }
        return new int[] {x, z};
    }

    /** {@code (dx, dz)} of faction {@code f}'s frame from its start, as a column centre. */
    private Vec2d at(int faction, int[] offset) {
        int[] d = turn(faction, offset[0], offset[1]);
        StartSlot s = starts.get(faction);
        return new Vec2d(s.x() + d[0] + 0.5, s.z() + d[1] + 0.5);
    }

    private Vec2d fromDock(int faction, int dx, int dz) {
        MapWaypoint dock = config.docks().get(faction);
        int[] d = turn(faction, dx, dz);
        return new Vec2d(dock.x() + d[0] + 0.5, dock.z() + d[1] + 0.5);
    }

    // --- setup -----------------------------------------------------------------------------------------------------

    @Override
    public List<Issue> setup(TemplateSet templates) {
        List<Scenario.Slot> slots = new ArrayList<>();
        for (Scenario.Slot slot : config.scenario().slots()) {
            slots.add(slot.with("human", slot.resources())); // no computer: the scene plays
        }
        Scenario plain = new Scenario(config.scenario().map(), "none", slots);
        List<Command> commands = ScenarioSetup.commands(plain, starts, templates, profile -> "", List.of(), r -> r);
        List<Issue> out = new ArrayList<>();
        out.add(admin(new RuleChange("populationMax", String.valueOf(config.population()))));
        for (Command c : commands) {
            out.add(admin(c));
        }
        for (int f = 0; f < FACTIONS; f++) {
            elements(out, templates, f);
            fill(out, commands, f);
        }
        return out;
    }

    /** What the scene adds to faction {@code f} (counted by {@link #elementCount}). */
    private void elements(List<Issue> out, TemplateSet templates, int f) {
        FactionSlot faction = new FactionSlot(f);
        spawn(out, CATAPULT, faction, at(f, BATTERY), CATAPULTS, 4);
        spawn(out, TemplateSet.INFANTRY, faction, at(f, GUARD_AT), GUARDS, 3);
        spawn(out, TemplateSet.INFANTRY, new FactionSlot((f + 1) % FACTIONS), at(f, WAVE_AT), WAVE, 2.5);
        if (f == HERO_SEAT) {
            spawn(out, HERO, faction, at(f, GUARD_AT), 1, 3);
        }
        Vec2d marketA = at(f, MARKET_A);
        Vec2d marketB = at(f, MARKET_B);
        out.add(admin(market(templates, faction, marketA)));
        out.add(admin(market(templates, faction, marketB)));
        spawn(out, TRADER, faction, new Vec2d(marketA.x(), marketA.z() - 6), TRADERS[f], 1);
        if (f < 2) {
            out.add(admin(dock(templates, f, 0)));
            MapWaypoint wp = config.docks().get(f);
            int[] shoal = turn(f, SHOAL_AT, 0);
            out.add(admin(new SpawnShoals(
                    List.of(new SpawnShoals.Cell(wp.x() + shoal[0], Lakeside.WATER_TOP + 1, wp.z() + shoal[1])),
                    SHOAL_AMOUNT)));
            spawn(out, BOAT, faction, fromDock(f, (int) BOAT_AT, 0), 1, 0);
            spawn(out, TRANSPORT, faction, fromDock(f, (int) HULL_AT, (int) HULL_ABREAST), 1, 0);
            spawn(out, TemplateSet.INFANTRY, faction, fromDock(f, HOME_LANDING[0], HOME_LANDING[1]), SQUAD, 2);
        } else {
            spawn(out, WARSHIP, faction, new Vec2d(WARSHIPS[f - 2][0], WARSHIPS[f - 2][1]), 1, 0);
        }
    }

    /** How many units {@link #elements} spawns for faction {@code f}, the wave spawned for another not counted. */
    private int elementCount(int f) {
        int n = CATAPULTS + GUARDS + TRADERS[f] + (f == HERO_SEAT ? 1 : 0);
        n += f < 2 ? 2 + SQUAD : 1;
        return n + WAVE; // the wave of the faction before it stands in this faction's name
    }

    private SpawnBuilding market(TemplateSet templates, FactionSlot faction, Vec2d centre) {
        Footprint fp = footprint(templates, MARKET, 0);
        return new SpawnBuilding(
                MARKET, faction, (int) centre.x() - fp.spanX() / 2, (int) centre.z() - fp.spanZ() / 2, 0);
    }

    /** The dock turned with the faction's frame: the first start's cells turned a quarter at a time. */
    private SpawnBuilding dock(TemplateSet templates, int f, int shift) {
        Footprint fp = footprint(templates, DOCK, DOCK_ROTATION);
        int x0 = DOCK_CORNER[0];
        int z0 = DOCK_CORNER[1] + shift;
        int x1 = x0 + fp.spanX();
        int z1 = z0 + fp.spanZ();
        for (int q = quarters(f); q > 0; q--) { // cells (x, z) go to (-z - 1, x): the rectangle's corners with them
            int nx0 = -z1;
            int nz0 = x0;
            int nx1 = -z0;
            int nz1 = x1;
            x0 = nx0;
            z0 = nz0;
            x1 = nx1;
            z1 = nz1;
        }
        MapWaypoint wp = config.docks().get(f);
        return new SpawnBuilding(DOCK, new FactionSlot(f), wp.x() + x0, wp.z() + z0, (DOCK_ROTATION + quarters(f)) % 4);
    }

    private static Footprint footprint(TemplateSet templates, TemplateId id, int rotation) {
        UnitTemplate t = templates.byId(id);
        Blueprint bp = t == null ? null : templates.blueprint(t.netIndex());
        if (bp == null) {
            throw new IllegalArgumentException("the template set has no blueprint " + id);
        }
        return Footprint.of(bp, 0, 0, rotation);
    }

    /** Faction {@code f}'s workers, spearmen, archers and horsemen up to its population. */
    private void fill(List<Issue> out, List<Command> commands, int f) {
        FactionSlot faction = new FactionSlot(f);
        int kit = 0;
        for (Command c : commands) {
            if (c instanceof SpawnUnits s && s.faction().equals(faction)) {
                kit += s.count();
            }
        }
        int missing = config.population() - kit - elementCount(f);
        Vec2d yard = at(f, YARD);
        int workers = missing * 2 / 5;
        int spearmen = missing * 6 / 25;
        int archers = missing * 4 / 25;
        int horsemen = missing - workers - spearmen - archers;
        spawn(out, TemplateSet.WORKER, faction, yard, workers, SPREAD);
        spawn(out, TemplateSet.INFANTRY, faction, yard, spearmen, SPREAD);
        spawn(out, BattleScene.ARCHER, faction, yard, archers, SPREAD);
        spawn(out, BattleScene.HORSEMAN, faction, yard, horsemen, SPREAD);
    }

    private static void spawn(
            List<Issue> out, TemplateId template, FactionSlot faction, Vec2d at, int count, double spread) {
        for (int left = count; left > 0; left -= 300) { // a spawn takes at most 300
            out.add(admin(new SpawnUnits(template, faction, at, Math.min(left, 300), spread)));
        }
    }

    // --- the match -------------------------------------------------------------------------------------------------

    @Override
    public List<Issue> next(MatchQueries q) {
        long tick = q.tick();
        if (tick < 40 || tick % POLL != 0) {
            return List.of();
        }
        List<Issue> out = new ArrayList<>();
        int minY = q.config().bounds().minY();
        for (int f = 0; f < FACTIONS; f++) {
            battery(q, out, f, tick);
            traders(q, out, f);
        }
        for (int f = 0; f < 2; f++) {
            fishing(q, out, f, minY, tick);
            pier(q, out, f, tick);
            shuttle(q, out, f, tick);
        }
        for (int f = 2; f < FACTIONS; f++) {
            warship(q, out, f);
        }
        return out;
    }

    /** The handles of faction {@code f}'s live units of {@code template}. */
    private static List<Integer> of(MatchQueries q, int f, TemplateId template) {
        List<Integer> out = new ArrayList<>();
        for (int handle : q.unitHandlesOf(new FactionSlot(f))) {
            UnitView u = q.unit(handle);
            if (u != null && u.template().equals(template)) {
                out.add(handle);
            }
        }
        return out;
    }

    private static int[] array(List<Integer> list) {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Catapults kept at {@value #CATAPULTS} and ordered afresh every {@value #REORDER} ticks; the hero; the wave. */
    private void battery(MatchQueries q, List<Issue> out, int f, long tick) {
        FactionSlot faction = new FactionSlot(f);
        List<Integer> catapults = of(q, f, CATAPULT);
        boolean refilled = false;
        if (catapults.size() < CATAPULTS) {
            spawn(out, CATAPULT, faction, at(f, BATTERY), CATAPULTS - catapults.size(), 4);
            replacements += CATAPULTS - catapults.size();
            refilled = true;
        }
        if (!catapults.isEmpty() && (tick % REORDER == 0 || refilled)) {
            Vec2d cell = at(f, WAVE_AT);
            out.add(admin(AttackGround.replace(
                    UnitSet.of(array(catapults)),
                    (int) cell.x(),
                    (int) Math.floor(q.unit(catapults.get(0)).y()),
                    (int) cell.z())));
        }
        if (f == HERO_SEAT && of(q, f, HERO).isEmpty()) {
            spawn(out, HERO, faction, at(f, GUARD_AT), 1, 3);
            replacements++;
        }
        if (tick % WAVE_EVERY == 0) {
            int near = 0;
            Vec2d cell = at(f, WAVE_AT);
            FactionSlot foe = new FactionSlot((f + 1) % FACTIONS);
            for (int handle : q.unitHandlesOf(foe)) {
                UnitView u = q.unit(handle);
                if (u != null && Math.hypot(u.x() - cell.x(), u.z() - cell.z()) < 14) {
                    near++;
                }
            }
            if (near < WAVE / 3) {
                spawn(out, TemplateSet.INFANTRY, foe, cell, WAVE, 2.5);
                waves++;
            }
            if (of(q, f, TemplateSet.INFANTRY).size() < GUARDS) {
                spawn(out, TemplateSet.INFANTRY, faction, at(f, GUARD_AT), GUARDS, 3);
                replacements += GUARDS;
            }
        }
    }

    /** Both markets finished: the faction's traders trade between them, ordered once. */
    private void traders(MatchQueries q, List<Issue> out, int f) {
        if (traded[f]) {
            return;
        }
        List<BuildingView> markets = new ArrayList<>();
        for (BuildingView b : q.buildings()) {
            if (b.faction() == f && b.template().equals(MARKET) && b.state() == BuildingStore.COMPLETE) {
                markets.add(b);
            }
        }
        List<Integer> traders = of(q, f, TRADER);
        if (markets.size() < 2 || traders.size() < TRADERS[f]) {
            return;
        }
        Vec2d a = at(f, MARKET_A);
        int far = -1;
        for (BuildingView m : markets) { // the market the traders do not stand by
            if (Math.hypot(m.footprint().anchorX() - a.x(), m.footprint().anchorZ() - a.z()) > MARKET_GAP / 2.0) {
                far = m.handle();
            }
        }
        if (far >= 0) {
            out.add(admin(Trade.replace(UnitSet.of(array(traders)), far)));
            traded[f] = true;
        }
    }

    /** The boat gathers the shoal beside its dock and, if it ever stands idle, is sent again. */
    private void fishing(MatchQueries q, List<Issue> out, int f, int minY, long tick) {
        List<Integer> boats = of(q, f, BOAT);
        if (boats.isEmpty()) {
            if (tick % 100 == 0 && !of(q, f, TemplateSet.WORKER).isEmpty()) {
                spawn(out, BOAT, new FactionSlot(f), fromDock(f, (int) BOAT_AT, 0), 1, 0);
                replacements++;
            }
            return;
        }
        UnitView boat = q.unit(boats.get(0));
        if (boat != null && boat.state() == UnitState.IDLE && tick - boatsOrdered[f] >= 60) {
            MapWaypoint wp = config.docks().get(f);
            int[] shoal = turn(f, SHOAL_AT, 0);
            boatsOrdered[f] = tick;
            out.add(admin(Gather.replace(
                    UnitSet.of(boats.get(0)), wp.x() + shoal[0], minY + Lakeside.WATER_TOP, wp.z() + shoal[1])));
        }
    }

    /**
     * A second dock beside the first, built and demolished again on a cadence: its footprint changes the shore, so the
     * water grid updates the pages round it (the naval timer's work once the first build is done).
     */
    private void pier(MatchQueries q, List<Issue> out, int f, long tick) {
        if (!pierUp[f]) {
            if (tick - pierAt[f] >= PIER_EVERY) {
                out.add(admin(dock(q.templates(), f, PIER_SHIFT)));
                pierUp[f] = true;
                pierAt[f] = tick;
            }
            return;
        }
        if (tick - pierAt[f] < PIER_STAYS) {
            return;
        }
        int docks = 0;
        int extra = 0; // the later of the faction's docks: the first stands for good
        for (BuildingView b : q.buildings()) {
            if (b.faction() == f && b.template().equals(DOCK) && b.state() == BuildingStore.COMPLETE) {
                docks++;
                extra = Math.max(extra, b.handle());
            }
        }
        if (docks >= 2) {
            out.add(new Issue(new PlayerSlot(f), new Demolish(extra)));
            pierUp[f] = false;
            pierAt[f] = tick;
            piers++;
        }
    }

    /** One transport's squad shuttled between the shore and the island: load, sail, put ashore, load again. */
    private void shuttle(MatchQueries q, List<Issue> out, int f, long tick) {
        Shuttle s = shuttles[f];
        FactionSlot faction = new FactionSlot(f);
        if (s.hull == 0 || q.unit(s.hull) == null) {
            List<Integer> hulls = of(q, f, TRANSPORT);
            if (hulls.isEmpty()) {
                if (tick % 100 == 0 && s.stage != 0) {
                    spawn(out, TRANSPORT, faction, fromDock(f, (int) HULL_AT, (int) HULL_ABREAST), 1, 0);
                    replacements++;
                }
                return;
            }
            s.hull = hulls.get(0);
            s.stage = 0;
        }
        int alive = 0;
        for (int handle : s.squad) {
            if (q.unit(handle) != null) {
                alive++;
            }
        }
        if (s.stage == 0) { // the squad: the spearmen standing at the landing
            Vec2d landing = fromDock(f, HOME_LANDING[0], HOME_LANDING[1]);
            List<Integer> found = new ArrayList<>();
            for (int handle : q.unitHandlesOf(faction)) {
                UnitView u = q.unit(handle);
                if (u != null
                        && u.template().equals(TemplateSet.INFANTRY)
                        && Math.hypot(u.x() - landing.x(), u.z() - landing.z()) < 8
                        && found.size() < SQUAD) {
                    found.add(handle);
                }
            }
            if (found.size() < SQUAD) {
                if (tick % 100 == 0) {
                    spawn(out, TemplateSet.INFANTRY, faction, landing, SQUAD - found.size(), 2);
                    replacements += SQUAD - found.size();
                }
                return;
            }
            s.squad = array(found);
            s.outbound = true;
            beginLoad(q, out, s, tick);
            return;
        }
        int cargo = q.garrisonOccupants(s.hull).length;
        if (alive < SQUAD / 2 && s.stage != 2) { // the squad is lost: a new one is found at the landing
            s.stage = 0;
            return;
        }
        switch (s.stage) {
            case 1 -> {
                if (cargo >= alive && cargo > 0) {
                    Vec2d to = s.outbound ? island(f) : fromDock(f, HOME_LANDING[0], HOME_LANDING[1]);
                    out.add(admin(new Unload(s.hull, (int) to.x(), (int) to.z())));
                    s.stage = 2;
                    s.since = tick;
                } else if (tick - s.since > STALL && tick - s.lastLoad > STALL) {
                    beginLoad(q, out, s, tick); // a squad that did not get aboard is sent again
                }
            }
            case 2 -> {
                if (cargo == 0 && tick - s.since > 40) {
                    crossings++;
                    crossed[f]++;
                    s.stage = 3;
                    s.since = tick;
                } else if (tick - s.since > 2 * STALL) {
                    s.stage = 3; // the hull never emptied: the squad is sent for again
                    s.since = tick;
                }
            }
            default -> {
                if (tick - s.since >= 100) {
                    s.outbound = !s.outbound;
                    beginLoad(q, out, s, tick);
                }
            }
        }
    }

    private static void beginLoad(MatchQueries q, List<Issue> out, Shuttle s, long tick) {
        List<Integer> live = new ArrayList<>();
        for (int handle : s.squad) {
            if (q.unit(handle) != null) {
                live.add(handle);
            }
        }
        out.add(admin(new Load(UnitSet.of(array(live)), s.hull)));
        s.stage = 1;
        s.since = tick;
        s.lastLoad = tick;
    }

    /** The island of faction {@code f}'s side: the first for the first, its half turn for the second. */
    private static Vec2d island(int f) {
        int x = f == 0 ? Lakeside.ISLAND_X : Lakeside.mirror(Lakeside.ISLAND_X);
        int z = f == 0 ? Lakeside.ISLAND_Z : Lakeside.mirror(Lakeside.ISLAND_Z);
        return new Vec2d(x + 0.5, z + 0.5);
    }

    /** A warship that lives, ordered at the other's place; a sunk one is replaced where it started. */
    private void warship(MatchQueries q, List<Issue> out, int f) {
        List<Integer> ships = of(q, f, WARSHIP);
        double[] home = WARSHIPS[f - 2];
        double[] foe = WARSHIPS[3 - f];
        if (ships.isEmpty()) {
            if (q.tick() % 100 == 0) {
                spawn(out, WARSHIP, new FactionSlot(f), new Vec2d(home[0], home[1]), 1, 0);
                replacements++;
            }
            return;
        }
        UnitView ship = q.unit(ships.get(0));
        if (ship != null && ship.state() == UnitState.IDLE) {
            out.add(admin(AttackMove.replace(UnitSet.of(ships.get(0)), new Vec2d(foe[0], foe[1]))));
        }
    }

    @Override
    public void placementResult(boolean accepted) {}

    @Override
    public long placed() {
        return 0;
    }

    @Override
    public long refusedPlacements() {
        return 0;
    }

    /** The waves of spearmen spawned for the batteries after the first. */
    @Override
    public int waves() {
        return waves;
    }

    private static Issue admin(Command c) {
        return new Issue(PlayerSlot.ADMIN, c);
    }
}
