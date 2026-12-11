package dev.strategos.core.client.model;

import dev.strategos.core.client.territory.ClientTerritory;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.RelicState;
import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.core.protocol.TerritoryUpdate;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.protocol.UnitSummary;
import dev.strategos.core.protocol.VisionDelta;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * What the client knows of its match (NET-08): the units its faction knows, from the last {@code unit_summary}, a full
 * frame, so each replaces the last (a frame of another match, or older than the one held, is ignored); each unit's hit
 * points from {@code unit_hud}, whole until told otherwise; and the details its {@code ui_query} asked for.
 */
public final class ClientMatchModel {
    /** An active hold-to-win countdown shown in the HUD (MATCH-10). */
    public record Countdown(int condition, int holder, long endTick) {}

    private final TreeMap<Integer, FactionState> factionStates = new TreeMap<>();
    private @Nullable BuildingState buildings;
    private @Nullable BuildingMemoryState buildingMemory;
    private @Nullable DepositState deposits;
    private @Nullable RelicState relics;
    private boolean groundRelic;
    private @Nullable MatchNews end;
    private @Nullable MatchNews alert;
    private @Nullable MatchNews wave;
    private int waves;
    private int alerts;
    private @Nullable MatchNews phase;
    private int phases;
    private int clears;
    private long defeatedMask;
    private final List<Countdown> countdowns = new ArrayList<>();
    private long latestTick = -1;

    private int matchId = -1;
    private @Nullable ScenarioObjectivesView objectives;
    private long tick = -1;
    private List<UnitSummary.Entry> units = List.of();
    private final Map<Integer, Integer> health = new HashMap<>();
    private int[] slotOfIndex = new int[0]; // a unit's place in {@code units} by index, -1 for none
    private long[] hitAt = new long[0]; // when a unit's hit points last fell, by index, in milliseconds
    private List<UnitDetail.Unit> details = List.of();

    private final ClientTerritory territory = new ClientTerritory();
    private int visionCellsX;
    private int visionCellsZ;
    private long[] visibleBits = new long[0];
    private long[] exploredBits = new long[0];
    private int visionRevision;

    /** Takes a frame: the joined match's, newer than the last; a new match's replaces everything. */
    public void accept(UnitSummary frame, int joinedMatch) {
        if (frame.matchId() != joinedMatch) {
            return;
        }
        if (frame.matchId() == matchId && frame.tick() <= tick) {
            return;
        }
        matchId = frame.matchId();
        tick = frame.tick();
        latestTick = Math.max(latestTick, frame.tick());
        units = frame.units();
        int most = -1;
        for (int k = 0; k < units.size(); k++) {
            most = Math.max(most, units.get(k).index());
        }
        if (slotOfIndex.length <= most) {
            slotOfIndex = new int[Math.max(most + 1, slotOfIndex.length * 2)];
        }
        Arrays.fill(slotOfIndex, -1);
        for (int k = 0; k < units.size(); k++) {
            slotOfIndex[units.get(k).index()] = k;
        }
    }

    /** Takes hit points that changed: the joined match's. */
    public void accept(UnitHud hud, int joinedMatch) {
        accept(hud, joinedMatch, System.currentTimeMillis());
    }

    /** As {@link #accept(UnitHud, int)}, at {@code nowMillis}: a unit whose hit points fell was hit then (CMB-17). */
    public void accept(UnitHud hud, int joinedMatch, long nowMillis) {
        if (hud.matchId() != joinedMatch) {
            return;
        }
        for (UnitHud.Entry e : hud.units()) {
            int before = health(e.index());
            health.put(e.index(), e.health());
            if (e.health() < before) {
                if (hitAt.length <= e.index()) {
                    hitAt = Arrays.copyOf(hitAt, Math.max(e.index() + 1, hitAt.length * 2));
                }
                hitAt[e.index()] = nowMillis;
            }
        }
    }

    /** The unit of index {@code index} in the last frame, or null when the frame holds none (CMB-17). */
    public UnitSummary.@Nullable Entry unit(int index) {
        int slot = index >= 0 && index < slotOfIndex.length ? slotOfIndex[index] : -1;
        return slot < 0 ? null : units.get(slot);
    }

    /** When unit {@code index}'s hit points last fell, in milliseconds; {@link Long#MIN_VALUE} when never (CMB-17). */
    public long hitAt(int index) {
        return index < hitAt.length && hitAt[index] != 0 ? hitAt[index] : Long.MIN_VALUE;
    }

