package dev.strategos.mod.server.match;

import dev.strategos.core.diag.MatchLog;
import dev.strategos.core.port.JournalSink;
import dev.strategos.core.port.MetricsSink;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.mod.StrategosSettings;
import dev.strategos.mod.server.body.BodyInvariant;
import dev.strategos.mod.server.body.SpawnBudget;
import dev.strategos.mod.server.persist.AreaTerrainStore;
import dev.strategos.mod.server.persist.DiskJournal;
import dev.strategos.mod.server.persist.MatchData;
import dev.strategos.mod.server.persist.Quarantine;
import dev.strategos.mod.server.persist.RegistryData;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.BlockWriter;
import dev.strategos.mod.server.world.WorldReconciler;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistence, restore and save lifecycle for {@link MatchRegistry}: loading the registry blob and saved match blobs,
 * reconciling restored worlds, updating saved match records on lifecycle changes, and cleaning up disposed blobs.
 */
final class MatchPersistence {
    private static final Logger LOG = LoggerFactory.getLogger(MatchRegistry.class);

    private final MinecraftServer server;
    private final StrategosSettings settings;
    private final SpawnBudget spawnBudget;
    private final BlockWriter writer;
    private final Supplier<dev.strategos.core.content.TemplateSet> templates;
    private final ReplayFiles replayFiles;
    private final Map<Integer, DiskJournal> journals = new HashMap<>();
    private final Map<Integer, CompletableFuture<Void>> closingJournals = new HashMap<>();
    private @Nullable RegistryData persisted;
    private int nextId = 1; // ids while no registry blob is usable; such matches are never saved

    MatchPersistence(
            MinecraftServer server,
            StrategosSettings settings,
            SpawnBudget spawnBudget,
            BlockWriter writer,
            Supplier<dev.strategos.core.content.TemplateSet> templates,
            ReplayFiles replayFiles) {
        this.server = server;
        this.settings = settings;
        this.spawnBudget = spawnBudget;
        this.writer = writer;
        this.templates = templates;
        this.replayFiles = replayFiles;
    }

    @Nullable RegistryData persisted() {
        return persisted;
    }

    /**
     * A saved match back from its record and blob: ENDED when its record or outcome is terminal, otherwise PAUSED
     * with every live unit wanted for a body, its journal starting
     * at the restored snapshot; FAULTED with the reason when the blob is quarantined, the record says FAULTED or the
     * snapshot does not restore. A blob whose epoch differs from the record's still loads (the blob wins).
     */
    MatchRuntime restore(MatchRegistry registry, ServerLevel level, MatchRecord record, MatchData data) {
        if (registry.matchesMap().containsKey(record.id().value())) {
            throw new MatchRefusedException(record.id() + " is already loaded");
        }
        level.getDataStorage().set(MatchData.name(record.id()), data);
        MatchLog log = new MatchLog(LOG, record.id());
        MatchCore core = null;
        String reason = null;
        MatchSnapshot snapshot = data.loadedSnapshot();
        if (data.state() == MatchData.State.QUARANTINED) {
            reason = "its saved blob is quarantined: " + data.quarantineReason();
        } else if (record.lifecycle() == MatchLifecycle.FAULTED) {
            reason = record.faultMessage().orElse("it had faulted before the save");
        } else if (record.lifecycle() == MatchLifecycle.PREPARING) {
            reason = "the server stopped while it was preparing its match";
        } else if (data.state() != MatchData.State.LOADED || snapshot == null) {
            reason = "its blob is " + data.state();
        } else if (snapshot.tick() < record.minimumSnapshotTick()) {
            reason = "its snapshot tick " + snapshot.tick() + " predates completed startup at tick "
                    + record.minimumSnapshotTick();
        } else if (!registry.rosterAvailable(record.id(), data.roster())) {
            reason = "its roster conflicts with a member of another match";
        } else {
            if (data.loadedEpoch() != record.lastEpoch()) {
                log.warn(
                        snapshot.tick(),
                        "blob epoch {}, record epoch {}: the blob wins",
                        data.loadedEpoch(),
                        record.lastEpoch());
            }
            AreaTerrainStore loadedStore = null;
            try {
                if (snapshot.config().bounds().mask() != null) {
                    if (record.areaId().isEmpty()) {
                        throw new IllegalStateException("open-world match record has no areaId");
                    }
                    loadedStore = AreaTerrainStore.open(
                            server, record.areaId().get(), snapshot.config().bounds(), log);
                    core = MatchCore.restore(
                            snapshot,
                            templates.get(),
                            registry.ports(MetricsSink.none(), record.id(), true, true),
                            loadedStore.sliceSource(),
                            loadedStore.summarySource());
                    loadedStore.releaseRestoreCache();
                    registry.terrainStores().put(record.id().value(), loadedStore);
                } else {
                    core = MatchCore.restore(
                            snapshot, templates.get(), registry.ports(MetricsSink.none(), record.id(), true, true));
                }
            } catch (RuntimeException e) {
                closeJournal(record.id());
                if (loadedStore != null) {
                    loadedStore.releaseRestoreCache();
                }
                reason = "its snapshot does not restore: " + e.getMessage();
            }
        }
        MatchRuntime rt = new MatchRuntime(
                record.id(),
                record.space(),
                record.source(),
                registry.defaultPolicy(),
                true,
                core,
                data,
                spawnBudget,
                record.map().map(ResourceLocation::parse).orElse(null),
                record.areaId().orElse(null),
                settings.reconnect().timeoutNanos());
        rt.onLifecycleChange(() -> recordChanged(rt));
        if (core == null) {
            rt.restoredFaulted(String.valueOf(reason));
            recordChanged(rt);
            releaseLevelAlive(level, rt);
            log.error(-1, "restored FAULTED: " + reason, new IllegalStateException(reason));
        } else {
            rt.transition(MatchLifecycle.PREPARING);
            WorldReconciler.Result reconciled =
                    WorldReconciler.reconcile(writer, level, rt, core); // before the capture
            if (reconciled.rewritten() > 0) {
                log.warn(
                        core.queries().tick(),
                        "{} of its blocks differed from the core's and were put back; {} protected",
                        reconciled.rewritten(),
                        reconciled.protectedBlocks());
            }
            rt.reconciled(reconciled);
            MatchLifecycleOps.prewarm(registry, level, rt, MatchLifecycleOps.captureInitialTerrain(registry));
            rt.transition(MatchLifecycle.READY);
            rt.transition(MatchLifecycle.RUNNING);
            rt.transition(
                    record.lifecycle() == MatchLifecycle.ENDED
                                    || (snapshot != null && snapshot.play().ended())
                            ? MatchLifecycle.ENDED
                            : MatchLifecycle.PAUSED);
            if (!settings.leakTickets()) {
                MatchLifecycleOps.spacePolicy(server, rt).onPause(level, record.id(), record.space());
            }
            for (int handle : core.queries().unitHandles()) {
                rt.bodies().want(handle);
            }
            BodyInvariant.onePerHandle(rt.id(), rt.bodies(), level); // always: a restore is rare
            RegistryData saved = persisted;
            long lastEpoch = record.lastEpoch();
            AreaTerrainStore store = registry.terrainStores().get(record.id().value());
            data.attach(snapshotSupplier(core, store), saved != null ? saved::epoch : () -> lastEpoch);
        }
        registry.register(rt);
        return rt;
    }

