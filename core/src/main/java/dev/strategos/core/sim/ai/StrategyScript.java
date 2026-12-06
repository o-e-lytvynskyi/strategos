package dev.strategos.core.sim.ai;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.ai.board.BuildOrder;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A scripted computer player's strategy (AI-17, {@code data/<ns>/strategos/ai/<profile>.json}): how many workers it
 * keeps and in what ratio per resource; a build order, each step started once its population is reached; a house
 * whenever the free population falls to the margin; spearmen trained continuously, a few queued; and an attack
 * schedule: the first wave at {@code first} seconds, the next every {@code every}, each of at least {@code min}
 * spearmen, mustered {@code muster} blocks toward the enemy and announced {@code announce} seconds before it leaves.
 * {@code sites} are building places as offsets from its civic centre, mirrored for the second start slot; with none, the
 * player finds its own ({@link SiteFinder}, AI-02). AI-02's options, each off by default so M3's script plays as it did:
 * {@code livestock} sends gatherers to animals too, {@code balance} moves gatherers from a resource above its share of
 * the ratio to one below it, {@code reserve} keeps the stock for the build order's next building before soldiers,
 * {@code dropsite} names the building put up by a resource's nearest node once every own dropsite of it lies far from
 * there; a step's {@code near} puts its building by the nearest node of a resource or by an own building of a template.
 * AI-03's {@code battle} block holds the tactics' knobs, all off by default ({@link Battle}); a difficulty is a script
 * with other knobs. AI-04's {@code openings} are drawn from at the first think ({@link Opening}) unless {@code opening}
 * names one (QA-12's pairings). AI-05's
 * {@code level} (resolved into a script by {@link Levels}) holds the pace of a difficulty ({@link Level}); a build
 * step may research a tech or a phase instead of placing a building. AI-09's {@code depth} block is the late game: the
 * tree's priority list, healers, charges, formation marches and spared veterans ({@link Depth}). M11 AI-11's
 * {@code expandFrom} is the game minute from which a second civic centre may be founded (0: as soon as the rules and
 * the economy ask; a personality scales it). AI-12's {@code plans} block holds the plan types' triggers and the counter
 * weight ({@link Plans}). AI-13's {@code defence} block holds the defence armies' ratios, the raid size that rings the bell
 * and the counter-attack's margin ({@link Defence}). AI-14's {@code personalities} are the temperaments a player may
 * draw (or the one {@code personality} pins), scales on the numbers above ({@link Personality}).
 */
public record StrategyScript(
        String worker,
        int maxWorkers,
        Map<String, Integer> ratio,
        List<Step> build,
        int housingMargin,
        String soldier,
        int soldierQueue,
        Attack attack,
        List<List<Integer>> sites,
        boolean livestock,
        boolean balance,
        boolean reserve,
        String dropsite,
        Battle battle,
        List<Opening> openings,
        Camp camp,
        Level level,
        String opening,
        int early,
        Depth depth,
        int expandFrom,
        Plans plans,
        Defence defence,
        List<Personality> personalities,
        String personality) {
    /**
     * A build order step: the building, once the population reaches {@code population}, by {@code near} when it names
     * one: a resource's nearest node, or an own building of that template id; "" for no preference. A research step
     * ({@code {"research": <tech>}}, or {@code {"phase": "town"}} for {@code strategos:phase_town}) names the tech in
     * {@code research} instead and has {@link #NONE} for its building; it is done once the faction has the tech or
     * queues it.
     */
    public record Step(TemplateId building, int population, String near, String research) {
        /** The building of a research step. */
        public static final TemplateId NONE = new TemplateId("strategos:none");

        static final Codec<Step> CODEC = RecordCodecBuilder.create(i -> i.group(
                        TemplateId.CODEC.optionalFieldOf("building", NONE).forGetter(Step::building),
                        Codec.INT.optionalFieldOf("population", 0).forGetter(Step::population),
                        Codec.STRING.optionalFieldOf("near", "").forGetter(Step::near),
                        Codec.STRING.optionalFieldOf("research", "").forGetter(Step::research),
                        Codec.STRING.optionalFieldOf("phase", "").forGetter(step -> ""))
                .apply(
                        i,
                        (building, population, near, research, phase) -> new Step(
                                building, population, near, phase.isEmpty() ? research : "strategos:phase_" + phase)));

        public Step(TemplateId building, int population) {
            this(building, population, "", "");
        }

        public Step(TemplateId building, int population, String near) {
            this(building, population, near, "");
        }

        public Step {
            if (research.isEmpty() == building.equals(NONE)) {
                throw new IllegalArgumentException(
                        "a step places a building or researches a tech, not both or neither");
            }
        }

        /** Whether this step researches a tech. */
        public boolean researches() {
            return !research.isEmpty();
        }
    }

    /**
     * What a difficulty changes of the pace (AI-05, §2.20), the rest of it being in the script itself ({@link Levels}
     * resolves it): the ticks between thinks, the ticks a defence waits after the attack is seen, the most commands one
     * think sends (0 for no limit), the open handicap and the ticks a think is sliced over (AI-10, M11 §2.4: 1 runs it
     * whole in one tick). {@link #NONE} is the pace every script had before.
     */
    public record Level(String name, int think, int reaction, int commands, Handicap handicap, int slices) {
        public static final Level NONE = new Level("", 20, 0, 0, Handicap.NONE, 1);

        static final Codec<Level> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.STRING.optionalFieldOf("name", "").forGetter(Level::name),
                        Codec.intRange(1, 1_200).optionalFieldOf("think", 20).forGetter(Level::think),
                        Codec.intRange(0, 1_200).optionalFieldOf("reaction", 0).forGetter(Level::reaction),
                        Codec.intRange(0, 1_000).optionalFieldOf("commands", 0).forGetter(Level::commands),
                        Handicap.CODEC
                                .optionalFieldOf("handicap", Handicap.NONE)
                                .forGetter(Level::handicap),
                        Codec.intRange(1, Levels.MAX_SLICES)
                                .optionalFieldOf("slices", 1)
                                .forGetter(Level::slices))
                .apply(i, Level::new));
    }

    /**
     * The open handicap or bonus of a level (D-19, the faction modifier source {@code ai_handicap}): gathering rates and
     * unit training times are multiplied by {@code gather} and {@code train}; 1 for none. Above 1 for gathering or
     * below 1 for training it is a bonus, which {@link Levels} admits only at the labelled top level (R6).
     */
    public record Handicap(double gather, double train) {
        public static final Handicap NONE = new Handicap(1, 1);

        static final Codec<Handicap> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.doubleRange(0.1, 3).optionalFieldOf("gather", 1.0).forGetter(Handicap::gather),
                        Codec.doubleRange(0.2, 10).optionalFieldOf("train", 1.0).forGetter(Handicap::train))
                .apply(i, Handicap::new));

        /** Whether it changes anything. */
        public boolean any() {
            return gather != 1 || train != 1;
        }
    }

    /** The attack schedule, in seconds and blocks. */
    public record Attack(int first, int every, int min, int muster, int announce) {
        static final Codec<Attack> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.INT.fieldOf("first").forGetter(Attack::first),
                        Codec.INT.fieldOf("every").forGetter(Attack::every),
                        Codec.INT.optionalFieldOf("min", 4).forGetter(Attack::min),
                        Codec.INT.optionalFieldOf("muster", 24).forGetter(Attack::muster),
                        Codec.intRange(30, 600).optionalFieldOf("announce", 30).forGetter(Attack::announce))
                .apply(i, Attack::new));
    }

    /**
     * The battle tactics' knobs (AI-03, M5 §2.11); each is off at its zero. {@code focus}: whom its soldiers pick
     * ("off", "wounded": the lowest health fraction, or "value": the dearest to train); {@code behind}: how many blocks
     * behind the melee line the archers hold; {@code retreat}: the wave goes home when its strength falls below this
     * fraction of the enemy's near it; {@code replan}: ticks between re-plans of what it trains from what the enemy
     * fields; {@code reach}: blocks round the wave that count as the fight; {@code defence}: the strength (in cost units)
     * credited to an enemy civic centre's arrows when the wave is within reach of it; {@code launch}: a wave leaves only
     * when its strength is at least this fraction of the enemy's army and defence together; {@code spears}: spearmen
     * (the only soldiers that burn a building) kept home out of the field fight until the enemy fields no army, then
     * sent at its civic centre; {@code line}: the share of spearmen, in permille, the training plan never falls below
     * (a spearman short of it is waited for, not replaced by another kind); {@code finish}: the army mops up once an enemy centre has fallen and goes on its numbers (QA-12); {@code rams}: how many rams the player keeps
     * (QA-12: an arsenal trains them; once a wave is out they strike the enemy's buildings while the soldiers screen).
     */
    public record Battle(
            String focus,
            int behind,
            double retreat,
            int replan,
            int reach,
            int defence,
            double launch,
            int spears,
            int line,
            int rams,
            boolean finish) {
        public static final String OFF = "off";
        public static final String WOUNDED = "wounded";
        public static final String VALUE = "value";

        /** Every knob off: M4's military manager. */
        public static final Battle NONE = new Battle(OFF, 0, 0, 0, 28, 0, 0, 0, 250, 0, false);

        private static final Codec<String> FOCUS =
                Codec.STRING.validate(f -> f.equals(OFF) || f.equals(WOUNDED) || f.equals(VALUE)
                        ? com.mojang.serialization.DataResult.success(f)
                        : com.mojang.serialization.DataResult.error(() -> "no focus '" + f + "'"));

        static final Codec<Battle> CODEC = RecordCodecBuilder.create(i -> i.group(
                        FOCUS.optionalFieldOf("focus", OFF).forGetter(Battle::focus),
                        Codec.intRange(0, 16).optionalFieldOf("behind", 0).forGetter(Battle::behind),
                        Codec.doubleRange(0, 1).optionalFieldOf("retreat", 0.0).forGetter(Battle::retreat),
                        Codec.intRange(0, 72_000).optionalFieldOf("replan", 0).forGetter(Battle::replan),
                        Codec.intRange(8, 64).optionalFieldOf("reach", 28).forGetter(Battle::reach),
                        Codec.intRange(0, 100_000).optionalFieldOf("defence", 0).forGetter(Battle::defence),
                        Codec.doubleRange(0, 10).optionalFieldOf("launch", 0.0).forGetter(Battle::launch),
                        Codec.intRange(0, 64).optionalFieldOf("spears", 0).forGetter(Battle::spears),
                        Codec.intRange(0, 1000).optionalFieldOf("line", 250).forGetter(Battle::line),
                        Codec.intRange(0, 16).optionalFieldOf("rams", 0).forGetter(Battle::rams),
                        Codec.BOOL.optionalFieldOf("finish", false).forGetter(Battle::finish))
                .apply(i, Battle::new));

        /** Whether any knob of the fight itself is on. */
        public boolean fights() {
            return !focus.equals(OFF) || behind > 0 || retreat > 0;
        }

        /** Whether any knob is on. */
        public boolean enabled() {
            return fights() || replan > 0 || launch > 0 || spears > 0;
        }
    }

    /**
     * An opening (AI-04): a weight it is drawn by, and what it changes of the script: a build order (empty keeps the
     * script's), a worker target (-1 keeps it), the soldier queue (-1 keeps it), the attack schedule (none keeps it) and {@code early}, the soldiers trained past the build order's reserve (-1 keeps the script's, 0 by default: none).
     * Rush attacks early with a short build order and few workers, boom grows a large economy first, balanced sits
     * between; the data holds the numbers.
     */
    public record Opening(
            String name,
            int weight,
            List<Step> build,
            int maxWorkers,
            int soldierQueue,
            java.util.Optional<Attack> attack,
            int early) {
        static final Codec<Opening> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.STRING.fieldOf("name").forGetter(Opening::name),
                        Codec.intRange(1, 1_000).optionalFieldOf("weight", 1).forGetter(Opening::weight),
                        Step.CODEC.listOf().optionalFieldOf("build", List.of()).forGetter(Opening::build),
                        Codec.intRange(0, 200).optionalFieldOf("maxWorkers", -1).forGetter(Opening::maxWorkers),
                        Codec.intRange(0, 20)
                                .optionalFieldOf("soldierQueue", -1)
                                .forGetter(Opening::soldierQueue),
                        Attack.CODEC.optionalFieldOf("attack").forGetter(Opening::attack),
                        Codec.intRange(0, 100).optionalFieldOf("early", -1).forGetter(Opening::early))
                .apply(i, Opening::new));

        public Opening {
            build = List.copyOf(build);
        }
    }

    /**
     * The attack plan types beside the wave (M11 AI-12, §2.6): each is off at its zero (a script with no block plays
     * the wave alone, as M10 did). {@code rush}: early, small, at the enemy's economy; {@code raid}: a fast group at an
     * exposed scouted dropsite or field; {@code allIn}: everything but a home guard; {@code counter}: the weight (0 to
     * 1) of the scouted majority class's counter in what the soldiers train ({@link Composition}); {@code warn}: the
     * fewest seconds any plan's telegraph gives (a level's promise, AI-04: 30 on Easy and Normal; 0 above).
     */
    public record Plans(Rush rush, Raid raid, AllIn allIn, double counter, int warn) {
        public static final Plans NONE = new Plans(Rush.OFF, Raid.OFF, AllIn.OFF, 0, 0);

        /**
         * A rush is the first wave of an opening that trains soldiers early ({@code early}): the same soldiers and
         * timing as that wave, but at the enemy's economy, and it falls back below {@code retreat} (0: the rush is off) of
         * the enemy's strength.
         */
        public record Rush(double retreat) {
            public static final Rush OFF = new Rush(0);

            static final Codec<Rush> CODEC = RecordCodecBuilder.create(i -> i.group(fraction("rush.retreat")
                            .optionalFieldOf("retreat", 0.5)
                            .forGetter(Rush::retreat))
                    .apply(i, Rush::new));

            /** Whether the rush is played. */
            public boolean on() {
                return retreat > 0;
            }
        }

        /**
         * A raid is a group of {@code min} to {@code max} (0 {@code min}: off), a telegraph of {@code announce}
         * seconds, one at most every {@code every} seconds, and it falls back below {@code retreat} of the enemy's.
         */
        public record Raid(int min, int max, int announce, int every, double retreat) {
            public static final Raid OFF = new Raid(0, 0, 15, 120, 0.8);

            static final Codec<Raid> CODEC = RecordCodecBuilder.<Raid>create(i -> i.group(
                                    range("raid.min", 0, 32)
                                            .optionalFieldOf("min", 4)
                                            .forGetter(Raid::min),
                                    range("raid.max", 0, 32)
                                            .optionalFieldOf("max", 8)
                                            .forGetter(Raid::max),
                                    range("raid.announce", 15, 600)
                                            .optionalFieldOf("announce", 15)
                                            .forGetter(Raid::announce),
                                    range("raid.every", 10, 7_200)
                                            .optionalFieldOf("every", 120)
                                            .forGetter(Raid::every),
                                    fraction("raid.retreat")
                                            .optionalFieldOf("retreat", 0.8)
                                            .forGetter(Raid::retreat))
                            .apply(i, Raid::new))
                    .validate(r -> Plans.ordered("raid", r, r.min(), r.max()));
        }

        /**
         * An all-in goes ({@code ahead} 0: never) when the army of at least {@code min} is clearly ahead, a multiple
         * {@code ahead} of what it has seen of the enemy's, or the population is capped and no wave has left for
         * {@code stall} seconds. It leaves {@code guard} spearmen at home and falls back below {@code retreat}.
         */
        public record AllIn(double ahead, int min, int stall, int guard, double retreat) {
            public static final AllIn OFF = new AllIn(0, 0, 600, 4, 0.3);

            static final Codec<AllIn> CODEC = RecordCodecBuilder.create(i -> i.group(
                            Codec.DOUBLE
                                    .validate(a -> a == 0 || (a >= 1 && a <= 10)
                                            ? DataResult.success(a)
                                            : DataResult.<Double>error(
                                                    () -> "allIn.ahead is 0 (off) or 1 to 10, not " + a))
                                    .optionalFieldOf("ahead", 0.0)
                                    .forGetter(AllIn::ahead),
                            range("allIn.min", 1, 200)
                                    .optionalFieldOf("min", 16)
                                    .forGetter(AllIn::min),
                            range("allIn.stall", 30, 7_200)
                                    .optionalFieldOf("stall", 600)
                                    .forGetter(AllIn::stall),
                            range("allIn.guard", 0, 32)
                                    .optionalFieldOf("guard", 4)
                                    .forGetter(AllIn::guard),
                            fraction("allIn.retreat")
                                    .optionalFieldOf("retreat", 0.3)
                                    .forGetter(AllIn::retreat))
                    .apply(i, AllIn::new));
        }

        static final Codec<Plans> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Rush.CODEC.optionalFieldOf("rush", Rush.OFF).forGetter(Plans::rush),
                        Raid.CODEC.optionalFieldOf("raid", Raid.OFF).forGetter(Plans::raid),
                        AllIn.CODEC.optionalFieldOf("allIn", AllIn.OFF).forGetter(Plans::allIn),
                        fraction("counter").optionalFieldOf("counter", 0.0).forGetter(Plans::counter),
                        range("warn", 0, 600).optionalFieldOf("warn", 0).forGetter(Plans::warn))
                .apply(i, Plans::new));

        private static <T> DataResult<T> ordered(String name, T value, int min, int max) {
            return min > max
                    ? DataResult.error(() -> name + ".min " + min + " is above " + name + ".max " + max)
                    : DataResult.success(value);
        }

        private static Codec<Integer> range(String field, int lo, int hi) {
            return Codec.INT.validate(v -> v >= lo && v <= hi
                    ? DataResult.success(v)
                    : DataResult.error(() -> field + " is " + lo + " to " + hi + ", not " + v));
        }

        private static Codec<Double> fraction(String field) {
            return Codec.DOUBLE.validate(v ->
                    v >= 0 && v <= 1 ? DataResult.success(v) : DataResult.error(() -> field + " is 0 to 1, not " + v));
        }

        /** Whether the raid is played. */
        public boolean raids() {
            return raid.min() > 0 && raid.max() >= raid.min();
        }
    }

    /**
     * The defence armies (M11 AI-13, §2.6): {@code ratio}: the strength committed against a threat in our own land, a
     * multiple of its worth times health; {@code allyRatio}: the same for a threat in an ally's land; {@code
     * raidSoldiers}: how many enemy soldiers in a base ring its bell (0: only two hit workers do); {@code counter}: how
     * many times the threat's remainder an army that beat it off must be to counter-attack (0: it never does).
     */
    public record Defence(double ratio, double allyRatio, int raidSoldiers, double counter) {
        public static final Defence DEFAULT = new Defence(2.0, 1.4, 4, 1.5);

        static final Codec<Defence> CODEC = RecordCodecBuilder.create(i -> i.group(
                        positive("defence.ratio").optionalFieldOf("ratio", 2.0).forGetter(Defence::ratio),
                        positive("defence.allyRatio")
                                .optionalFieldOf("allyRatio", 1.4)
                                .forGetter(Defence::allyRatio),
                        Codec.INT
                                .validate(v -> v >= 0 && v <= 64
                                        ? DataResult.success(v)
                                        : DataResult.<Integer>error(
                                                () -> "defence.raidSoldiers is 0 (off) to 64, not " + v))
                                .optionalFieldOf("raidSoldiers", 4)
                                .forGetter(Defence::raidSoldiers),
                        Codec.DOUBLE
                                .validate(v -> v >= 0 && v <= 100
                                        ? DataResult.success(v)
                                        : DataResult.<Double>error(() -> "defence.counter is 0 (off) to 100, not " + v))
                                .optionalFieldOf("counter", 1.5)
                                .forGetter(Defence::counter))
                .apply(i, Defence::new));

        private static Codec<Double> positive(String field) {
            return Codec.DOUBLE.validate(v -> v > 0 && v <= 20
                    ? DataResult.success(v)
                    : DataResult.<Double>error(() -> field + " is above 0 and at most 20, not " + v));
        }
    }

    /**
     * Where a wave musters (AI-04): at least {@code minDistance} blocks from the base's centre; 0 keeps the attack's own
     * {@code muster} distance on the line to the enemy, as M3 to M5 scripts played.
     */
    public record Camp(int minDistance) {
        public static final Camp DEFAULT = new Camp(40);

        static final Codec<Camp> CODEC = RecordCodecBuilder.create(i -> i.group(Codec.intRange(0, 200)
                        .optionalFieldOf("minDistance", 40)
                        .forGetter(Camp::minDistance))
                .apply(i, Camp::new));
    }

    /** The opening drawn for {@code roll} in {@code 0 .. totalWeight() - 1} by weight, in order; -1 with none. */
    public int pick(int roll) {
        int left = roll;
        for (int k = 0; k < openings.size(); k++) {
            left -= openings.get(k).weight();
            if (left < 0) {
                return k;
            }
        }
        return openings.isEmpty() ? -1 : openings.size() - 1;
    }

    /** The openings' weights together. */
    public int totalWeight() {
        int sum = 0;
        for (Opening o : openings) {
            sum += o.weight();
        }
        return sum;
    }

    /** This script as opening {@code index} changes it; the script itself for -1 or none such. */
    public StrategyScript opened(int index) {
        if (index < 0 || index >= openings.size()) {
            return this;
        }
        Opening o = openings.get(index);
        return new StrategyScript(
                worker,
                o.maxWorkers() >= 0 ? o.maxWorkers() : maxWorkers,
                ratio,
                o.build().isEmpty() ? build : o.build(),
                housingMargin,
                soldier,
                o.soldierQueue() >= 0 ? o.soldierQueue() : soldierQueue,
                o.attack().orElse(attack),
                sites,
                livestock,
                balance,
                reserve,
                dropsite,
                battle,
                openings,
                camp,
                level,
                opening,
                o.early() >= 0 ? o.early() : early,
                depth,
                expandFrom,
                plans,
                defence,
                personalities,
                personality);
    }

    /**
     * The index in {@code openings} of the opening {@link #opening} pins, -1 when the script draws (QA-12 pins each side's
     * opening so a pairing is the same two openings in every seed).
     */
    public int pinned() {
        for (int k = 0; k < openings.size(); k++) {
            if (openings.get(k).name().equals(opening)) {
                return k;
            }
        }
        return -1;
    }

    public StrategyScript {
        if (!opening.isEmpty() && openings.stream().noneMatch(o -> o.name().equals(opening))) {
            throw new IllegalArgumentException("a strategy script pins the opening '" + opening + "', which it lacks");
        }
        if (!depth.techs().order().isEmpty() && build.size() > BuildOrder.SKIPPABLE) {
            throw new IllegalArgumentException("a strategy script with a depth block takes a build order of at most "
                    + BuildOrder.SKIPPABLE + " steps, not " + build.size());
        }
        if (!personality.isEmpty()
                && personalities.stream().noneMatch(p -> p.name().equals(personality))) {
            throw new IllegalArgumentException(
                    "a strategy script pins the personality '" + personality + "', which it lacks");
        }
        personalities = List.copyOf(personalities);
        openings = List.copyOf(openings);
        ratio = Collections.unmodifiableSortedMap(new TreeMap<>(ratio));
        build = List.copyOf(build);
        sites = sites.stream().map(List::copyOf).toList();
    }

    /**
     * A computer player's temperament (AI-14, M11 §2.7): scales on the numbers of the script it plays, 1.0 being the
     * script's own. {@code openings} are weights by opening name (the draw; absent names weigh 0), {@code plans} a
     * weight and a time scale by plan type, {@code expand} a time scale on {@code expandFrom} and a share scale on the
     * workers a new base is owed, {@code defence} scales on its ratios and on how readily a won defence turns to a
     * counter-attack, {@code priorities} a scale on a treasury category's priority, {@code counter} the weight of the
     * composition's counter (0 to 1).
     */
    public record Personality(
            String name,
            Map<String, Double> openings,
            Map<String, PlanScale> plans,
            Expand expand,
            DefenceScale defence,
            Map<String, Double> priorities,
            double counter) {
        public static final Personality NEUTRAL = new Personality(
                "",
                Collections.emptyMap(),
                Collections.emptyMap(),
                Expand.NEUTRAL,
                DefenceScale.NEUTRAL,
                Collections.emptyMap(),
                1.0);

        /** A plan type's scales: {@code weight} how eagerly it is played (size, readiness), {@code time} its timings. */
        public record PlanScale(double weight, double time) {
            public static final PlanScale NEUTRAL = new PlanScale(1, 1);

            static final Codec<PlanScale> CODEC = RecordCodecBuilder.create(i -> i.group(
                            Codec.doubleRange(0, 10)
                                    .optionalFieldOf("weight", 1.0)
                                    .forGetter(PlanScale::weight),
                            Codec.doubleRange(0.1, 10)
                                    .optionalFieldOf("time", 1.0)
                                    .forGetter(PlanScale::time))
                    .apply(i, PlanScale::new));
        }

        public record Expand(double time, double share) {
            public static final Expand NEUTRAL = new Expand(1, 1);

            static final Codec<Expand> CODEC = RecordCodecBuilder.create(i -> i.group(
                            Codec.doubleRange(0.1, 10)
                                    .optionalFieldOf("time", 1.0)
                                    .forGetter(Expand::time),
                            Codec.doubleRange(0.1, 10)
                                    .optionalFieldOf("share", 1.0)
                                    .forGetter(Expand::share))
                    .apply(i, Expand::new));
        }

        public record DefenceScale(double ratio, double allyRatio, double counter) {
            public static final DefenceScale NEUTRAL = new DefenceScale(1, 1, 1);

            static final Codec<DefenceScale> CODEC = RecordCodecBuilder.create(i -> i.group(
                            Codec.doubleRange(0.1, 10)
                                    .optionalFieldOf("ratio", 1.0)
                                    .forGetter(DefenceScale::ratio),
                            Codec.doubleRange(0.1, 10)
                                    .optionalFieldOf("allyRatio", 1.0)
                                    .forGetter(DefenceScale::allyRatio),
                            Codec.doubleRange(0, 10)
                                    .optionalFieldOf("counter", 1.0)
                                    .forGetter(DefenceScale::counter))
                    .apply(i, DefenceScale::new));
        }

        static final Codec<Personality> CODEC = RecordCodecBuilder.create(i -> i.group(
                        Codec.STRING.fieldOf("name").forGetter(Personality::name),
                        Codec.unboundedMap(Codec.STRING, Codec.DOUBLE)
                                .optionalFieldOf("openings", Collections.emptyMap())
                                .forGetter(Personality::openings),
                        Codec.unboundedMap(Codec.STRING, PlanScale.CODEC)
                                .optionalFieldOf("plans", Collections.emptyMap())
                                .forGetter(Personality::plans),
                        Expand.CODEC.optionalFieldOf("expand", Expand.NEUTRAL).forGetter(Personality::expand),
                        DefenceScale.CODEC
                                .optionalFieldOf("defence", DefenceScale.NEUTRAL)
                                .forGetter(Personality::defence),
                        Codec.unboundedMap(Codec.STRING, Codec.DOUBLE)
                                .optionalFieldOf("priorities", Collections.emptyMap())
                                .forGetter(Personality::priorities),
                        Codec.doubleRange(0, 1).optionalFieldOf("counter", 1.0).forGetter(Personality::counter))
                .apply(i, Personality::new));

        public PlanScale plan(String type) {
            return plans.getOrDefault(type, PlanScale.NEUTRAL);
        }

        /** The scale of treasury category {@code category} (by name), 1.0 when the personality names none. */
        public double priority(String category) {
            return priorities.getOrDefault(category, 1.0);
        }
    }

    /** The personality {@link #personality} names (the one pinned, or drawn and set by {@link #personified}). */
    public Personality active() {
        for (Personality p : personalities) {
            if (p.name().equals(personality)) {
                return p;
            }
        }
        return Personality.NEUTRAL;
    }

    /**
     * The opening drawn by personality {@code p}'s weights: the index in {@code openings} for {@code roll} below
     * {@link #totalWeight(Personality)}, or -1 when it weighs none of this script's openings (the script's own weights
     * then draw: {@link #pick}).
     */
    public int pick(Personality p, int roll) {
        int left = roll;
        for (int k = 0; k < openings.size(); k++) {
            left -= weight(p, openings.get(k));
            if (left < 0) {
                return k;
            }
        }
        return -1;
    }

    /** The sum of the openings' weights under {@code p}, in hundredths. */
    public int totalWeight(Personality p) {
        int sum = 0;
        for (Opening o : openings) {
            sum += weight(p, o);
        }
        return sum;
    }

    /**
     * In thousandths, how likely personality {@code p} is to draw opening {@code opening} (an index into
     * {@link #openings}) by its weights: 0 when it weighs none.
     */
    public int share(Personality p, int opening) {
        int total = totalWeight(p);
        return total == 0 ? 0 : (int) Math.round(1000.0 * weight(p, openings.get(opening)) / total);
    }

    private static int weight(Personality p, Opening o) {
        return (int) Math.round(100 * p.openings().getOrDefault(o.name(), 0.0));
    }

    /**
     * The script as personality {@code p} (one of {@link #personalities}) plays it: its timings, sizes, ratios and
     * counter weights scaled (the attack's {@code launch} gate too: a plan weighed above 1 leaves on less strength; the script's chosen opening already merged in: call this after {@link #opened}),
     * {@link #personality} set to its name. Scales of 1 leave a number as it is, so the balanced
     * personality plays the script unchanged. A rush plays only where the script has sorties (a raid block), and when
     * the personality weighs it above 1.
     */
    public StrategyScript personified(Personality p) {
        Personality.PlanScale attackScale = p.plan("attack");
        Personality.PlanScale raidScale = p.plan("raid");
        Personality.PlanScale allInScale = p.plan("allIn");
        Personality.PlanScale rushScale = p.plan("rush");
        Attack a = new Attack(
                scaled(attack.first(), attackScale.time(), 0),
                scaled(attack.every(), attackScale.time(), 1),
                attackScale.weight() > 0 ? scaled(attack.min(), 1 / attackScale.weight(), 1) : attack.min(),
                attack.muster(),
                attack.announce());
        Battle scaledBattle = battle;
        if (battle.launch() > 0 && attackScale.weight() > 0) { // the launch gate: an eager attacker leaves on less
            scaledBattle = new Battle(
                    battle.focus(),
                    battle.behind(),
                    battle.retreat(),
                    battle.replan(),
                    battle.reach(),
                    battle.defence(),
                    Math.min(10, battle.launch() / attackScale.weight()),
                    battle.spears(),
                    battle.line(),
                    battle.rams(),
                    battle.finish());
        }
        Plans.Raid raid = plans.raid();
        if (plans.raids()) {
            int min = scaled(raid.min(), raidScale.weight(), 1);
            int max = Math.max(min, scaled(raid.max(), raidScale.weight(), 1));
            raid = new Plans.Raid(
                    min, max, raid.announce(), scaled(raid.every(), raidScale.time(), 10), raid.retreat());
        }
        Plans.AllIn allIn = plans.allIn();
        if (allIn.ahead() > 0) {
            allIn = new Plans.AllIn(
                    allInScale.weight() > 0
                            ? Math.min(10, Math.max(1, allIn.ahead() / allInScale.weight()))
                            : allIn.ahead(),
                    allInScale.weight() > 0 ? scaled(allIn.min(), 1 / allInScale.weight(), 1) : allIn.min(),
                    scaled(allIn.stall(), allInScale.time(), 30),
                    allIn.guard(),
                    allIn.retreat());
        }
        Plans.Rush rush = plans.rush();
        if (!rush.on() && plans.raids() && rushScale.weight() > 1) {
            rush = new Plans.Rush(0.5);
        }
        Plans scaledPlans = new Plans(rush, raid, allIn, plans.counter() * p.counter(), plans.warn());
        Defence d = new Defence(
                Math.min(20, defence.ratio() * p.defence().ratio()),
                Math.min(20, defence.allyRatio() * p.defence().allyRatio()),
                defence.raidSoldiers(),
                p.defence().counter() > 0 ? defence.counter() / p.defence().counter() : 0);
        return new StrategyScript(
                worker,
                maxWorkers,
                ratio,
                build,
                housingMargin,
                soldier,
                soldierQueue,
                a,
                sites,
                livestock,
                balance,
                reserve,
                dropsite,
                scaledBattle,
                openings,
                camp,
                level,
                opening,
                early,
                depth,
                (int) Math.round(expandFrom * p.expand().time()),
                scaledPlans,
                d,
                personalities,
                p.name());
    }

    private static int scaled(int value, double scale, int least) {
        return Math.max(least, (int) Math.round(value * scale));
    }

    public static final Codec<StrategyScript> CODEC = RecordCodecBuilder.create(i -> i.group(
                    Codec.STRING.optionalFieldOf("worker", "").forGetter(StrategyScript::worker),
                    Codec.INT.optionalFieldOf("maxWorkers", 20).forGetter(StrategyScript::maxWorkers),
                    Codec.unboundedMap(Codec.STRING, Codec.INT).fieldOf("ratio").forGetter(StrategyScript::ratio),
                    Step.CODEC.listOf().fieldOf("build").forGetter(StrategyScript::build),
                    Codec.INT.optionalFieldOf("housingMargin", 2).forGetter(StrategyScript::housingMargin),
                    Codec.STRING.optionalFieldOf("soldier", "").forGetter(StrategyScript::soldier),
                    Codec.INT.optionalFieldOf("soldierQueue", 2).forGetter(StrategyScript::soldierQueue),
                    Attack.CODEC.fieldOf("attack").forGetter(StrategyScript::attack),
                    Codec.INT
                            .listOf()
                            .listOf()
                            .optionalFieldOf("sites", List.of())
                            .forGetter(StrategyScript::sites),
                    Codec.BOOL.optionalFieldOf("livestock", false).forGetter(StrategyScript::livestock),
                    Codec.BOOL.optionalFieldOf("balance", false).forGetter(StrategyScript::balance),
                    Codec.BOOL.optionalFieldOf("reserve", false).forGetter(StrategyScript::reserve),
                    Codec.STRING.optionalFieldOf("dropsite", "").forGetter(StrategyScript::dropsite),
                    Battle.CODEC.optionalFieldOf("battle", Battle.NONE).forGetter(StrategyScript::battle),
                    Opening.CODEC
                            .listOf()
                            .optionalFieldOf("openings", List.of())
                            .forGetter(StrategyScript::openings),
                    Tail.CODEC.forGetter(script -> new Tail(
                            script.camp(),
                            script.level(),
                            script.opening(),
                            script.early(),
                            script.depth(),
                            script.expandFrom(),
                            script.plans(),
                            script.defence(),
                            script.personalities(),
                            script.personality())))
            .apply(
                    i,
                    (worker,
                            maxWorkers,
                            ratio,
                            build,
                            margin,
                            soldier,
                            queue,
                            attack,
                            sites,
                            livestock,
                            balance,
                            reserve,
                            dropsite,
                            battle,
                            openings,
                            tail) -> new StrategyScript(
                            worker,
                            maxWorkers,
                            ratio,
                            build,
                            margin,
                            soldier,
                            queue,
                            attack,
                            sites,
                            livestock,
                            balance,
                            reserve,
                            dropsite,
                            battle,
                            openings,
                            tail.camp(),
                            tail.level(),
                            tail.opening(),
                            tail.early(),
                            tail.depth(),
                            tail.expandFrom(),
                            tail.plans(),
                            tail.defence(),
                            tail.personalities(),
                            tail.personality())));

    /** The last eight fields, grouped: a record codec takes at most 16 fields. */
    private record Tail(
            Camp camp,
            Level level,
            String opening,
            int early,
            Depth depth,
            int expandFrom,
            Plans plans,
            Defence defence,
            List<Personality> personalities,
            String personality) {
        static final com.mojang.serialization.MapCodec<Tail> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                        Camp.CODEC.optionalFieldOf("camp", Camp.DEFAULT).forGetter(Tail::camp),
                        Level.CODEC.optionalFieldOf("level", Level.NONE).forGetter(Tail::level),
                        Codec.STRING.optionalFieldOf("opening", "").forGetter(Tail::opening),
                        Codec.intRange(0, 100).optionalFieldOf("early", 0).forGetter(Tail::early),
                        Depth.CODEC.optionalFieldOf("depth", Depth.NONE).forGetter(Tail::depth),
                        Codec.INT
                                .validate(m -> m >= 0 && m <= 240
                                        ? com.mojang.serialization.DataResult.success(m)
                                        : com.mojang.serialization.DataResult.error(
                                                () -> "expandFrom is game minutes from 0 to 240, not " + m))
                                .optionalFieldOf("expandFrom", 0)
                                .forGetter(Tail::expandFrom),
                        Plans.CODEC.optionalFieldOf("plans", Plans.NONE).forGetter(Tail::plans),
                        Defence.CODEC
                                .optionalFieldOf("defence", Defence.DEFAULT)
                                .forGetter(Tail::defence),
                        Personality.CODEC
                                .listOf()
                                .optionalFieldOf("personalities", List.of())
                                .forGetter(Tail::personalities),
                        Codec.STRING.optionalFieldOf("personality", "").forGetter(Tail::personality))
                .apply(i, Tail::new));
    }

    /** The script in {@code json}; a malformed one throws {@link IllegalArgumentException}. */
    public static StrategyScript parse(String json) {
        return CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json))
                .getOrThrow(message -> new IllegalArgumentException("a strategy script: " + message));
    }
}
