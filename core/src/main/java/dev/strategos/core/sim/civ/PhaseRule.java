package dev.strategos.core.sim.civ;

import dev.strategos.core.content.TechDef;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.prod.Techs;
import org.jspecify.annotations.Nullable;

/**
 * A faction's phase (ADR-0028), the only source of it: {@link Techs#phase}, the requirements' "reached a phase"
 * ({@code MatchFactionView}) and what replication tells the HUD all ask this rule. The default is the highest phase
 * ordinal the faction has researched.
 */
@CoreApi
public interface PhaseRule {
    PhaseRule DEFAULT = new PhaseRule() {
        @Override
        public int phase(MatchState s, int faction) {
            return Techs.highestResearchedPhase(s, faction);
        }

        @Override
        public boolean reached(MatchState s, int faction, String name) {
            return s.progress().researched(faction, new TechId("strategos:phase_" + name)); // today's answer
        }
    };

    /** The next phase's technology and the building that completes it. */
    record Landmark(TechId tech, TemplateId building) {}

    default int hints() {
        return 0;
    }

    default boolean allowsResearch(TechDef tech) {
        return true;
    }

    default @Nullable Landmark nextLandmark(MatchState s, int faction) {
        return null;
    }

    default boolean mayBuild(MatchState s, int faction, TemplateId building) {
        return true;
    }

    /** {@code faction}'s phase ordinal, 0 (Village) the first. */
    int phase(MatchState s, int faction);

    /**
     * Whether {@code faction} has reached the phase named {@code name} (bare, lower case: {@code town}); Village always.
     * By default its phase ordinal is at least the named phase's.
     */
    default boolean reached(MatchState s, int faction, String name) {
        TechDef tech = s.templates().tech(new TechId("strategos:phase_" + name));
        return tech != null && tech.isPhase() && phase(s, faction) >= tech.ordinal();
    }
}