    /** On server start: the registry blob, then every saved match from its own blob, or FAULTED with the reason. */
    void loadPersisted(MatchRegistry registry) {
        RegistryData saved = Quarantine.loadRegistry(server.overworld(), System.currentTimeMillis());
        persisted = saved;
        if (saved.quarantineReason() != null) {
            LOG.error("The match registry is quarantined, so no saved match loads: {}", saved.quarantineReason());
            return;
        }
        for (MatchRecord record : saved.records()) {
            loadSaved(registry, record, saved.epoch());
        }
    }

    /**
     * One saved match from its record and its blob file: restored, or FAULTED with the reason when its level is gone,
     * its file is missing or unreadable (copied to {@code <name>.dat.corrupt-<epoch>}), or its blob is quarantined.
     */
    MatchRuntime loadSaved(MatchRegistry registry, MatchRecord record, long epoch) {
        ServerLevel level = server.getLevel(record.space().level());
        if (level == null) {
            return registerFaulted(
                    registry, record, "its level " + record.space().level().location() + " is gone");
        }
        return switch (Quarantine.loadMatch(
                level, record.id(), epoch, settings.reconnect().timeoutNanos())) {
            case Quarantine.Missing missing ->
                registerFaulted(registry, record, "its blob " + MatchData.name(record.id()) + " is missing");
            case Quarantine.CorruptFile corrupt ->
                registerFaulted(
                        registry,
                        record,
                        corrupt.reason() + "; kept as " + corrupt.copy().getFileName());
            case Quarantine.Loaded loaded -> restore(registry, level, record, loaded.data());
        };
    }

    /** On server stop, before the levels save: a new save epoch, and every live blob and the registry dirty. */
    void prepareSave(MatchRegistry registry) {
        for (MatchRuntime rt : registry.matchesMap().values()) {
            writeJournal(rt);
        }
        RegistryData saved = persisted;
        if (saved == null || saved.quarantineReason() != null) {
            return;
        }
        long epoch = saved.nextEpoch();
        for (MatchRuntime rt : registry.matchesMap().values()) {
            MatchRecord record = saved.record(rt.id());
            MatchData data = rt.data();
            if (!rt.persistent() || record == null) {
                continue;
            }
            boolean live = data != null && data.state() == MatchData.State.LIVE;
            saved.put((live ? record.withLastEpoch(epoch) : record)
                    .withLifecycle(rt.lifecycle(), Optional.ofNullable(rt.faultMessage())));
            if (data != null && live) {
                data.setDirty();
            }
        }
    }

