package dev.strategos.core.sim.vision;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hasher;
import dev.strategos.core.sim.EntityStore;
import dev.strategos.core.sim.IdentityStore;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.MotionStore;
import dev.strategos.core.sim.NightFactor;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Fog of war's vision (FOW-01, MATCH-07): each tick a unit's or building's disc is moved on its faction's grid, the
 * explored bits rise, and each faction's visibility index is brought up to date. A faction beyond the player factions
 * (Gaia) sees nothing and adds nothing. With {@code explored} every cell starts explored; with {@code revealMap} every
 * cell counts as seen.
 */
@CoreApi
public final class VisionSystem implements MatchSystem {
    private static final int UNSET = -1;

    private final VisionGrid[] grids;
    private final VisibilityIndex[] indices;
    private final TeamView[] teamViews;
    private final BitSet unitUnion = new BitSet();

    private static final class TeamView {
        private final VisionGrid grid;
        private final VisibilityIndex units;
        private final long[] received;
        private final long[] sourceVersions;
        private int projectedSources;
        private boolean projectedAccumulated;
        private long lastProjectedVersion;

        private TeamView(VisionGrid grid, VisibilityIndex units, long[] received, int factions) {
            this.grid = grid;
            this.units = units;
            this.received = received;
            this.sourceVersions = new long[factions];
        }

        private VisionGrid grid() {
            return grid;
        }

        private VisibilityIndex units() {
            return units;
        }

        private long[] received() {
            return received;
        }

        private boolean needsGridProjection(VisionGrid[] grids, int sources, boolean accumulate) {
            if (projectedSources != sources) return true;
            if (accumulate && !projectedAccumulated) return true;
            if (grid.changeVersion() != lastProjectedVersion) return true;
            for (int remaining = sources; remaining != 0; remaining &= remaining - 1) {
                int s = Integer.numberOfTrailingZeros(remaining);
                if (grids[s].changeVersion() != sourceVersions[s]) return true;
            }
            return false;
        }

        private void recordGridProjection(VisionGrid[] grids, int sources, boolean accumulate) {
            projectedSources = sources;
            projectedAccumulated = accumulate;
            lastProjectedVersion = grid.changeVersion();
            for (int remaining = sources; remaining != 0; remaining &= remaining - 1) {
                int s = Integer.numberOfTrailingZeros(remaining);
                sourceVersions[s] = grids[s].changeVersion();
            }
        }

        private void invalidateProjection() {
            projectedSources = 0;
            projectedAccumulated = false;
        }
    }

    private int[] lastCellX = new int[0];
    private int[] lastCellZ = new int[0];
    private int[] lastRadius = new int[0];
    private int[] lastFaction = new int[0];
    private final Map<Integer, int[]> stampedBuildings = new TreeMap<>(); // handle -> faction, cell x, cell z, radius
    private boolean revealed;
    private long seenBuildings = -1;
    private long[] seenStats = new long[0];
    private boolean allExplored;

    public VisionSystem(MatchConfig config) {
        int factions = config.factions();
        grids = new VisionGrid[factions];
        indices = new VisibilityIndex[factions];
        teamViews = new TeamView[factions];
        for (int f = 0; f < factions; f++) {
            grids[f] = new VisionGrid(config.bounds().sizeX(), config.bounds().sizeZ());
            indices[f] = new VisibilityIndex();
        }
    }

    @Override
    public Phase phase() {
        return Phase.WORLD;
    }

    /** Effective vision for queries only. Stamp counts are boolean in a team projection. */
    public VisionGrid grid(int faction) {
        TeamView view = teamViews[faction];
        return view == null ? grids[faction] : view.grid();
    }

    /** Whether cell ({@code x}, {@code z}) is explored by {@code faction}; true when no cell was ever explored. */
    public boolean isExplored(int faction, int x, int z) {
        VisionGrid g = grid(faction);
        return g.pristine() || g.isExplored(x, z);
    }

    /** Effective unit sight, using each contributing faction's existing hysteresis. */
    public VisibilityIndex visibility(int faction) {
        TeamView view = teamViews[faction];
        return view == null ? indices[faction] : view.units();
    }