    /** Takes the player's faction's state: the joined match's, newer ticks only (ECO-01). */
    public void accept(FactionState state, int joinedMatch) {
        if (state.matchId() != joinedMatch) return;
        FactionState current = faction();
        if (current != null && current.matchId() != joinedMatch) factionStates.clear();
        FactionState last = factionStates.get(state.faction());
        if (last == null || state.tick() >= last.tick()) {
            factionStates.put(state.faction(), state);
            latestTick = Math.max(latestTick, state.tick());
        }
    }

    /** Takes the buildings the player knows of: the joined match's, newer ticks only (BLD-01). */
    public void accept(BuildingState state, int joinedMatch) {
        BuildingState last = buildings;
        if (state.matchId() == joinedMatch
                && (last == null || last.matchId() != joinedMatch || state.tick() >= last.tick())) {
            buildings = state;
            latestTick = Math.max(latestTick, state.tick());
        }
    }

    /** Replace the joined viewer's observed markers at the same or a newer tick. */
    public void accept(BuildingMemoryState state, int joinedMatch) {
        BuildingMemoryState last = buildingMemory;
        if (state.matchId() == joinedMatch
                && (last == null || last.matchId() != joinedMatch || state.tick() >= last.tick())) {
            buildingMemory = state;
        }
    }

    /** Takes newer objective revisions for the joined match. */
    public void accept(ScenarioObjectivesView view, int joinedMatch) {
        ScenarioObjectivesView last = objectives;
        if (view.matchId() == joinedMatch
                && (last == null || last.matchId() != joinedMatch || view.revision() > last.revision())) {
            objectives = view;
        }
    }

    public @Nullable ScenarioObjectivesView scenarioObjectives() {
        return objectives;
    }

    /** Takes the match's deposits: the joined match's, newer ticks only (ECO-08). */
    public void accept(DepositState state, int joinedMatch) {
        DepositState last = deposits;
        if (state.matchId() == joinedMatch
                && (last == null || last.matchId() != joinedMatch || state.tick() >= last.tick())) {
            deposits = state;
        }
    }

    /** Takes the match's relics: the joined match's, newer ticks only (MATCH-10). */
    public void accept(RelicState state, int joinedMatch) {
        RelicState last = relics;
        if (state.matchId() == joinedMatch
                && (last == null || last.matchId() != joinedMatch || state.tick() >= last.tick())) {
            relics = state;
            groundRelic = state.relics().stream().anyMatch(r -> r.kind() == RelicState.GROUND);
        }
    }

    /** Whether a relic lies on the ground, as of the last relic state: kept as it comes, so a card build asks for free. */
    public boolean relicOnGround() {
        return groundRelic;
    }

    /** The match's relics and where each is, as the server last sent them; empty before the first state or without relics. */
    public List<RelicState.Entry> relics() {
        RelicState r = relics;
        return r == null ? List.of() : r.relics();
    }

    /** A late join or reload receives the same terminal result through match_state, without replaying old news. */
    public void accept(MatchStateMsg state, int joinedMatch) {
        if (state.matchId() == joinedMatch) {
            latestTick = Math.max(latestTick, state.tick());
        }
        var result = state.results();
        if (state.matchId() == joinedMatch && state.lifecycle() == MatchStateMsg.Lifecycle.ENDED && result != null) {
            accept(
                    new MatchNews(
                            state.matchId(),
                            state.tick(),
                            MatchNews.ENDED,
                            result.winner(),
                            result.endedAt(),
                            0,
                            0,
                            result.winners()),
                    joinedMatch);
        }
    }

    /**
     * Takes match news (MATCH-01, UI-12, MATCH-10): the joined match's defeats, its end, its alerts, its phase
     * notices (TECH-02) and active victory countdowns.
     */
    public void accept(MatchNews news, int joinedMatch) {
        if (news.matchId() != joinedMatch) {
            return;
        }
        latestTick = Math.max(latestTick, news.tick());
        if (news.kind() == MatchNews.ENDED) {
            end = news;
        } else if (news.kind() == MatchNews.WAVE) {
            wave = news;
            waves++;
        } else if (news.kind() == MatchNews.ALERT) {
            alert = news;
            alerts++;
        } else if (news.kind() == MatchNews.PHASE) {
            phase = news;
            phases++;
        } else if (news.kind() == MatchNews.DEFEATED && news.faction() >= 0 && news.faction() < 64) {
            defeatedMask |= 1L << news.faction();
        } else if (news.kind() == MatchNews.COUNTDOWN_START) {
            removeCountdown(news.condition(), news.faction());
            countdowns.add(new Countdown(news.condition(), news.faction(), news.ticks()));
            countdowns.sort(Comparator.comparingLong(Countdown::endTick)
                    .thenComparingInt(Countdown::condition)
                    .thenComparingInt(Countdown::holder));
        } else if (news.kind() == MatchNews.COUNTDOWN_CANCEL) {
            removeCountdown(news.condition(), news.faction());
        }
    }

