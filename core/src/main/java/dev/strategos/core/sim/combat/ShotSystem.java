package dev.strategos.core.sim.combat;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.Footprint;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.MatchSystem;
import dev.strategos.core.sim.Phase;
import dev.strategos.core.sim.ShotFired;
import dev.strategos.core.sim.ShotLanded;
import dev.strategos.core.sim.ShotRequested;
import dev.strategos.core.sim.UnitStruck;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.spatial.UnitFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;

/** Landing-point impacts: preferred full target handle first, otherwise the lowest-index live footprint. */
public final class ShotSystem implements MatchSystem {
    private final ShotStore store;
    /** Pre-MOVEMENT target position is transient: flat matches keep pose-only persisted motion and legacy hashes. */
    private record Pending(ShotRequested request, double targetX, double targetZ) {}

    private final ArrayList<Pending> pending = new ArrayList<>();
    private final Splash splash = new Splash();
    private final IntConsumer candidate = this::candidate;
    private @Nullable MatchState queryState;
    private ShotStore.@Nullable Shot queryShot;
    private int selected;

    public ShotSystem(ShotStore store) {
        this.store = store;
    }

    /** The match kernel's shot system listens to UNIT_AI intents and freezes them in COMBAT. */
    public ShotSystem(MatchState state) {
        this(state.shots());
        state.bus().subscribe(ShotRequested.class, request -> {
            int target = request.target();
            boolean unit = !request.ground()
                    && !BuildingStore.isBuilding(target)
                    && state.entities().isAlive(target);
            int index = unit ? Handle.index(target) : -1;
            pending.add(new Pending(
                    request,
                    unit ? state.motion().x(index) : 0,
                    unit ? state.motion().z(index) : 0));
        });
    }

    @Override
    public Phase phase() {
        return Phase.COMBAT;
    }

    @Override
    public void run(MatchState state) {
        long start = state.scratch().combatTimes().start();
        step(state);
        state.scratch().combatTimes().shots(start);
    }

    private void step(MatchState state) {
        release(state);
        List<ShotStore.Shot> due = store.takeDue(state.tick());
        if (due.isEmpty()) return;
        double radius = 0;
        // a horseman's or a hull's wider body widens the query only while one of its class lives
        boolean large = state.hasLiveLargeUnits();
        boolean naval = state.hasLiveNavalUnits();
        for (UnitTemplate template : state.templates().all()) {
            if (!template.isBuilding()
                    && (large || !template.mobility().equals("large"))
                    && (naval || !template.mobility().equals("naval"))) {
                radius = Math.max(radius, template.radius());
            }
        }
        queryState = state;
        for (ShotStore.Shot shot : due) {
            selected = Handle.NONE;
            if (BuildingStore.isBuilding(shot.target())) {
                if (state.buildings().alive(shot.target()) && containsBuilding(state, shot.target(), shot)) {
                    selected = shot.target();
                }
            } else if (shot.target() != Handle.NONE
                    && state.entities().isAlive(shot.target())
                    && !state.garrisoned(Handle.index(shot.target()))
                    && contains(state, Handle.index(shot.target()), shot)) {
                selected = shot.target();
            } else if (shot.target() != Handle.NONE || shot.splashRadius() == 0) {
                queryShot = shot;
                state.spatial().forEachInRadius(shot.landingX(), shot.landingZ(), radius, UnitFilter.ANY, candidate);
            }
            state.outputs()
                    .add(new ShotLanded(
                            shot.shooter(),
                            shot.target(),
                            selected,
                            shot.release(),
                            shot.landingX(),
                            shot.landingY(),
                            shot.landingZ(),
                            state.tick()));
            if (selected != Handle.NONE) {
                Damage d = shot.damage();
                state.queueDamage(new Damage(
                        selected,
                        d.attacker(),
                        d.hack(),
                        d.pierce(),
                        d.crush(),
                        d.fire(),
                        d.bonuses(),
                        d.lethal(),
                        d.sourceFaction(),
                        d.siege()));
            }
            if (shot.splashRadius() > 0) {
                long start = state.scratch().systemTimes().start();
                splash.applySplash(state, shot, selected);
                state.scratch().systemTimes().splash(start); // PERF-18
            }
        }
        queryShot = null;
        queryState = null;
    }