    @Override
    public void run(MatchState state) {
        long start = state.scratch().systemTimes().start();
        try {
            update(state, true);
        } finally {
            state.scratch().systemTimes().vision(start);
        }
    }

    /** Scenario waves spawn after the normal vision phase; save and restore must see the same stamped units. */
    public void refreshScenarioSpawns(MatchState state) {
        update(state, true);
    }

    /** Reveals the terrain's exploration without granting live sight of units. */
    public void explore(MatchState state, int faction, double x, double z, int radiusBlocks) {
        grids[faction].exploreDisc(
                VisionGrid.cellOf(x), VisionGrid.cellOf(z), (radiusBlocks + DiscOffsets.CELL - 1) / DiscOffsets.CELL);
        projectTeams(state, true);
    }

    private void update(MatchState state, boolean accumulate) {
        NightFactor.refresh(state); // MATCH-16: night's modifiers move only at dusk and dawn, so the stamps re-cut then
        var play = state.config().rules().play();
        if (play.explored() && !allExplored) {
            for (VisionGrid g : grids) {
                g.exploreAll();
            }
            allExplored = true;
        }
        if (play.revealMap()) {
            if (!revealed) {
                resetStamps();
                for (VisionGrid g : grids) {
                    g.revealAll();
                }
                revealed = true;
                allExplored = true;
            }
        } else {
            if (revealed) {
                resetStamps();
                revealed = false;
            }
            stampUnits(state); // a stamp marks its cells explored
            stampBuildings(state);
        }
        updateIndices(state);
        projectTeams(state, accumulate);
    }

    /** Clears the counts and stamps every viewer again from where it stands, after a restore. */
    public void rebuild(MatchState state) {
        resetStamps();
        for (TeamView view : teamViews) {
            if (view != null) view.invalidateProjection();
        }
        revealed = false;
        allExplored = false;
        update(state, false);
    }

    private void resetStamps() {
        for (VisionGrid g : grids) {
            g.clearCounts();
        }
        Arrays.fill(lastCellX, UNSET);
        stampedBuildings.clear();
        seenBuildings = -1;
    }

    private void updateIndices(MatchState state) {
        for (int f = 0; f < indices.length; f++) {
            indices[f].update(f, state.tick(), state.entities(), state.identity(), state.motion(), grids[f]);
        }
    }

    private void projectTeams(MatchState state, boolean accumulate) {
        var diplomacy = state.diplomacy();
        int participants = (1 << grids.length) - 1;
        int researchers = SharedSight.researchers(state, grids.length); // all bits unless sight waits for cartography
        for (int viewer = 0; viewer < grids.length; viewer++) {
            int own = 1 << viewer;
            int allies = diplomacy.hasRelations()
                    ? participants & diplomacy.allyMask(viewer)
                    : diplomacy.teamsLocked() ? participants & ~diplomacy.enemyMask(viewer) : 0;
            // a pair shares when either side has the technology: the viewer's own research opens every ally
            int sources = own | ((researchers & own) != 0 ? allies : allies & researchers);
            TeamView view = teamViews[viewer];
            if (view == null) {
                if (sources == own) continue;
                view = createTeamView(viewer);
            }
            if (view.needsGridProjection(grids, sources, accumulate)) {
                view.grid().project(grids, viewer, sources, view.received(), accumulate);
                view.recordGridProjection(grids, sources, accumulate);
            }
            view.units().project(indices, sources, state.entities(), unitUnion);
        }
    }

    private TeamView createTeamView(int viewer) {
        VisionGrid solo = grids[viewer];
        TeamView view = new TeamView(
                new VisionGrid(solo.cellsX() * DiscOffsets.CELL, solo.cellsZ() * DiscOffsets.CELL),
                new VisibilityIndex(indices[viewer].version()),
                new long[solo.exploredWords()],
                grids.length);
        teamViews[viewer] = view;
        return view;
    }