    private void removeCountdown(int condition, int holder) {
        countdowns.removeIf(c -> c.condition() == condition && c.holder() == holder);
    }

    /** Active victory countdowns in display order (soonest to finish first). */
    public List<Countdown> countdowns() {
        return List.copyOf(countdowns);
    }

    /** The match's end, once it came; null while it goes on. */
    public @Nullable MatchNews end() {
        return end;
    }

    /** The latest under-attack alert (UI-12), or null before any. */
    public @Nullable MatchNews alert() {
        return alert;
    }

    /** The latest phase notice (TECH-02), or null before any. */
    public @Nullable MatchNews phase() {
        return phase;
    }

    /** How many phase notices came, for a new one to be noticed. */
    public int phases() {
        return phases;
    }

    /** The latest announced wave (AI-17), or null before any. */
    public @Nullable MatchNews wave() {
        return wave;
    }

    /** How many waves were announced, for a new one to be noticed. */
    public int waves() {
        return waves;
    }

    /** How many alerts came, for a new one to be noticed. */
    public int alerts() {
        return alerts;
    }

    /** Whether faction {@code faction} was defeated. */
    public boolean defeated(int faction) {
        return faction >= 0 && faction < 64 && (defeatedMask & (1L << faction)) != 0;
    }

    /** The buildings the player knows of; empty before the first state. */
    public List<BuildingState.Entry> buildings() {
        BuildingState b = buildings;
        return b == null ? List.of() : b.buildings();
    }

    /**
     * The building whose footprint holds match-local column ({@code x}, {@code z}), by its template's blueprint in
     * {@code templates}, or null: what a click on a building's block picks (BLD-01).
     */
    public BuildingState.@Nullable Entry buildingAt(TemplateSet templates, int x, int z) {
        for (BuildingState.Entry e : buildings()) {
            Blueprint bp = templates.blueprint(e.template());
            if (bp == null) {
                continue;
            }
            if (holds(Footprint.of(bp, e.x(), e.z(), e.rotation()).columns(bp), x, z)) {
                return e;
            }
        }
        return null;
    }

    /** Last-observed markers for display; these never participate in live-building picking. */
    public List<BuildingMemoryState.Entry> buildingMemory() {
        BuildingMemoryState memory = buildingMemory;
        return memory == null ? List.of() : memory.entries();
    }

    /** The match's deposits; empty before the first state. */
    public List<DepositState.Entry> deposits() {
        DepositState d = deposits;
        return d == null ? List.of() : d.deposits();
    }

    /** The deposit whose footprint holds match-local column ({@code x}, {@code z}), or null (ECO-08). */
    public DepositState.@Nullable Entry depositAt(TemplateSet templates, int x, int z) {
        for (DepositState.Entry e : deposits()) {
            Blueprint bp = templates.blueprint(e.template());
            if (bp != null && holds(Footprint.of(bp, e.x(), e.z(), 0).columns(bp), x, z)) {
                return e;
            }
        }
        return null;
    }

    private static boolean holds(int[] columns, int x, int z) {
        for (int cell : columns) {
            if ((cell >>> 16) == x && (cell & 0xFFFF) == z) {
                return true;
            }
        }
        return false;
    }

    /** The last faction state of the joined match, or null before the first. */
    public @Nullable FactionState faction() {
        var first = factionStates.firstEntry();
        return first == null ? null : first.getValue();
    }

    public @Nullable FactionState faction(int slot) {
        return factionStates.get(slot);
    }

    /** Takes the details the last query asked for: the joined match's. */
    public void accept(UnitDetail detail, int joinedMatch) {
        if (detail.matchId() == joinedMatch) {
            details = detail.units();
        }
    }

