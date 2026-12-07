package dev.strategos.mod.server.match;

import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.map.MapAuthoring;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Server-lifetime, bounded authoring drafts. A player cannot edit another player's or another dimension's draft. */
public final class MapDrafts {
    public static final int MAX_DRAFTS = 64;
    private final Map<Key, MapAuthoring> drafts = new HashMap<>();

    public void begin(UUID player, String dimension, MapAuthoring.Bounds bounds) {
        Key key = new Key(player, dimension);
        if (!drafts.containsKey(key) && drafts.size() >= MAX_DRAFTS) {
            throw new MatchRefusedException("too many map drafts; clear an unused draft first");
        }
        drafts.put(key, MapAuthoring.begin(bounds));
    }

    public MapAuthoring require(UUID player, String dimension) {
        @Nullable MapAuthoring draft = drafts.get(new Key(player, dimension));
        if (draft == null) throw new MatchRefusedException("select map bounds in this dimension first");
        return draft;
    }

    public void markStart(UUID player, String dimension, int x, int y, int z, float yaw) {
        MapAuthoring updated = require(player, dimension).markStart(x, y, z, yaw);
        drafts.put(new Key(player, dimension), updated);
    }

    public void markResource(UUID player, String dimension, TemplateId template, int x, int y, int z) {
        MapAuthoring updated = require(player, dimension).markResource(template, x, y, z);
        drafts.put(new Key(player, dimension), updated);
    }

    public void markTreasure(UUID player, String dimension, TemplateId template, int x, int y, int z) {
        MapAuthoring updated = require(player, dimension).markTreasure(template, x, y, z);
        drafts.put(new Key(player, dimension), updated);
    }

    public boolean clear(UUID player, String dimension) {
        return drafts.remove(new Key(player, dimension)) != null;
    }

    private record Key(UUID player, String dimension) {
        Key {
            Objects.requireNonNull(player);
            Objects.requireNonNull(dimension);
        }
    }
}