    private void stampUnits(MatchState state) {
        EntityStore entities = state.entities();
        IdentityStore identity = state.identity();
        MotionStore motion = state.motion();
        int high = entities.highWater();
        if (lastCellX.length < high) {
            int old = lastCellX.length;
            int n = Math.max(high, old * 2);
            lastCellX = Arrays.copyOf(lastCellX, n);
            lastCellZ = Arrays.copyOf(lastCellZ, n);
            lastRadius = Arrays.copyOf(lastRadius, n);
            lastFaction = Arrays.copyOf(lastFaction, n);
            Arrays.fill(lastCellX, old, n, UNSET);
        }
        for (int i = 0; i < high; i++) {
            boolean alive = entities.aliveAt(i);
            int faction = alive ? identity.faction(i) : UNSET;
            if (lastCellX[i] != UNSET && (!alive || faction != lastFaction[i])) {
                grids[lastFaction[i]].unstamp(lastCellX[i], lastCellZ[i], lastRadius[i]);
                lastCellX[i] = UNSET;
            }
            if (!alive || faction < 0 || faction >= grids.length) {
                continue;
            }
            int cx = VisionGrid.cellOf(motion.x(i));
            int cz = VisionGrid.cellOf(motion.z(i));
            int radius = (int) (state.stats().vision(i) / DiscOffsets.CELL);
            if (lastCellX[i] != UNSET) {
                if (lastCellX[i] == cx && lastCellZ[i] == cz && lastRadius[i] == radius) {
                    continue;
                }
                grids[faction].unstamp(lastCellX[i], lastCellZ[i], lastRadius[i]);
            }
            grids[faction].stamp(cx, cz, radius);
            lastCellX[i] = cx;
            lastCellZ[i] = cz;
            lastRadius[i] = radius;
            lastFaction[i] = faction;
        }
    }

    private void stampBuildings(MatchState state) {
        BuildingStore buildings = state.buildings();
        if (buildings.empty() && stampedBuildings.isEmpty()) {
            return;
        }
        if (!buildingsMoved(state)) { // nothing placed, lost, finished or modified: the stamps stand
            return;
        }
        for (Iterator<Map.Entry<Integer, int[]>> it =
                        stampedBuildings.entrySet().iterator();
                it.hasNext(); ) {
            Map.Entry<Integer, int[]> e = it.next();
            if (!buildings.alive(e.getKey())) {
                int[] s = e.getValue();
                grids[s[0]].unstamp(s[1], s[2], s[3]);
                it.remove();
            }
        }
        int visionPath = state.stats().path(CorePaths.VISION);
        boolean night = NightFactor.active(state);
        double nightScale = night ? NightFactor.multiplier(state.templates(), true) : 1;
        int lightPath = night ? state.stats().path(CorePaths.VISION_LIGHT) : -1;
        for (int handle : buildings.handles()) {
            int faction = buildings.faction(handle);
            if (faction < 0 || faction >= grids.length || buildings.state(handle) < BuildingStore.CONSTRUCTING) {
                continue;
            }
            double range = CorePaths.DEFAULT_VISION * nightScale; // a template without a range: the default, dimmed
            if (visionPath >= 0) { // the faction's value: a phase's +2 vision reaches its buildings (TECH-02)
                double v = state.stats().blockValue(buildings.template(handle), faction, visionPath);
                if (!Double.isNaN(v)) {
                    range = v; // at night the faction's night modifier has scaled it already
                }
            }
            if (lightPath >= 0) { // a torch or a campfire: the light's radius holds at night (MATCH-16)
                double light = state.stats().blockValue(buildings.template(handle), faction, lightPath);
                if (!Double.isNaN(light) && light > range) {
                    range = light;
                }
            }
            int[] s = {
                faction,
                VisionGrid.cellOf(buildings.anchorX(handle)),
                VisionGrid.cellOf(buildings.anchorZ(handle)),
                (int) (range / DiscOffsets.CELL)
            };
            int[] was = stampedBuildings.get(handle);
            if (was != null) {
                if (Arrays.equals(was, s)) {
                    continue;
                }
                grids[was[0]].unstamp(was[1], was[2], was[3]);
            }
            grids[faction].stamp(s[1], s[2], s[3]);
            stampedBuildings.put(handle, s);
        }
    }

    /** Whether a building was placed, lost, finished or changed state, or a faction's modifiers moved, since the last look. */
    private boolean buildingsMoved(MatchState state) {
        boolean moved = state.buildings().changes() != seenBuildings;
        seenBuildings = state.buildings().changes();
        if (seenStats.length != grids.length) {
            seenStats = new long[grids.length];
            Arrays.fill(seenStats, -1);
        }
        for (int f = 0; f < grids.length; f++) {
            long v = state.stats().version(f);
            if (v != seenStats[f]) {
                seenStats[f] = v;
                moved = true;
            }
        }
        return moved;
    }

