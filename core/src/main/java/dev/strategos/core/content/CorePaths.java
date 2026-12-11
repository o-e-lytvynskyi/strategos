package dev.strategos.core.content;

/**
 * The value paths the core itself reads, and the ranges paths are declared to (04 §8.1): a modifier's result is clamped
 * to its path's range. Every set has the core's paths, at the typed default where a template's JSON leaves one out. A
 * walk speed is at most a block a tick, the most the motion integrator steps; a turn rate at most half a turn. Health is
 * at least 1, a resistance level within ±20 (0.9^20 lets 12 % through, 0.9^-20 eight times as much, CMB-01). A melee
 * attack (CMB-02) deals its hack, pierce and crush at its reach, in blocks between the two bodies' edges, a wind-up
 * after it starts and then every period, in ticks; a unit whose amounts are all 0 has none. A unit's vision range is
 * where it notices enemies to fight, and its flee distance how far a unit with no melee attack runs from a blow (0 to 32
 * blocks). Paths the core does not read are unbounded.
 */
public final class CorePaths {
    public static final String WALK_SPEED = "UnitMotion/walkSpeed";
    public static final String TURN_RATE = "UnitMotion/turnRate";
    public static final String HEALTH = "Health/max";
    public static final String RESIST_HACK = "Resistance/hack";
    public static final String RESIST_PIERCE = "Resistance/pierce";
    public static final String RESIST_CRUSH = "Resistance/crush";
    public static final String MELEE_HACK = "Attack/Melee/hack";
    public static final String MELEE_PIERCE = "Attack/Melee/pierce";
    public static final String MELEE_CRUSH = "Attack/Melee/crush";
    public static final String MELEE_REACH = "Attack/Melee/reach";
    public static final String MELEE_PREPARE = "Attack/Melee/prepare";
    public static final String MELEE_REPEAT = "Attack/Melee/repeat";
    public static final String RANGED_HACK = "Attack/Ranged/hack";
    public static final String RANGED_PIERCE = "Attack/Ranged/pierce";
    public static final String RANGED_CRUSH = "Attack/Ranged/crush";
    public static final String RANGED_FIRE = "Attack/Ranged/fire";
    public static final String RANGED_RANGE = "Attack/Ranged/range";
    public static final String RANGED_PREPARE = "Attack/Ranged/prepare";
    public static final String RANGED_REPEAT = "Attack/Ranged/repeat";
    public static final String RANGED_SPEED = "Attack/Ranged/speed";
    public static final String RANGED_SPREAD = "Attack/Ranged/spread";
    /** High ground (CMB-16): the share of range and of damage a block of height over the target adds, and its cap. */
    public static final String HIGH_RANGE = "Attack/Ranged/highGround/rangePerBlock";

    public static final String HIGH_DAMAGE = "Attack/Ranged/highGround/damagePerBlock";
    public static final String HIGH_MAX = "Attack/Ranged/highGround/maxBlocks";

    /**
     * Splash damage on ranged shots (CMB-15): {@code radius} in blocks (0 = no splash) and whether the splash
     * hurts the shooter's own faction and its allies (locked-team {@code DamageOrigins} rules still apply). Optional,
     * so they stay out of {@link #all()}.
     */
    public static final String RANGED_SPLASH_RADIUS = "Attack/Ranged/splash/radius";

    public static final String RANGED_SPLASH_FRIENDLY_FIRE = "Attack/Ranged/splash/friendlyFire";

    /** Minimum range for a ranged attack (CMB-15): targets nearer than this are refused. Optional. */
    public static final String RANGED_MIN_RANGE = "Attack/Ranged/minRange";

    /** Deploy pack/unpack times in ticks for siege units such as catapults (CMB-15). Optional. */
    public static final String DEPLOY_PACK_TICKS = "Deploy/packTicks";

