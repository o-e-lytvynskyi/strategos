package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Hex64;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.MatchState;
import dev.strategos.core.sim.PageResidency;
import dev.strategos.core.sim.PlaySnapshot;
import dev.strategos.core.sim.nav.PathStore;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * A match snapshot as data. Seeds and hashes travel as {@code Hex64} strings, ticks as longs, slot arrays as int streams
 * (an {@code IntArrayTag} in NBT), templates by string id. {@link #encode} adds {@code "v"}; {@link #decode} migrates
 * first.
 */
@CoreApi
public final class MatchSnapshotCodec {
    private static final Codec<MatchSnapshot.TemplateBinding> BINDING = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("index").forGetter(MatchSnapshot.TemplateBinding::index),
                    TemplateId.CODEC.fieldOf("id").forGetter(MatchSnapshot.TemplateBinding::id))
            .apply(i, MatchSnapshot.TemplateBinding::new));

    private static final Codec<PageResidency.Nav> NAV = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.listOf().optionalFieldOf("pending", List.of()).forGetter(PageResidency.Nav::pending),
                    Codec.INT.listOf().optionalFieldOf("fresh", List.of()).forGetter(PageResidency.Nav::fresh),
                    Codec.INT.listOf().optionalFieldOf("dirty", List.of()).forGetter(PageResidency.Nav::dirty),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("largePending", List.of())
                            .forGetter(PageResidency.Nav::largePending),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("largeFresh", List.of())
                            .forGetter(PageResidency.Nav::largeFresh),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("largeDirty", List.of())
                            .forGetter(PageResidency.Nav::largeDirty),
                    Codec.INT.optionalFieldOf("busy", 0).forGetter(PageResidency.Nav::busy))
            .apply(i, PageResidency.Nav::new));

    private static final Codec<PageResidency.Saved> RESIDENCY = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.listOf().fieldOf("summaryBits").forGetter(PageResidency.Saved::summaryBits),
                    Codec.LONG.listOf().fieldOf("lastOccupied").forGetter(PageResidency.Saved::lastOccupied),
                    Codec.LONG.listOf().fieldOf("infantryHashes").forGetter(PageResidency.Saved::infantryHashes),
                    Codec.LONG.listOf().fieldOf("largeHashes").forGetter(PageResidency.Saved::largeHashes),
                    NAV.optionalFieldOf("nav").forGetter(r -> Optional.ofNullable(r.nav())),
                    Codec.LONG
                            .listOf()
                            .optionalFieldOf("waterHashes", List.of())
                            .forGetter(PageResidency.Saved::waterHashes))
            .apply(
                    i,
                    (bits, last, inf, lrg, nav, wtr) ->
                            new PageResidency.Saved(bits, last, inf, lrg, nav.orElse(null), wtr)));

    private static final Codec<int[]> INTS = Codec.INT_STREAM.xmap(IntStream::toArray, Arrays::stream);

    private static final Codec<MatchSnapshot.BaselinePage> BASELINE_PAGE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("index").forGetter(MatchSnapshot.BaselinePage::index),
                    INTS.<IntList>xmap(IntArrayList::new, IntList::toIntArray)
                            .fieldOf("floors")
                            .forGetter(MatchSnapshot.BaselinePage::floors),
                    INTS.<IntList>xmap(IntArrayList::new, IntList::toIntArray)
                            .optionalFieldOf("waterFloors", IntList.of())
                            .forGetter(MatchSnapshot.BaselinePage::waterFloors))
            .apply(i, MatchSnapshot.BaselinePage::new));

    private record Tail(
            PlaySnapshot play,
            List<MatchSnapshot.TemplateBinding> bindings,
            Optional<PageResidency.Saved> residency,
            List<MatchSnapshot.BaselinePage> baselinePages,
            List<MatchSnapshot.BaselinePage> evictedFloors,
            List<Integer> pendingRebuild,
            List<Integer> pendingFootprints,
            List<Integer> pendingEdits) {}

    private static final MapCodec<Tail> TAIL = RecordCodecBuilder.mapCodec(i -> i.group(
                    PlaySection.PLAY.optionalFieldOf("play", PlaySnapshot.EMPTY).forGetter(Tail::play),
                    BINDING.listOf()
                            .optionalFieldOf("templateBindings", List.of())
                            .forGetter(Tail::bindings),
                    RESIDENCY.optionalFieldOf("residency").forGetter(Tail::residency),
                    BASELINE_PAGE
                            .listOf()
                            .optionalFieldOf("baselinePages", List.of())
                            .forGetter(Tail::baselinePages),
                    BASELINE_PAGE
                            .listOf()
                            .optionalFieldOf("evictedFloors", List.of())
                            .forGetter(Tail::evictedFloors),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("pendingRebuild", List.of())
                            .forGetter(Tail::pendingRebuild),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("pendingFootprints", List.of())
                            .forGetter(Tail::pendingFootprints),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("pendingEdits", List.of())
                            .forGetter(Tail::pendingEdits))
            .apply(i, Tail::new));

    /** The fields, without {@code "v"}. */
    public static final Codec<MatchSnapshot> CODEC = RecordCodecBuilder.create(i -> i.group(
                    MatchConfig.CODEC.fieldOf("config").forGetter(MatchSnapshot::config),
                    Codec.LONG.fieldOf("tick").forGetter(MatchSnapshot::tick),
                    Hex64.CODEC.fieldOf("templateSetHash").forGetter(MatchSnapshot::templateSetHash),
                    UnitsSection.SLOTS.fieldOf("slots").forGetter(MatchSnapshot::slots),
                    UnitsSection.UNIT.listOf().fieldOf("units").forGetter(MatchSnapshot::units),
                    CommandEnvelope.CODEC.listOf().fieldOf("pendingCommands").forGetter(MatchSnapshot::pendingCommands),
                    BuildingsSection.PAGE.listOf().fieldOf("pages").forGetter(MatchSnapshot::pages),
                    UnitsSection.QUEUE
                            .optionalFieldOf("paths", PathStore.Queue.EMPTY)
                            .forGetter(MatchSnapshot::paths),
                    Codec.INT
                            .optionalFieldOf("nextGroup", MatchState.FIRST_GROUP)
                            .forGetter(MatchSnapshot::nextGroup),
                    Codec.LONG.listOf().optionalFieldOf("treasury", List.of()).forGetter(MatchSnapshot::treasury),
                    Codec.LONG
                            .listOf()
                            .optionalFieldOf("terrainEdits", List.of())
                            .forGetter(MatchSnapshot::terrainEdits),
                    BuildingsSection.NODE
                            .listOf()
                            .optionalFieldOf("nodes", List.of())
                            .forGetter(MatchSnapshot::nodes),
                    BuildingsSection.BUILDING
                            .listOf()
                            .optionalFieldOf("buildings", List.of())
                            .forGetter(MatchSnapshot::buildings),
                    Codec.LONG.listOf().optionalFieldOf("ledger", List.of()).forGetter(MatchSnapshot::ledger),
                    BuildingsSection.CARRY
                            .listOf()
                            .optionalFieldOf("carried", List.of())
                            .forGetter(MatchSnapshot::carried),
                    TAIL.forGetter(s -> new Tail(
                            s.play(),
                            s.templateBindings(),
                            Optional.ofNullable(s.residency()),
                            s.baselinePages(),
                            s.evictedFloors(),
                            s.pendingRebuild(),
                            s.pendingFootprints(),
                            s.pendingEdits())))
            .apply(
                    i,
                    (config,
                            tick,
                            hash,
                            slots,
                            units,
                            commands,
                            pages,
                            paths,
                            group,
                            treasury,
                            edits,
                            nodes,
                            buildings,
                            ledger,
                            carried,
                            tail) -> fromTail(
                            config, tick, hash, slots, units, commands, pages, paths, group, treasury, edits, nodes,
                            buildings, ledger, carried, tail)));

    private MatchSnapshotCodec() {}

    private static MatchSnapshot fromTail(
            MatchConfig config,
            long tick,
            long hash,
            dev.strategos.core.sim.EntitySlots slots,
            List<dev.strategos.core.sim.UnitRecord> units,
            List<CommandEnvelope> commands,
            List<dev.strategos.core.sim.PageRef> pages,
            PathStore.Queue paths,
            int group,
            List<Long> treasury,
            List<Long> edits,
            List<dev.strategos.core.sim.econ.NodeStore.Saved> nodes,
            List<dev.strategos.core.sim.build.BuildingStore.Saved> buildings,
            List<Long> ledger,
            List<dev.strategos.core.sim.econ.CarryStore.Saved> carried,
            Tail tail) {
        PageResidency.@Nullable Saved saved =
                tail.residency().isPresent() ? tail.residency().get() : null;
        @SuppressWarnings("NullAway") // residency is a nullable record component, which NullAway reads as non-null here
        MatchSnapshot built = new MatchSnapshot(
                config,
                tick,
                hash,
                slots,
                units,
                commands,
                pages,
                paths,
                group,
                treasury,
                edits,
                nodes,
                buildings,
                ledger,
                carried,
                tail.play(),
                tail.bindings(),
                saved,
                tail.baselinePages(),
                tail.evictedFloors(),
                tail.pendingRebuild(),
                tail.pendingFootprints(),
                tail.pendingEdits());
        return built;
    }

    /** The snapshot with {@code "v": CURRENT}; an encoding error is a bug and throws. */
    public static <T> T encode(DynamicOps<T> ops, MatchSnapshot snapshot) {
        T encoded = CODEC.encodeStart(ops, snapshot)
                .getOrThrow(message -> new IllegalStateException("cannot encode a snapshot: " + message));
        return new Dynamic<>(ops, encoded)
                .set("v", new Dynamic<>(ops, ops.createInt(SchemaVersion.CURRENT)))
                .getValue();
    }

    /**
     * Migrates to the current version, then decodes; any problem is an error, never an exception. The codecs report
     * bad values themselves; a value a record's constructor still refuses becomes an error here too.
     */
    public static <T> DataResult<MatchSnapshot> decode(Dynamic<T> raw, Migrations migrations) {
        try {
            return migrations
                    .migrate(raw, SchemaVersion.CURRENT)
                    .flatMap(migrated -> {
                        if (migrated.get("play").get("diplomacy").result().isEmpty()) {
                            return DataResult.error(() -> "schema 4 snapshot needs diplomacy");
                        }
                        if (migrated.get("play").get("presentation").result().isEmpty()) {
                            return DataResult.error(() -> "schema 7 snapshot needs presentation");
                        }
                        return CODEC.parse(migrated);
                    })
                    .flatMap(PlaySection::validate);
        } catch (RuntimeException e) {
            return DataResult.error(() -> "cannot decode the snapshot: " + e.getMessage());
        }
    }
}
