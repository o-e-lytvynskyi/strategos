package dev.strategos.core.sim.civ;

import com.google.gson.JsonObject;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchState;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Each new phase is recorded by its technology once the corresponding landmark is built. The ordered
 * {@code landmarks} parameter lists {@code {tech, building}} pairs starting at ordinal one. Landmark placement
 * and construction replace the technology's ordinary cost, time and research requirements.
 */
record LandmarkPhase(List<Landmark> landmarks) implements PhaseRule {
    LandmarkPhase {
        landmarks = List.copyOf(landmarks);
    }

    static PhaseRule decode(JsonObject params) {
        List<Landmark> landmarks = new ArrayList<>();
        var buildings = new LinkedHashSet<TemplateId>();
        var techs = new LinkedHashSet<TechId>();
        for (var entry : RuleParams.objects(params, "landmarks")) {
            var building = new TemplateId(RuleParams.string(entry, "building", ""));
            var tech = new TechId(RuleParams.string(entry, "tech", ""));
            if (!buildings.add(building) || !techs.add(tech)) {
                throw new RuleFactory.BadParams("each phase and landmark building must be distinct");
            }
            landmarks.add(new Landmark(tech, building));
        }
        return new LandmarkPhase(landmarks);
    }

    @Nullable String problem(CivDef civ, TemplateSet set) {
        if (landmarks.size() != civ.phases().size() - 1) {
            return "landmarks must cover every phase after the starting phase";
        }
        for (int i = 0; i < landmarks.size(); i++) {
            Landmark landmark = landmarks.get(i);
            TechDef tech = set.tech(landmark.tech());
            var building = set.byId(landmark.building());
            if (tech == null
                    || !tech.isPhase()
                    || tech.ordinal() != i + 1
                    || !civ.roster().hasTech(landmark.tech())) {
                return "expected roster phase technology at ordinal " + (i + 1) + ": " + landmark.tech();
            }
            if (building == null || !building.isBuilding() || !civ.roster().hasTemplate(landmark.building())) {
                return "expected roster building for landmark " + landmark.building();
            }
        }
        return null;
    }

    @Override
    public int hints() {
        return AiHint.LANDMARK_PHASE.mask();
    }

    @Override
    public int phase(MatchState s, int faction) {
        return DEFAULT.phase(s, faction);
    }

    @Override
    public boolean reached(MatchState s, int faction, String name) {
        int current = phase(s, faction);
        for (int i = 0; i < Math.min(current, landmarks.size()); i++) {
            String tech = landmarks.get(i).tech().value();
            if (tech.substring(tech.indexOf(':') + 1).equals("phase_" + name)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean allowsResearch(TechDef tech) {
        return !tech.isPhase();
    }

    @Override
    public @Nullable Landmark nextLandmark(MatchState s, int faction) {
        int phase = phase(s, faction);
        return phase < landmarks.size() ? landmarks.get(phase) : null;
    }

    @Override
    public boolean mayBuild(MatchState s, int faction, TemplateId building) {
        for (int i = phase(s, faction) + 1; i < landmarks.size(); i++) {
            if (landmarks.get(i).building().equals(building)) {
                return false;
            }
        }
        return true;
    }
}
