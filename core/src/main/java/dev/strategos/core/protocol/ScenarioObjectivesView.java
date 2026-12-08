package dev.strategos.core.protocol;

import dev.strategos.core.content.ScenarioScript;
import dev.strategos.core.content.ScenarioScript.State;
import java.util.ArrayList;
import java.util.List;

/** A whole viewer-scoped objective list. A newer revision replaces the list. */
public record ScenarioObjectivesView(int matchId, long revision, List<ObjectiveView> objectives) {
    public static final WireCodec<ScenarioObjectivesView> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, ScenarioObjectivesView value) {
            out.writeVarInt(value.matchId());
            out.writeVarLong(value.revision());
            out.writeVarInt(value.objectives().size());
            for (ObjectiveView objective : value.objectives()) {
                out.writeString(objective.id(), ScenarioScript.MAX_ID_BYTES);
                out.writeString(objective.titleKey(), ScenarioScript.MAX_TITLE_BYTES);
                out.writeByte(
                        switch (objective.state()) {
                            case ACTIVE -> 1;
                            case COMPLETED -> 2;
                            case FAILED -> 3;
                            case HIDDEN -> throw new WireException("hidden objective in view");
                        });
            }
        }

        @Override
        public ScenarioObjectivesView read(WireReader in) {
            int match = in.readVarInt();
            long revision = in.readVarLong();
            int count = in.readVarInt(ScenarioScript.MAX_OBJECTIVES);
            if (match < 0 || revision < 0) throw new WireException("invalid objective match or revision");
            List<ObjectiveView> objectives = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String id = in.readString(ScenarioScript.MAX_ID_BYTES);
                String key = in.readString(ScenarioScript.MAX_TITLE_BYTES);
                State state = switch (in.readUnsignedByte()) {
                    case 1 -> State.ACTIVE;
                    case 2 -> State.COMPLETED;
                    case 3 -> State.FAILED;
                    default -> throw new WireException("invalid visible objective state");
                };
                if (id.isBlank() || key.isBlank()) throw new WireException("blank objective ID or title");
                objectives.add(new ObjectiveView(id, key, state));
            }
            return new ScenarioObjectivesView(match, revision, objectives);
        }

        @Override
        public int maxSize() {
            return 20
                    + ScenarioScript.MAX_OBJECTIVES
                            * (11 + ScenarioScript.MAX_ID_BYTES + ScenarioScript.MAX_TITLE_BYTES);
        }
    };

    public ScenarioObjectivesView {
        objectives = List.copyOf(objectives);
        if (matchId < 0
                || revision < 0
                || objectives.size() > ScenarioScript.MAX_OBJECTIVES
                || objectives.stream()
                        .anyMatch(o -> o.state() == State.HIDDEN
                                || o.id().isBlank()
                                || o.titleKey().isBlank())) {
            throw new IllegalArgumentException("invalid objective view");
        }
    }

    public record ObjectiveView(String id, String titleKey, State state) {}
}