    /** The unit at {@code index}'s hit points in 255ths of its most: {@link UnitHud#WHOLE} unless told otherwise. */
    public int health(int index) {
        return health.getOrDefault(index, UnitHud.WHOLE);
    }

    public List<UnitDetail.Unit> details() {
        return details;
    }

    /** The territory grid the server sent (TERR-01); empty before the first version. */
    public ClientTerritory territory() {
        return territory;
    }

    /** Takes a part of the joined match's territory; another match's is ignored. */
    public void acceptTerritory(TerritoryUpdate update, int joinedMatch) {
        if (update.matchId() == joinedMatch) {
            territory.accept(update);
        }
    }

    /** Takes a vision delta of the joined match. */
    public void acceptVision(VisionDelta delta, int joinedMatch) {
        if (delta.matchId() != joinedMatch) {
            return;
        }
        int cells = delta.cellsX() * delta.cellsZ();
        int words = (cells + 63) / 64;
        if (delta.full()) {
            visionCellsX = delta.cellsX();
            visionCellsZ = delta.cellsZ();
            visibleBits = new long[words];
            exploredBits = new long[words];
            for (int idx : delta.visible()) {
                visibleBits[idx >> 6] |= 1L << (idx & 63);
            }
            for (int idx : delta.explored()) {
                exploredBits[idx >> 6] |= 1L << (idx & 63);
            }
            visionRevision++;
        } else {
            if (visibleBits.length != words) {
                return;
            }
            for (int idx : delta.visible()) {
                visibleBits[idx >> 6] ^= 1L << (idx & 63);
            }
            for (int idx : delta.explored()) {
                exploredBits[idx >> 6] |= 1L << (idx & 63);
            }
            visionRevision++;
        }
    }

    public boolean isVisible(int cellX, int cellZ) {
        if (cellX < 0 || cellX >= visionCellsX || cellZ < 0 || cellZ >= visionCellsZ) {
            return false;
        }
        int i = cellZ * visionCellsX + cellX;
        return (visibleBits[i >> 6] & (1L << (i & 63))) != 0;
    }

    public boolean isExplored(int cellX, int cellZ) {
        if (cellX < 0 || cellX >= visionCellsX || cellZ < 0 || cellZ >= visionCellsZ) {
            return false;
        }
        int i = cellZ * visionCellsX + cellX;
        return (exploredBits[i >> 6] & (1L << (i & 63))) != 0;
    }

    public int visionCellsX() {
        return visionCellsX;
    }

    public int visionCellsZ() {
        return visionCellsZ;
    }

    /**
     * Bumps whenever {@link #acceptVision} changes the grids; the shroud rebuilds pages when this moves (FOW-07). Zero
     * after {@link #clear()}.
     */
    public int visionRevision() {
        return visionRevision;
    }

    /**
     * The visible bitset the shroud reads (FOW-07); length {@code (visionCellsX × visionCellsZ + 63) / 64}, empty when
     * no vision has arrived. Not copied — callers must not mutate it.
     */
    public long[] visibleBits() {
        return visibleBits;
    }

    /**
     * The explored bitset the shroud reads (FOW-07); same length as {@link #visibleBits()}. Not copied — callers must
     * not mutate it.
     */
    public long[] exploredBits() {
        return exploredBits;
    }

    /** How many times the model forgot a match; a reader holding counters of its news resets them when this moves. */
    public int clears() {
        return clears;
    }

    /** Forgets the match: the player left it. */
    public void clear() {
        objectives = null;
        clears++;
        factionStates.clear();
        buildings = null;
        buildingMemory = null;
        deposits = null;
        relics = null;
        groundRelic = false;
        end = null;
        alert = null;
        alerts = 0;
        wave = null;
        waves = 0;
        phase = null;
        phases = 0;
        defeatedMask = 0;
        countdowns.clear();
        latestTick = -1;
        matchId = -1;
        tick = -1;
        units = List.of();
        health.clear();
        Arrays.fill(slotOfIndex, -1);
        Arrays.fill(hitAt, 0);
        details = List.of();
        visionCellsX = 0;
        visionCellsZ = 0;
        visibleBits = new long[0];
        exploredBits = new long[0];
        visionRevision = 0;
        territory.clear();
    }

    public List<UnitSummary.Entry> units() {
        return units;
    }

    public long tick() {
        return tick;
    }

    /** Latest simulation tick observed from any joined-match payload (including states/news when no unit moved). */
    public long latestTick() {
        return latestTick;
    }
}