    public static final String DEPLOY_UNPACK_TICKS = "Deploy/unpackTicks";
    public static final String VISION = "Vision/range";
    /** The faction-level equipment tiers units wear (TECH-03): 0 the starting gear, up to {@link #MAX_LOOK}. */
    public static final String LOOK_WEAPON = "Look/weapon";

    public static final String LOOK_ARMOUR = "Look/armour";
    public static final int MAX_LOOK = 7;
    /** How far a unit without a melee attack runs from a blow, in blocks; 0 stands (UNIT-04). */
    public static final String FLEE = "Behaviour/flee";
    /**
     * How a unit fights on its own (CMB-05): the code of a {@code Stance}, written in templates by its name
     * ({@code "passive"}); aggressive, 1, where a template says nothing.
     */
    public static final String STANCE = "Behaviour/stance";
    /** The class tokens an attack picks its targets from first (CMB-05): a list, empty for the nearest enemy. */
    public static final String MELEE_PREFERRED = "Attack/Melee/preferred";

    /**
     * The class tokens a melee attack never takes as targets (CMB-09): the rules refuse such a target and the unit never
     * picks one on its own, as a ram's {@code Unit Field}.
     */
    public static final String MELEE_RESTRICTED = "Attack/Melee/restrictedClasses";

    public static final String RANGED_PREFERRED = "Attack/Ranged/preferred";

    /**
     * A melee attack's bonus against a class (UNIT-07): a template's {@code Attack/Melee/bonus/<Class>} is the
     * multiplier its blows deal to a target of that class, as {@code Attack/Melee/bonus/Cavalry} 2.5; no leaf, no bonus.
     */
    public static final String MELEE_BONUS_PREFIX = "Attack/Melee/bonus/";

    /**
     * A building's town arrows (CMB-07): a volley of {@code arrows} plus {@code perGarrisoned} for each unit inside,
     * every {@code interval} ticks, each arrow {@code pierce} at up to {@code range} blocks from the footprint's middle;
     * {@code preferred} picks the targets' classes first, {@code speed} and {@code spread} default to the archer's. No
     * leaf, no arrows. Optional, so they stay out of {@link #all()}.
     */
    public static final String BUILDING_ARROWS = "Attack/Building/arrows";

    public static final String BUILDING_PER_GARRISONED = "Attack/Building/perGarrisoned";
    public static final String BUILDING_INTERVAL = "Attack/Building/interval";
    public static final String BUILDING_PIERCE = "Attack/Building/pierce";
    public static final String BUILDING_RANGE = "Attack/Building/range";
    public static final String BUILDING_SPEED = "Attack/Building/speed";
    public static final String BUILDING_SPREAD = "Attack/Building/spread";
    public static final String BUILDING_PREFERRED = "Attack/Building/preferred";

    /** The numbers of {@code Attack/Building}, in the order a template lists them. */
    public static java.util.List<String> buildingAttack() {
        return java.util.List.of(
                BUILDING_ARROWS,
                BUILDING_PER_GARRISONED,
                BUILDING_INTERVAL,
                BUILDING_PIERCE,
                BUILDING_RANGE,
                BUILDING_SPEED,
                BUILDING_SPREAD);
    }

    /**
     * A building's garrison (BLD-16): how many units it holds and the class tokens a unit needs one of to go in. A
     * building without {@code capacity} holds none. Optional, so they stay out of {@link #all()}.
     */
    public static final String GARRISON_CAPACITY = "GarrisonHolder/capacity";

    public static final String GARRISON_CLASSES = "GarrisonHolder/classes";

    /**
     * What a garrison does for those inside (BLD-10, M9 spec §2.7): {@code heal} hit points a second for each occupant,
     * and {@code ejectBelow}, the share of its most hit points under which a building lets everyone out. Optional.
     */
    public static final String GARRISON_HEAL = "GarrisonHolder/heal";

    public static final String GARRISON_EJECT_BELOW = "GarrisonHolder/ejectBelow";

