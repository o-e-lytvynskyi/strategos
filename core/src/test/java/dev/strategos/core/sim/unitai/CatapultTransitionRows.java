package dev.strategos.core.sim.unitai;

import static dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.row;
import static dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.workerRow;
import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.Arrived;
import dev.strategos.core.sim.BusMessage;
import dev.strategos.core.sim.OrderReceived;
import dev.strategos.core.sim.formation.FormationController;
import dev.strategos.core.sim.formation.Formations;
import dev.strategos.core.sim.order.OrderKind;
import dev.strategos.core.sim.unitai.UnitTreeTransitionsTest.Unit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.provider.Arguments;

/**
 * UNIT-02.1 for catapult deploy states (CMB-15): {@link UnitAi#PACKING}, {@link UnitAi#UNPACKED} and {@link
 * UnitAi#UNPACKING} transitions run by {@link UnitTreeTransitionsTest}.
 */
final class CatapultTransitionRows {
    private static final TemplateId CATAPULT = new TemplateId("strategos:unit/catapult");

    private CatapultTransitionRows() {}

    static void start(Unit u, StateId from) {
        if (u.dropsite == 0 || from.equals(UnitAi.UNPACKED)) {
            asCatapult(u);
        }
        u.place(u.enemy, 20, 8);
        if (from.equals(UnitAi.UNPACKING)) {
            u.state.orders().replace(u.index(), OrderKind.ATTACK, 20, 8, 0, -1, u.enemy);
            u.state.ai().set(u.index(), from);
            u.state.ai().setData(u.index(), (int) u.h.tick() + 10, 0);
        } else if (from.equals(UnitAi.PACKING)) {
            u.state.orders().replaceMove(u.index(), 28, 8);
            u.state.ai().set(u.index(), from);
            u.state.ai().setData(u.index(), (int) u.h.tick() + 10, 0);
        } else {
            u.state.ai().set(u.index(), from);
        }
    }

    private static void asCatapult(Unit u) {
        int cat = Objects.requireNonNull(u.state.templates().byId(CATAPULT)).netIndex();
        u.state.identity().set(u.index(), cat, 0);
    }

    private static BusMessage catapultAttackInRange(Unit u) {
        asCatapult(u);
        u.place(u.enemy, 20, 8);
        u.state.orders().replace(u.index(), OrderKind.ATTACK, 20, 8, 0, -1, u.enemy);
        return new OrderReceived(u.handle);
    }

    private static BusMessage catapultAttackOutOfRange(Unit u) {
        asCatapult(u);
        u.place(u.handle, 1.5, 1.5);
        u.place(u.enemy, 31.2, 31.2);
        u.state.orders().replace(u.index(), OrderKind.ATTACK, 31.2, 31.2, 0, -1, u.enemy);
        return new OrderReceived(u.handle);
    }

    private static BusMessage catapultArrivesInRange(Unit u) {
        asCatapult(u);
        u.place(u.enemy, 20, 8);
        u.state.orders().retarget(u.index(), u.enemy, -1);
        return new Arrived(u.handle);
    }

    private static BusMessage catapultMove(Unit u) {
        asCatapult(u);
        return UnitTreeTransitionsTest.newMove(u);
    }

    private static BusMessage catapultStop(Unit u) {
        asCatapult(u);
        return UnitTreeTransitionsTest.stop(u);
    }

    private static Function<Unit, @Nullable BusMessage> nonDeploy(
            boolean worker, Function<Unit, @Nullable BusMessage> next) {
        return u -> {
            TemplateId id = worker ? TemplateSet.WORKER : TemplateSet.INFANTRY;
            int idx = Objects.requireNonNull(u.state.templates().byId(id)).netIndex();
            u.state.identity().set(u.index(), idx, 0);
            return next.apply(u);
        };
    }

    private static BusMessage packTick(Unit u, @Nullable BusMessage setup) {
        if (setup != null) {
            // setup already queued the order; avoid publishing OrderReceived by clearing/setting directly
        }
        u.state.ai().setData(u.index(), (int) u.h.tick() + 1, 0);
        return null;
    }

    private static BusMessage unpackTick(Unit u) {
        u.state.ai().setData(u.index(), (int) u.h.tick() + 1, 0);
        return null;
    }

