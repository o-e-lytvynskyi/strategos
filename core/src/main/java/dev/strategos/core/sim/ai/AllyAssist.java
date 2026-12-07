package dev.strategos.core.sim.ai;

import dev.strategos.core.protocol.AttackMove;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.DetMath;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.UnitView;
import dev.strategos.core.sim.ai.board.Alerts;
import dev.strategos.core.sim.build.BuildingView;
import java.util.ArrayList;
import java.util.List;

/**
 * An idle army's help to an ally (AI-04): the military sends it, and it sends commands, so it is a shared helper and
 * not a board fact (M11 §2.2).
 */
public final class AllyAssist {
    private AllyAssist() {}

    /** Sends an idle army to a threat that its own faction observes near an allied civic centre. */
    public static boolean assistAlly(AiView view, AiBudget budget, CommandSink sink, Base home) {
        return assistAlly(view, budget, sink, home, 0);
    }

    /** Sends an idle army (excluding any dedicated start scout) to an observed threat near an allied civic centre. */
    public static boolean assistAlly(AiView view, AiBudget budget, CommandSink sink, Base home, int scoutHandle) {
        List<BuildingView> centres = view.alliedCentres();
        if (centres.isEmpty()) return false;

        List<Integer> soldiers = new ArrayList<>();
        for (UnitView unit : view.units()) {
            if (unit.handle() == scoutHandle
                    || unit.state() == UnitState.GARRISONED
                    || view.role(unit) == AiView.ROLE_NONE) continue;
            if (!view.idle(unit)) return false;
            if (view.health(unit) >= Alerts.WOUNDED) soldiers.add(unit.handle());
        }
        if (soldiers.isEmpty()) return false;

        ScoutKnowledge.Target threat = null;
        double closest = Double.POSITIVE_INFINITY;
        List<ScoutKnowledge.Target> enemies = view.enemyUnits();
        for (BuildingView centre : centres) {
            var footprint = centre.footprint();
            double x = footprint.anchorX() + footprint.spanX() / 2.0;
            double z = footprint.anchorZ() + footprint.spanZ() / 2.0;
            for (ScoutKnowledge.Target enemy : enemies) {
                if (!budget.spend(1)) return false;
                if (view.role(enemy) == AiView.ROLE_NONE || DetMath.length(enemy.x() - x, enemy.z() - z) > Alerts.NEAR)
                    continue;
                double distance = DetMath.length(enemy.x() - home.x(), enemy.z() - home.z());
                if (distance < closest) {
                    closest = distance;
                    threat = enemy;
                }
            }
        }
        if (threat == null || !budget.spend(10)) return false;
        var units = UnitSet.of(soldiers.stream().mapToInt(Integer::intValue).toArray());
        sink.send(AttackMove.replace(units, new Vec2d(threat.x(), threat.z())));
        return true;
    }
}