    /**
     * A building's territory influence (TERR-01, M9 spec §2.2): its weight, its radius in blocks, and whether it is a
     * root (1) that connects the land around it. A building without {@code radius} claims none. Optional.
     */
    public static final String TERRITORY_WEIGHT = "TerritoryInfluence/weight";

    public static final String TERRITORY_RADIUS = "TerritoryInfluence/radius";
    public static final String TERRITORY_ROOT = "TerritoryInfluence/root";

    /**
     * A building's upgrade (BLD-12, M9 spec §2.8): the template {@code to} it becomes (a token), the seconds it takes,
     * the phase techs it {@code requires} (tokens) and its cost, {@code Upgrade/Cost/resources/<id>}. Optional.
     */
    public static final String UPGRADE_TO = "Upgrade/to";

    public static final String UPGRADE_TIME = "Upgrade/time";
    public static final String UPGRADE_REQUIRES = "Upgrade/requires";
    public static final String UPGRADE_COST_PREFIX = "Upgrade/Cost/resources/";

    public static final double DEFAULT_HEALTH = 100;
    public static final double MAX_RESISTANCE = 20;
    public static final double DEFAULT_REACH = 1;
    public static final double DEFAULT_PREPARE = 10;
    public static final double DEFAULT_REPEAT = 20;
    public static final double DEFAULT_RANGED_PREPARE = 16;
    public static final double DEFAULT_RANGED_REPEAT = 25;
    public static final double DEFAULT_RANGED_SPEED = 4;
    public static final double DEFAULT_RANGED_SPREAD = 2.25;
    public static final double DEFAULT_HIGH_RANGE = 0.05;
    public static final double DEFAULT_HIGH_DAMAGE = 0.04;
    public static final double DEFAULT_HIGH_MAX = 8;
    public static final double DEFAULT_VISION = 12;
    public static final double DEFAULT_STANCE = 1;

    /** Every path the core reads, which every set carries. */
    public static java.util.List<String> all() {
        return java.util.List.of(
                WALK_SPEED,
                TURN_RATE,
                HEALTH,
                RESIST_HACK,
                RESIST_PIERCE,
                RESIST_CRUSH,
                MELEE_HACK,
                MELEE_PIERCE,
                MELEE_CRUSH,
                MELEE_REACH,
                MELEE_PREPARE,
                MELEE_REPEAT,
                RANGED_HACK,
                RANGED_PIERCE,
                RANGED_CRUSH,
                RANGED_FIRE,
                RANGED_RANGE,
                RANGED_PREPARE,
                RANGED_REPEAT,
                RANGED_SPEED,
                RANGED_SPREAD,
                HIGH_RANGE,
                HIGH_DAMAGE,
                HIGH_MAX,
                VISION,
                FLEE,
                STANCE);
    }

    /**
     * Abilities (UNIT-10): {@code Abilities/<id>/{target,range,radius,cooldown,autocast,pick,effects}} and {@code
     * Abilities/<id>/Cost/resources/<r>}, read by {@link AbilityDef}. Optional, so they stay out of {@link #all()}; a
     * timed effect's modifiers address ordinary value paths.
     */
    public static final String ABILITIES = "Abilities";

    public static final String ABILITY_COST_RESOURCES = "Cost/resources/";

    /**
     * What killing or hurting a unit is worth to the one who does it (CMB-11): an ordinary number path, optional, so it
     * stays out of {@link #all()}. A unit without it is worth nothing. Its ranks are {@code Promotion/thresholds} and
     * {@code Promotion/ranks}, lists that {@link PromotionDef} reads.
     */
    public static final String PROMOTION_VALUE = "Promotion/value";

    /**
     * Day and night (MATCH-16): {@code Vision/night} is the multiplier a template's vision takes at night, and {@code
     * Vision/light} the radius a building keeps at night (a torch or a campfire). Optional number paths, so they stay
     * out of {@link #all()}.
     */
    public static final String VISION_NIGHT = "Vision/night";

