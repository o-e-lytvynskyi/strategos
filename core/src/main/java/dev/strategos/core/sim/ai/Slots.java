package dev.strategos.core.sim.ai;

/** What each number of a scripted player's {@link AiMemory} holds. */
public final class Slots {
    /** The build order's step. */
    public static final int STEP = 0;
    /** One more than the count of the step's building when the step began; 0 before. */
    public static final int STEP_BASE = 1;
    /** The next site to try. */
    public static final int SITE = 2;
    /** One more than the tick a building was last placed; 0 before. */
    public static final int PLACED = 3;
    /** The waves launched. */
    public static final int WAVE = 4;
    /** One more than the tick the current wave mustered; 0 while none musters. */
    public static final int MUSTER = 5;
    /** The tick of the last command sent. */
    static final int LAST_COMMAND = 6;
    /** The commands sent so far. */
    static final int COMMANDS = 7;
    /** One more than the packed corner of the last site found (AI-02), skipped at the next search; 0 before. */
    public static final int LAST_SITE = 8;
    /** One more than the tick the build order's next building came due unplaced (AI-02's reserve); 0 while none. */
    public static final int DUE_SINCE = 9;
    /** One more than the tick a dropsite by a far node came due unaffordable (AI-02's reserve); 0 while none. */
    public static final int EXPAND_SINCE = 10;

    /** One more than the handle of the enemy the wave focuses (AI-03); 0 while none. */
    public static final int FOCUS = 11;
    /** The wave's state (AI-03): 0 none out, 1 out, 2 going home. */
    public static final int FIGHT = 12;
    /** One more than the tick the composition was last planned; 0 before. */
    static final int PLAN_AT = 13;
    /** What the plan wants trained, in permille: spearmen, archers << 16, horsemen << 32. */
    static final int WANT = 14;
    /** The retreats ordered so far. */
    public static final int RETREATS = 15;

    /** 1 when the last think of the wave's fight stood at the enemy centre and saw no enemy soldier near it (the way is clear), else 0. */
    public static final int CLEAR = 16;

    /** One more than the index of the opening drawn at the first think (AI-04); 0 before the draw. */
    static final int OPENING = 17;
    /** One more than the tick of the last wave's leaving (an attack's tick); 0 before any. */
    public static final int LAST_ATTACK = 18;
    /** One more than the tick of the last lost building the rebuilder handled; 0 before any. */
    public static final int REBUILD = 19;
    /** One more than the packed corner of the wave's camp (its cosmetic blocks stand); 0 while none. */
    static final int CAMP = 20;
    /** One more than the camp's ground level, a block row. */
    static final int CAMP_Y = 21;
    /** One more than the tick the bell was rung (AI-04's defence); 0 while it is not. */
    public static final int BELL = 22;
    /** One more than the tick an enemy was last seen within 32 blocks of the base's centre; 0 before. */
    public static final int NEAR = 23;
    /** One more than the tick the defence last had a fight at home (a blow, or an enemy soldier near); 0 before. */
    public static final int THREAT = 24;
    /** One more than the tick the defence's current fight began, for a level's reaction delay (AI-05); 0 before. */
    public static final int ALERT_SINCE = 25;

    /** One more than the tick the current exploring worker was sent (AI-18); 0 before: one scout at a time. */
    public static final int SCOUT = 26;

    /** The waypoints of the sweep of the enemy's ground a wave has been sent to, once nothing of the enemy is in sight. */
    static final int SWEEP = 27;

    /** One more than the tick a soldier of ours stood at the enemy's start and saw no centre (QA-12's mop-up); 0 before. */
    public static final int FELL = 28;

    /** The most enemy soldiers seen at once in the last {@code AttackManager.SEEN_FOR} ticks (QA-12); 0 before. */
    public static final int SEEN = 29;
    /** One more than the tick of that sighting; 0 before. */
    public static final int SEEN_AT = 30;

    /** One more than the handle of the enemy building the wave is capturing (AI-08); 0 while none. */
    public static final int CAPTURE = 31;
    /** One more than the tick that capture began; 0 while none. */
    public static final int CAPTURE_SINCE = 32;
    /** One more than the tick of the last garrisoning ordered in defence (AI-08); 0 before. */
    public static final int GARRISONED = 33;

    /**
     * Reserved, unused since M11 T6: the technology the priority list waits to pay for (AI-09) is a standing request in
     * the treasury now (it was: one more than the tick it first came due, shifted left 16 bits, with the technology's net
     * index plus one in the low bits). The slot stays so the memory's layout does not move; an old save's value is
     * ignored.
     */
    public static final int TECH_DUE = 34;

    /**
     * AI-09 (T25b): the build order's steps passed over while a phase was saved for, a nibble per step (up to {@value
     * dev.strategos.core.sim.ai.board.BuildOrder#SKIPPABLE}): the step's building count when it was passed over plus one (capped at 15); 0 for a step not
     * passed over.
     */
    public static final int SKIPPED = 35;

    /** AI-07: bitmask of map start slot indices positively observed by this faction or its allies. */
    public static final int STARTS_SCOUTED = 36;

    /** AI-07: handle of the unit currently assigned to scout unscouted starts; 0 while none. */
    public static final int SCOUT_UNIT = 37;

    /** AI-07: one more than the index of the start slot {@link #SCOUT_UNIT} is heading toward; 0 while none. */
    public static final int SCOUT_TARGET = 38;

    /**
     * AI-12: the enemy's soldiers by role as last seen (spearmen, archers << 16, horsemen << 32): what a re-plan counters
     * when none stands in sight; 0 before any was seen.
     */
    public static final int SEEN_MIX = 39;

    /** AI-12: one more than the tick the last raid or rush left or fell back; 0 before any. */
    public static final int LAST_SORTIE = 40;

    /**
     * AI-13: one more than the handle of the civic centre whose bell is rung (the all clear goes there); 0 while none
     * rings, or for a bell an old save rang at the main centre ({@link #BELL} set, this 0).
     */
    public static final int BELL_CENTRE = 41;

    /** AI-14: one more than the index of the personality it plays in the script's {@code personalities}; 0 before the draw. */
    public static final int PERSONALITY = 42;

    private Slots() {}
}
