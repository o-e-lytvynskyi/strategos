package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.build.BuildingStore;
import java.util.Map;
import java.util.TreeMap;

/** Schema 4 to 5: preserve unlocked shots; infer a locked source only from a complete saved live identity. */
final class FrozenDamageSources implements MigrationStep {
    @Override
    public int from() {
        return 4;
    }

    @Override
    public <T> Dynamic<T> apply(Dynamic<T> input) {
        var rows = input.get("play").get("shots").get("rows");
        if (rows.result().isEmpty()) return input;
        var play = input.get("play").get().getOrThrow();
        var shots = play.get("shots").get().getOrThrow();
        var diplomacy = play.get("diplomacy")
                .result()
                .orElseThrow(() -> new IllegalArgumentException("schema 4 snapshot needs diplomacy"));
        boolean locked = DiplomacyCodec.STATE.parse(diplomacy).getOrThrow().teamsLocked();
        var savedRows = rows.asStreamOpt().getOrThrow().toList();
        if (savedRows.isEmpty()) return input;

        // Read only schema 4 fields. The current snapshot codec can require fields from later migrations.
        Map<Integer, Integer> owners = locked ? owners(input) : new TreeMap<>();
        return input.set(
                "play",
                play.set(
                        "shots",
                        shots.set(
                                "rows", input.createList(savedRows.stream().map(row -> freeze(row, owners, locked))))));
    }

    private static int integer(Dynamic<?> entry, String name) {
        return entry.get(name).asNumber().getOrThrow().intValue();
    }

    private static void remember(Map<Integer, Integer> owners, int handle, int faction) {
        if (owners.putIfAbsent(handle, faction) != null) {
            throw new IllegalArgumentException("duplicate handle in legacy damage source");
        }
    }

    private static Map<Integer, Integer> owners(Dynamic<?> input) {
        Map<Integer, Integer> owners = new TreeMap<>();
        input.get("units")
                .asStreamOpt()
                .getOrThrow()
                .forEachOrdered(unit -> remember(owners, integer(unit, "handle"), integer(unit, "faction")));
        var savedBuildings = input.get("buildings");
        if (savedBuildings.result().isPresent()) {
            var buildings = savedBuildings.asStreamOpt().getOrThrow().toList();
            for (int index = 0; index < buildings.size(); index++) {
                var building = buildings.get(index);
                if (Codec.BOOL.parse(building.get("alive").get().getOrThrow()).getOrThrow()) {
                    int handle = Handle.of(BuildingStore.BASE + index, integer(building, "generation"));
                    remember(owners, handle, integer(building, "faction"));
                }
            }
        }
        return owners;
    }

    private static <T> Dynamic<T> freeze(Dynamic<T> row, Map<Integer, Integer> owners, boolean locked) {
        int shooter = integer(row, "shooter");
        var damage = row.get("damage").get().getOrThrow();
        if (!locked || shooter == Handle.NONE) return row.set("damage", damage.remove("sourceFaction"));
        Integer faction = owners.get(shooter);
        if (faction == null) {
            throw new IllegalArgumentException("cannot recover legacy locked-shot source faction");
        }
        return row.set("damage", damage.set("sourceFaction", row.createInt(faction)));
    }
}