    public static final String VISION_LIGHT = "Vision/light";

    private CorePaths() {}

    public static double min(String path) {
        return switch (path) {
            case WALK_SPEED,
                    TURN_RATE,
                    MELEE_HACK,
                    MELEE_PIERCE,
                    MELEE_CRUSH,
                    MELEE_REACH,
                    MELEE_PREPARE,
                    RANGED_HACK,
                    RANGED_PIERCE,
                    RANGED_CRUSH,
                    RANGED_FIRE,
                    RANGED_RANGE,
                    RANGED_PREPARE,
                    RANGED_SPREAD,
                    HIGH_RANGE,
                    HIGH_DAMAGE,
                    HIGH_MAX,
                    RANGED_SPLASH_RADIUS,
                    RANGED_SPLASH_FRIENDLY_FIRE,
                    RANGED_MIN_RANGE,
                    DEPLOY_PACK_TICKS,
                    DEPLOY_UNPACK_TICKS,
                    VISION,
                    LOOK_WEAPON,
                    LOOK_ARMOUR,
                    FLEE,
                    STANCE,
                    BUILDING_ARROWS,
                    BUILDING_PER_GARRISONED,
                    BUILDING_PIERCE,
                    BUILDING_RANGE,
                    BUILDING_SPREAD,
                    GARRISON_CAPACITY,
                    GARRISON_HEAL,
                    GARRISON_EJECT_BELOW,
                    TERRITORY_WEIGHT,
                    TERRITORY_RADIUS,
                    TERRITORY_ROOT -> 0;
            case HEALTH, MELEE_REPEAT, RANGED_REPEAT, BUILDING_INTERVAL -> 1;
            case RANGED_SPEED, BUILDING_SPEED -> 0.01;
            case RESIST_HACK, RESIST_PIERCE, RESIST_CRUSH -> -MAX_RESISTANCE;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    public static double max(String path) {
        return switch (path) {
            case WALK_SPEED -> 1;
            case TURN_RATE -> 180;
            case MELEE_REACH -> 8;
            case MELEE_PREPARE, MELEE_REPEAT -> 200;
            case RANGED_RANGE, RANGED_MIN_RANGE, BUILDING_RANGE -> 128;
            case BUILDING_ARROWS, BUILDING_PER_GARRISONED -> 32;
            case GARRISON_CAPACITY -> 200;
            case GARRISON_HEAL -> 1_000;
            case GARRISON_EJECT_BELOW -> 1;
            case TERRITORY_WEIGHT -> 65_535;
            case TERRITORY_RADIUS -> 256;
            case TERRITORY_ROOT -> 1;
            case BUILDING_INTERVAL -> 1_200;
            case BUILDING_PIERCE -> Float.MAX_VALUE;
            case RANGED_PREPARE, RANGED_REPEAT -> 200;
            case RANGED_SPEED, BUILDING_SPEED -> 64;
            case RANGED_SPREAD, BUILDING_SPREAD -> 100;
            case HIGH_RANGE, HIGH_DAMAGE -> 1;
            case HIGH_MAX -> 64;
            case RANGED_SPLASH_RADIUS -> 128;
            case RANGED_SPLASH_FRIENDLY_FIRE -> 1;
            case DEPLOY_PACK_TICKS, DEPLOY_UNPACK_TICKS -> 1_200;
            case RANGED_HACK, RANGED_PIERCE, RANGED_CRUSH, RANGED_FIRE -> Float.MAX_VALUE;
            case VISION -> 64;
            case LOOK_WEAPON, LOOK_ARMOUR -> MAX_LOOK;
            case FLEE -> 32;
            case STANCE -> 4;
            case RESIST_HACK, RESIST_PIERCE, RESIST_CRUSH -> MAX_RESISTANCE;
            default -> Double.POSITIVE_INFINITY;
        };
    }
}