    private boolean pristine() {
        for (int f = 0; f < grids.length; f++) {
            if (!grids[f].pristine() || !indices[f].pristine()) {
                return false;
            }
        }
        return true;
    }

    /** Factions, then per faction its explored words and its hysteresis pairs, each with a length; none when pristine. */
    public List<Long> save() {
        if (pristine()) {
            return List.of();
        }
        List<Long> out = new ArrayList<>();
        out.add((long) grids.length);
        for (int f = 0; f < grids.length; f++) {
            List<Long> explored = grids[f].saveExplored();
            out.add((long) explored.size());
            out.addAll(explored);
            List<Long> pairs = indices[f].saveHysteresis();
            out.add((long) (pairs.size() / 2));
            out.addAll(pairs);
        }
        return out;
    }

    public void restore(List<Long> data) {
        if (data.isEmpty()) {
            return;
        }
        int at = 0;
        if (data.get(at++) != grids.length) {
            throw new IllegalArgumentException(
                    "a saved vision of " + data.get(0) + " factions for a match of " + grids.length);
        }
        for (int f = 0; f < grids.length; f++) {
            int words = Math.toIntExact(data.get(at++));
            grids[f].restoreExplored(data.subList(at, at + words));
            at += words;
            int pairs = Math.toIntExact(data.get(at++));
            indices[f].restoreHysteresis(data.subList(at, at + 2 * pairs));
            at += 2 * pairs;
        }
    }

    /** Fixed viewer/word order; empty when no viewer has ever received exploration from an ally. */
    public List<Long> saveReceived() {
        if (!hasReceived()) return List.of();
        int words = grids[0].exploredWords();
        List<Long> out = new ArrayList<>(grids.length * words);
        for (TeamView view : teamViews) {
            for (int word = 0; word < words; word++) {
                out.add(view == null ? 0L : view.received()[word]);
            }
        }
        return List.copyOf(out);
    }

    /** Restore the received section before rebuilding the effective projections against current diplomacy. */
    public void restoreReceived(List<Long> data) {
        int words = grids[0].exploredWords();
        if (!data.isEmpty() && data.size() != grids.length * words) {
            throw new IllegalArgumentException("invalid received exploration length");
        }
        for (int at = 0; at < data.size(); at++) {
            if ((data.get(at) & ~grids[0].validBits(at % words)) != 0) {
                throw new IllegalArgumentException("received exploration outside the map");
            }
        }
        for (int viewer = 0; viewer < grids.length; viewer++) {
            TeamView view = teamViews[viewer];
            if (view != null) {
                Arrays.fill(view.received(), 0);
                view.invalidateProjection();
            }
            if (data.isEmpty()) continue;
            for (int word = 0; word < words; word++) {
                long received = data.get(viewer * words + word);
                if (received == 0) continue;
                if (view == null) view = createTeamView(viewer);
                view.received()[word] = received;
            }
        }
    }

    /** Hash the saved received section separately from the unchanged solo vision format. */
    public long mixReceived(long h) {
        if (!hasReceived()) return h;
        h = Hasher.mix(h, grids.length);
        int words = grids[0].exploredWords();
        for (TeamView view : teamViews) {
            for (int word = 0; word < words; word++) {
                h = Hasher.mix(h, view == null ? 0L : view.received()[word]);
            }
        }
        return h;
    }

    private boolean hasReceived() {
        for (TeamView view : teamViews) {
            if (view == null) continue;
            for (long word : view.received()) {
                if (word != 0) return true;
            }
        }
        return false;
    }

    /** Hashes the explored cells and the hysteresis; nothing while pristine, so older states keep their hashes. */
    public long mix(long h) {
        if (pristine()) {
            return h;
        }
        for (int f = 0; f < grids.length; f++) {
            h = grids[f].mixExplored(h);
            h = indices[f].mixHysteresis(h);
            h = Hasher.mix(h, f);
        }
        return h;
    }
}