    /** At server stop, after the levels unloaded every body: forgets every match without touching the world. */
    void shutdown(MatchRegistry registry) {
        for (AreaTerrainStore store : registry.terrainStores().values()) {
            store.awaitPendingWrites();
        }
        registry.terrainStores().clear();
        journals.values().forEach(DiskJournal::close);
        journals.clear();
        closingJournals.values().forEach(CompletableFuture::join);
        closingJournals.clear();
        registry.matchesMap().clear();
        registry.regionsMap().clear();
        persisted = null;
    }

    private MatchRuntime registerFaulted(MatchRegistry registry, MatchRecord record, String reason) {
        MatchRuntime rt = new MatchRuntime(
                record.id(),
                record.space(),
                record.source(),
                registry.defaultPolicy(),
                true,
                null,
                null,
                spawnBudget,
                record.map().map(ResourceLocation::parse).orElse(null),
                record.areaId().orElse(null),
                settings.reconnect().timeoutNanos());
        rt.restoredFaulted(reason);
        rt.onLifecycleChange(() -> recordChanged(rt));
        recordChanged(rt);
        releaseLevelAlive(server.getLevel(record.space().level()), rt);
        new MatchLog(LOG, record.id()).error(-1, "restored FAULTED: " + reason, new IllegalStateException(reason));
        registry.register(rt);
        return rt;
    }

    /**
     * A match that restored FAULTED never runs, so the level-alive forced chunk an open-world match left in the saved
     * level goes (the chunk is a forced one, which the level persists across a restart).
     */
    private void releaseLevelAlive(@Nullable ServerLevel level, MatchRuntime rt) {
        if (level != null && rt.areaId() != null && !settings.leakTickets()) {
            MatchLifecycleOps.spacePolicy(server, rt).release(level, rt.id(), rt.space());
        }
    }

    /** A saved match's record follows its lifecycle; dispose removes the record itself. */
    void recordChanged(MatchRuntime rt) {
        if (rt.lifecycle() == MatchLifecycle.ENDED && journals.containsKey(rt.id().value())) {
            writeJournal(rt);
            closeJournal(rt.id());
        }
        RegistryData saved = persisted;
        if (!rt.persistent()
                || saved == null
                || saved.quarantineReason() != null
                || rt.lifecycle() == MatchLifecycle.DISPOSED) {
            return;
        }
        MatchRecord record = saved.record(rt.id());
        if (record != null) {
            saved.put(record.withLifecycle(rt.lifecycle(), Optional.ofNullable(rt.faultMessage())));
        }
    }

    /** A disposed saved match: its blob never saves again, its file goes, its record goes. */
    void forget(MatchRuntime rt) {
        MatchData data = rt.data();
        if (data != null) {
            data.dispose();
        }
        ServerLevel level = server.getLevel(rt.space().level());
        if (level != null) {
            try {
                Files.deleteIfExists(Quarantine.dataFile(level, MatchData.name(rt.id())));
            } catch (IOException e) {
                new MatchLog(LOG, rt.id()).error(rt.tick(), "cannot delete the blob of the disposed match", e);
            }
        }
        RegistryData saved = persisted;
        if (saved != null && saved.quarantineReason() == null) {
            saved.remove(rt.id());
        }
    }

    JournalSink journalSink(MatchId id, boolean persistent, boolean restoring) {
        JournalSink sink = DiskJournal.sink(
                settings.journal(),
                server,
                replayFiles,
                id,
                settings.journalRingMinutes(),
                settings.recordFullReplays(),
                persistent,
                restoring,
                closingJournals.getOrDefault(id.value(), CompletableFuture.completedFuture(null)));
        if (sink instanceof DiskJournal journal) {
            journals.put(id.value(), journal);
        }
        return sink;
    }

    void closeJournal(MatchId id) {
        DiskJournal journal = journals.remove(id.value());
        if (journal != null) {
            closingJournals.values().removeIf(CompletableFuture::isDone);
            closingJournals.put(id.value(), journal.closeAsync());
        }
    }

    /** Publishes the match journal once more at disposal or save. */
    void writeJournal(MatchRuntime rt) {
        MatchCore core = rt.core();
        if (core != null) {
            core.flushJournal();
        }
    }

    RegistryData usableRegistry() {
        RegistryData saved = persisted;
        if (saved == null) {
            throw new MatchRefusedException("saved matches are not loaded yet");
        }
        if (saved.quarantineReason() != null) {
            throw new MatchRefusedException("saved matches are off: " + saved.quarantineReason());
        }
        return saved;
    }

    MatchId allocateId() {
        RegistryData saved = persisted;
        if (saved != null && saved.quarantineReason() == null) {
            return saved.allocateId();
        }
        return new MatchId(nextId++);
    }

    static Supplier<MatchSnapshot> snapshotSupplier(MatchCore core, @Nullable AreaTerrainStore store) {
        return store == null
                ? core::snapshot
                : () -> {
                    store.saveDirty(core.queries());
                    return core.snapshot();
                };
    }

    void updateMinimumSnapshotTick(MatchRuntime rt) {
        RegistryData saved = persisted;
        if (rt.persistent() && saved != null) {
            MatchRecord record = Objects.requireNonNull(saved.record(rt.id()));
            saved.put(record.withMinimumSnapshotTick(rt.tick()));
        }
    }
}
