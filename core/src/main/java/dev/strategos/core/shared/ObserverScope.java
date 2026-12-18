package dev.strategos.core.shared;

import java.util.Optional;

/** Read-only perspective: the entire match or the shared vision projected for a faction's team. */
public record ObserverScope(int faction) {
    public static final ObserverScope ALL = new ObserverScope(-1);

    public ObserverScope {
        if (faction < -1 || faction > FactionSlot.MAX) {
            throw new IllegalArgumentException("observer faction outside -1..15");
        }
    }

    public static ObserverScope ofFaction(FactionSlot faction) {
        return new ObserverScope(faction.value());
    }

    public boolean isAll() {
        return faction == -1;
    }

    public Optional<FactionSlot> viewingFaction() {
        return isAll() ? Optional.empty() : Optional.of(new FactionSlot(faction));
    }
}