    private void release(MatchState state) {
        if (pending.isEmpty()) return;
        for (int i = 0; i < pending.size(); i++) {
            Pending row = pending.get(i);
            ShotRequested request = row.request();
            boolean town = BuildingStore.isBuilding(request.shooter()); // CMB-07: a building's arrow
            if (!(town
                    ? state.buildings().alive(request.shooter())
                    : state.entities().isAlive(request.shooter()))) {
                continue;
            }
            boolean building = !request.ground() && BuildingStore.isBuilding(request.target());
            if (!request.ground()) {
                if (building) {
                    if (!state.buildings().alive(request.target())) {
                        continue;
                    }
                } else if (!state.entities().isAlive(request.target())
                        || state.garrisoned(Handle.index(request.target()))) {
                    continue;
                }
            }
            int shooter = Handle.index(request.shooter());
            double tx;
            double ty;
            double tz;
            double vx;
            double vz;
            if (request.ground()) {
                tx = request.cellX() + 0.5;
                ty = request.cellY();
                tz = request.cellZ() + 0.5;
                vx = 0;
                vz = 0;
                if (!town && Engagement.cellGap(state, shooter, tx, tz) > request.range()) continue;
            } else if (building) {
                if (!town && Engagement.buildingGap(state, shooter, request.target()) > request.range()) continue;
                Footprint at = state.footprintOf(request.target());
                tx = at.anchorX() + at.spanX() / 2.0;
                ty = state.buildings().baseY(request.target())
                        + state.blueprintOf(request.target()).sizeY() / 2.0;
                tz = at.anchorZ() + at.spanZ() / 2.0;
                vx = 0;
                vz = 0;
            } else {
                int target = Handle.index(request.target());
                if (!town && Engagement.gap(state, shooter, target) > request.range()) continue;
                vx = state.surfaces().version() == 0
                        ? state.motion().x(target) - row.targetX()
                        : state.motion().vx(target);
                vz = state.surfaces().version() == 0
                        ? state.motion().z(target) - row.targetZ()
                        : state.motion().vz(target);
                UnitTemplate body = state.templates().byIndex(state.identity().templateIndex(target));
                tx = state.motion().x(target);
                ty = state.motion().y(target) + body.height() / 2;
                tz = state.motion().z(target);
            }
            double fromX;
            double fromY;
            double fromZ;
            if (town) {
                Footprint at = state.footprintOf(request.shooter());
                fromX = at.anchorX() + at.spanX() / 2.0;
                fromY = state.buildings().baseY(request.shooter())
                        + state.blueprintOf(request.shooter()).sizeY();
                fromZ = at.anchorZ() + at.spanZ() / 2.0;
            } else {
                UnitTemplate shooterBody =
                        state.templates().byIndex(state.identity().templateIndex(shooter));
                fromX = state.motion().x(shooter);
                fromY = state.motion().y(shooter) + shooterBody.height() * 0.75;
                fromZ = state.motion().z(shooter);
            }
            int splashRadius = town ? 0 : splashRadiusMilli(state, shooter);
            boolean splashFriendlyFire = splashRadius > 0 && splashFriendlyFire(state, shooter);
            ShotStore.Shot shot = store.launch(
                    state.config().seed(),
                    state.tick(),
                    new ShotStore.Launch(
                            fromX,
                            fromY,
                            fromZ,
                            tx,
                            ty,
                            tz,
                            vx,
                            vz,
                            request.speed(),
                            request.spread(),
                            DamageOrigins.captureAttack(state, request.damage())
                                    .withSiege(!town && Siege.isSiege(state, shooter)),
                            splashRadius,
                            splashFriendlyFire));
            ShotStore.Release from = Objects.requireNonNull(shot.release());
            state.outputs()
                    .add(new ShotFired(
                            shot.shooter(),
                            shot.target(),
                            from.x(),
                            from.y(),
                            from.z(),
                            shot.landingX(),
                            shot.landingY(),
                            shot.landingZ(),
                            from.tick(),
                            shot.landTick(),
                            splashRadius));
            if (!town && !request.ground()) state.outputs().add(new UnitStruck(request.shooter(), request.target()));
        }
        pending.clear(); // every intent belongs to this tick; FINAL sees none
    }

    private void candidate(int index) {
        MatchState state = Objects.requireNonNull(queryState);
        if (selected == Handle.NONE
                && state.entities().aliveAt(index)
                && !state.garrisoned(index)
                && contains(state, index, Objects.requireNonNull(queryShot))) {
            selected = state.entities().handleAt(index);
        }
    }

    private static boolean containsBuilding(MatchState state, int building, ShotStore.Shot shot) {
        Footprint at = state.footprintOf(building);
        int baseY = state.buildings().baseY(building);
        int height = state.blueprintOf(building).sizeY();
        return shot.landingX() >= at.anchorX()
                && shot.landingX() <= at.anchorX() + at.spanX()
                && shot.landingZ() >= at.anchorZ()
                && shot.landingZ() <= at.anchorZ() + at.spanZ()
                && shot.landingY() >= baseY
                && shot.landingY() <= baseY + height;
    }

    private static boolean contains(MatchState state, int index, ShotStore.Shot shot) {
        UnitTemplate template = state.templates().byIndex(state.identity().templateIndex(index));
        double dx = shot.landingX() - state.motion().x(index);
        double dz = shot.landingZ() - state.motion().z(index);
        double y = state.motion().y(index);
        return dx * dx + dz * dz <= template.radius() * template.radius()
                && shot.landingY() >= y
                && shot.landingY() <= y + template.height();
    }

    private static int splashRadiusMilli(MatchState state, int shooterIndex) {
        int path = state.stats().path(CorePaths.RANGED_SPLASH_RADIUS);
        if (path < 0) return 0;
        double value = state.stats().read(shooterIndex, path);
        if (!Double.isFinite(value) || !(value > 0)) return 0;
        long milli = Math.round(value * 1_000.0);
        return milli <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, milli);
    }

    /** {@code Attack/Ranged/splash/friendlyFire}: 1 hits own and allied units too, 0 (or absent) spares them. */
    private static boolean splashFriendlyFire(MatchState state, int shooterIndex) {
        int path = state.stats().path(CorePaths.RANGED_SPLASH_FRIENDLY_FIRE);
        return path >= 0 && state.stats().read(shooterIndex, path) > 0;
    }
}