    static Stream<Arguments> rows() {
        List<Arguments> out = new ArrayList<>();
        // APPROACHING / CHASING -> UNPACKING for Deploy unit
        out.add(row(
                "catapult approaching enters unpacking in range",
                UnitAi.APPROACHING,
                CatapultTransitionRows::catapultArrivesInRange,
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "catapult chasing enters unpacking in range",
                UnitAi.CHASING,
                CatapultTransitionRows::catapultArrivesInRange,
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));

        // ATTACKING -> UNPACKED / PACKING for Deploy unit
        out.add(row(
                "catapult stop while attacking rests unpacked",
                UnitAi.ATTACKING,
                CatapultTransitionRows::catapultStop,
                UnitAi.UNPACKED,
                UnitTreeTransitionsTest::nothingElse));
        out.add(row(
                "catapult move while attacking packs first",
                UnitAi.ATTACKING,
                CatapultTransitionRows::catapultMove,
                UnitAi.PACKING,
                UnitTreeTransitionsTest.kept(OrderKind.MOVE)));

        // UNPACKED transitions
        out.add(row(
                "unpacked catapult receiving move packs first",
                UnitAi.UNPACKED,
                UnitTreeTransitionsTest::newMove,
                UnitAi.PACKING,
                UnitTreeTransitionsTest.kept(OrderKind.MOVE)));
        out.add(row(
                "unpacked catapult receiving in-range attack fires at once",
                UnitAi.UNPACKED,
                CatapultTransitionRows::catapultAttackInRange,
                UnitAi.ATTACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "unpacked catapult stop stays unpacked",
                UnitAi.UNPACKED,
                UnitTreeTransitionsTest::stop,
                UnitAi.UNPACKED,
                UnitTreeTransitionsTest::nothingElse));
        out.add(row(
                "unpacked non-deploy stop idles",
                UnitAi.UNPACKED,
                nonDeploy(false, UnitTreeTransitionsTest::stop),
                UnitAi.IDLE,
                UnitTreeTransitionsTest::nothingElse));
        out.add(row(
                "unpacked non-deploy move walks",
                UnitAi.UNPACKED,
                nonDeploy(false, UnitTreeTransitionsTest::newMove),
                UnitAi.WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.MOVE)));
        out.add(row(
                "unpacked non-deploy flee runs",
                UnitAi.UNPACKED,
                nonDeploy(false, FleeTransitionRows::newFlee),
                UnitAi.FLEEING,
                UnitTreeTransitionsTest.kept(OrderKind.FLEE)));
        out.add(row(
                "unpacked non-deploy attack approaches",
                UnitAi.UNPACKED,
                nonDeploy(false, UnitTreeTransitionsTest::newAttack),
                UnitAi.APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "unpacked non-deploy attack-move walks and fights",
                UnitAi.UNPACKED,
                nonDeploy(false, UnitTreeTransitionsTest::newAttackMove),
                UnitAi.WALKING_AND_FIGHTING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK_MOVE)));
        out.add(row(
                "unpacked non-deploy follow follows",
                UnitAi.UNPACKED,
                nonDeploy(false, UnitTreeTransitionsTest::newFollow),
                UnitAi.FOLLOW_WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.FOLLOW)));
        out.add(workerRow(
                "unpacked non-deploy gather gathers",
                UnitAi.UNPACKED,
                nonDeploy(true, GatherTransitionRows::newGather),
                UnitAi.GATHER_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GATHER)));
        out.add(workerRow(
                "unpacked non-deploy build builds",
                UnitAi.UNPACKED,
                nonDeploy(true, BuildTransitionRows::newBuild),
                UnitAi.BUILD_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BUILD)));
        out.add(workerRow(
                "unpacked non-deploy burn burns",
                UnitAi.UNPACKED,
                nonDeploy(true, BurnTransitionRows::newBurn),
                UnitAi.BURN_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BURN)));
        out.add(workerRow(
                "unpacked non-deploy garrison garrisons",
                UnitAi.UNPACKED,
                nonDeploy(true, GarrisonTransitionRows::newGarrison),
                UnitAi.GARRISON_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GARRISON)));
        out.add(workerRow(
                "unpacked non-deploy capture captures",
                UnitAi.UNPACKED,
                nonDeploy(true, CaptureTransitionRows::newCapture),
                UnitAi.CAPTURE_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.CAPTURE)));
        out.add(workerRow(
                "unpacked non-deploy ability uses ability",
                UnitAi.UNPACKED,
                nonDeploy(true, AbilityTransitionRows::newAbility),
                UnitAi.ABILITY,
                UnitTreeTransitionsTest.kept(OrderKind.ABILITY)));
        out.add(row(
                "unpacked non-deploy formation marches",
                UnitAi.UNPACKED,
                nonDeploy(false, FormationTransitionRows::newFormation),
                UnitAi.FORMATION_MARCHING,
                UnitTreeTransitionsTest.kept(OrderKind.FORMATION)));
        out.add(row(
                "unpacked non-deploy guard guards",
                UnitAi.UNPACKED,
                nonDeploy(false, GuardTransitionRows::newGuard),
                UnitAi.GUARDING,
                UnitTreeTransitionsTest.kept(OrderKind.GUARD)));

        // UNPACKING transitions: immediate abort on non-in-range orders or stop, plus tick completions
        out.add(row(
                "unpacking aborted by stop returns to idle",
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest::stop,
                UnitAi.IDLE,
                UnitTreeTransitionsTest::nothingElse));
        out.add(row(
                "unpacking aborted by move walks",
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest::newMove,
                UnitAi.WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.MOVE)));
        out.add(row(
                "unpacking aborted by flight flees",
                UnitAi.UNPACKING,
                FleeTransitionRows::newFlee,
                UnitAi.FLEEING,
                UnitTreeTransitionsTest.kept(OrderKind.FLEE)));
        out.add(row(
                "unpacking aborted by out-of-range attack approaches",
                UnitAi.UNPACKING,
                CatapultTransitionRows::catapultAttackOutOfRange,
                UnitAi.APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "unpacking aborted by attack-move walks and fights",
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest::newAttackMove,
                UnitAi.WALKING_AND_FIGHTING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK_MOVE)));
        out.add(row(
                "unpacking aborted by follow follows",
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest::newFollow,
                UnitAi.FOLLOW_WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.FOLLOW)));
        out.add(workerRow(
                "unpacking aborted by gather gathers",
                UnitAi.UNPACKING,
                GatherTransitionRows::newGather,
                UnitAi.GATHER_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GATHER)));
        out.add(workerRow(
                "unpacking aborted by build builds",
                UnitAi.UNPACKING,
                BuildTransitionRows::newBuild,
                UnitAi.BUILD_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BUILD)));
        out.add(workerRow(
                "unpacking aborted by burn burns",
                UnitAi.UNPACKING,
                BurnTransitionRows::newBurn,
                UnitAi.BURN_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BURN)));
        out.add(workerRow(
                "unpacking aborted by garrison garrisons",
                UnitAi.UNPACKING,
                GarrisonTransitionRows::newGarrison,
                UnitAi.GARRISON_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GARRISON)));
        out.add(workerRow(
                "unpacking aborted by capture captures",
                UnitAi.UNPACKING,
                CaptureTransitionRows::newCapture,
                UnitAi.CAPTURE_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.CAPTURE)));
        out.add(workerRow(
                "unpacking aborted by ability uses ability",
                UnitAi.UNPACKING,
                AbilityTransitionRows::newAbility,
                UnitAi.ABILITY,
                UnitTreeTransitionsTest.kept(OrderKind.ABILITY)));
        out.add(row(
                "unpacking aborted by formation marches",
                UnitAi.UNPACKING,
                FormationTransitionRows::newFormation,
                UnitAi.FORMATION_MARCHING,
                UnitTreeTransitionsTest.kept(OrderKind.FORMATION)));
        out.add(row(
                "unpacking aborted by guard guards",
                UnitAi.UNPACKING,
                GuardTransitionRows::newGuard,
                UnitAi.GUARDING,
                UnitTreeTransitionsTest.kept(OrderKind.GUARD)));
        out.add(row(
                "unpacking completes into attacking when target in range",
                UnitAi.UNPACKING,
                CatapultTransitionRows::unpackTick,
                UnitAi.ATTACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "unpacking completes into unpacked when target died mid-unpack",
                UnitAi.UNPACKING,
                u -> {
                    u.state.removeUnit(u.enemy);
                    return unpackTick(u);
                },
                UnitAi.UNPACKED,
                UnitTreeTransitionsTest.orderFinished(false)));
        out.add(row(
                "unpacking completes into packing when target moved out of range mid-unpack",
                UnitAi.UNPACKING,
                u -> {
                    u.place(u.handle, 1.5, 1.5);
                    u.place(u.enemy, 31.2, 31.2);
                    return unpackTick(u);
                },
                UnitAi.PACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));

        // PACKING transitions: in-range attack unpacks at once; other orders complete on tick
        out.add(row(
                "packing interrupted by in-range attack unpacks",
                UnitAi.PACKING,
                CatapultTransitionRows::catapultAttackInRange,
                UnitAi.UNPACKING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "packing with cleared orders finishes into idle",
                UnitAi.PACKING,
                u -> {
                    u.state.orders().clear(u.index());
                    return packTick(u, null);
                },
                UnitAi.IDLE,
                UnitTreeTransitionsTest::nothingElse));
        out.add(row(
                "packing finishes into walking for move",
                UnitAi.PACKING,
                u -> {
                    u.state.orders().replaceMove(u.index(), 28, 8);
                    return packTick(u, null);
                },
                UnitAi.WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.MOVE)));
        out.add(row(
                "packing finishes into fleeing for flee",
                UnitAi.PACKING,
                u -> {
                    FleeTransitionRows.newFlee(u);
                    return packTick(u, null);
                },
                UnitAi.FLEEING,
                UnitTreeTransitionsTest.kept(OrderKind.FLEE)));
        out.add(row(
                "packing finishes into approaching for out-of-range attack",
                UnitAi.PACKING,
                u -> {
                    u.place(u.handle, 1.5, 1.5);
                    u.place(u.enemy, 31.2, 31.2);
                    u.state.orders().replace(u.index(), OrderKind.ATTACK, 31.2, 31.2, 0, -1, u.enemy);
                    return packTick(u, null);
                },
                UnitAi.APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK)));
        out.add(row(
                "packing finishes into walking_and_fighting for attack-move",
                UnitAi.PACKING,
                u -> {
                    UnitTreeTransitionsTest.newAttackMove(u);
                    return packTick(u, null);
                },
                UnitAi.WALKING_AND_FIGHTING,
                UnitTreeTransitionsTest.kept(OrderKind.ATTACK_MOVE)));
        out.add(row(
                "packing finishes into follow_walking for follow",
                UnitAi.PACKING,
                u -> {
                    u.state.orders().replace(u.index(), OrderKind.FOLLOW, 20, 20, 0, 0, 0);
                    return packTick(u, null);
                },
                UnitAi.FOLLOW_WALKING,
                UnitTreeTransitionsTest.kept(OrderKind.FOLLOW)));
        out.add(workerRow(
                "packing finishes into gather_approaching for gather",
                UnitAi.PACKING,
                u -> {
                    GatherTransitionRows.newGather(u);
                    return packTick(u, null);
                },
                UnitAi.GATHER_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GATHER)));
        out.add(workerRow(
                "packing finishes into build_approaching for build",
                UnitAi.PACKING,
                u -> {
                    BuildTransitionRows.newBuild(u);
                    return packTick(u, null);
                },
                UnitAi.BUILD_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BUILD)));
        out.add(workerRow(
                "packing finishes into burn_approaching for burn",
                UnitAi.PACKING,
                u -> {
                    BurnTransitionRows.newBurn(u);
                    return packTick(u, null);
                },
                UnitAi.BURN_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.BURN)));
        out.add(workerRow(
                "packing finishes into garrison_approaching for garrison",
                UnitAi.PACKING,
                u -> {
                    GarrisonTransitionRows.newGarrison(u);
                    return packTick(u, null);
                },
                UnitAi.GARRISON_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.GARRISON)));
        out.add(workerRow(
                "packing finishes into capture_approaching for capture",
                UnitAi.PACKING,
                u -> {
                    CaptureTransitionRows.newCapture(u);
                    return packTick(u, null);
                },
                UnitAi.CAPTURE_APPROACHING,
                UnitTreeTransitionsTest.kept(OrderKind.CAPTURE)));
        out.add(workerRow(
                "packing finishes into ability for ability",
                UnitAi.PACKING,
                u -> {
                    AbilityTransitionRows.newAbility(u);
                    return packTick(u, null);
                },
                UnitAi.ABILITY,
                UnitTreeTransitionsTest.kept(OrderKind.ABILITY)));
        out.add(row(
                "packing finishes into formation_marching for formation",
                UnitAi.PACKING,
                u -> {
                    FormationController c = Formations.form(u.state, FormationShape.BOX, new int[] {u.handle}, 60, 8);
                    assertThat(c).isNotNull();
                    u.state.orders().replace(u.index(), OrderKind.FORMATION, c.slotX(0), c.slotZ(0), 0, 0, c.id());
                    return packTick(u, null);
                },
                UnitAi.FORMATION_MARCHING,
                UnitTreeTransitionsTest.kept(OrderKind.FORMATION)));
        out.add(row(
                "packing finishes into guarding for guard",
                UnitAi.PACKING,
                u -> {
                    GuardTransitionRows.newGuard(u);
                    return packTick(u, null);
                },
                UnitAi.GUARDING,
                UnitTreeTransitionsTest.kept(OrderKind.GUARD)));
        return out.stream();
    }
}
