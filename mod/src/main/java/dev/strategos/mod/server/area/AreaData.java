package dev.strategos.mod.server.area;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.persist.NbtBridge;
import dev.strategos.mod.server.persist.Quarantine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.jspecify.annotations.Nullable;

/**
 * The server's saved open-world areas, {@code strategos_areas} in the overworld's data storage (MAP-06, M13 §2.7).
 * Uses the same quarantine pattern as {@code RegistryData}: an unreadable or invalid blob is never overwritten and
 * refuses mutations.
 */
public final class AreaData extends SavedData {
    public static final String NAME = "strategos_areas";

    static final int VERSION = 1;

    private static final Codec<List<AreaRecord>> RECORDS = AreaRecord.CODEC.listOf();

    private final TreeMap<Integer, AreaRecord> records = new TreeMap<>();
    private int nextId = 1;
    private @Nullable CompoundTag raw;
    private @Nullable String quarantineReason;

    public AreaData() {}

    public static SavedData.Factory<AreaData> factory() {
        return new SavedData.Factory<>(AreaData::new, AreaData::load);
    }

    /** Loads from overworld storage, quarantining unreadable files without overwriting them. */
    public static AreaData loadFromStorage(ServerLevel overworld, long fallbackEpoch) {
        DimensionDataStorage storage = overworld.getDataStorage();
        Path file = Quarantine.dataFile(overworld, NAME);
        if (!Files.exists(file)) {
            return storage.computeIfAbsent(factory(), NAME);
        }
        AreaData data = storage.get(factory(), NAME);
        if (data == null) {
            Path copy = file.resolveSibling(file.getFileName() + ".corrupt-" + fallbackEpoch);
            try {
                Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            } catch (IOException e) {
                throw new IllegalStateException("cannot keep a copy of the unreadable " + file, e);
            }
            return unreadable("vanilla could not read " + file.getFileName() + "; copied to " + copy);
        }
        return data;
    }

    /** Decodes {@code tag}, or returns a quarantined {@link AreaData} without throwing. */
    public static AreaData load(CompoundTag tag, HolderLookup.Provider registries) {
        try {
            if (!tag.contains("v", Tag.TAG_ANY_NUMERIC) || tag.getInt("v") != VERSION) {
                return quarantined(tag, "area registry version " + tag.get("v") + ", this build reads " + VERSION);
            }
            if (!tag.contains("nextId", Tag.TAG_ANY_NUMERIC)) {
                return quarantined(tag, "the area registry has no nextId");
            }
            Tag listed = tag.get("records");
            if (listed == null) {
                return quarantined(tag, "the area registry has no records");
            }
            DataResult<List<AreaRecord>> decoded = NbtBridge.decode(RECORDS, listed);
            if (decoded.error().isPresent()) {
                return quarantined(
                        tag,
                        "the area records do not decode: "
                                + decoded.error().get().message());
            }
            AreaData data = new AreaData();
            data.nextId = tag.getInt("nextId");
            if (data.nextId < 1) {
                return quarantined(tag, "nextId " + data.nextId + " is less than 1");
            }
            Set<String> liveNames = new HashSet<>();
            for (AreaRecord record : decoded.getOrThrow()) {
                if (record.id() >= data.nextId) {
                    return quarantined(tag, "area record #" + record.id() + " is not below nextId " + data.nextId);
                }
                if (data.records.put(record.id(), record) != null) {
                    return quarantined(tag, "area record #" + record.id() + " is listed twice");
                }
                if (record.isLive() && !liveNames.add(record.name())) {
                    return quarantined(tag, "live area name '" + record.name() + "' is listed twice");
                }
            }
            return data;
        } catch (RuntimeException e) {
            return quarantined(tag, "cannot read the area registry: " + e);
        }
    }

    public static AreaData unreadable(String reason) {
        return quarantined(new CompoundTag(), reason);
    }

    private static AreaData quarantined(CompoundTag tag, String reason) {
        AreaData data = new AreaData();
        data.raw = tag.copy();
        data.quarantineReason = reason;
        return data;
    }

    public @Nullable String quarantineReason() {
        return quarantineReason;
    }

    public int allocateId() {
        requireUsable();
        int id = nextId++;
        setDirty();
        return id;
    }

    public Collection<AreaRecord> records() {
        return List.copyOf(records.values());
    }

    public @Nullable AreaRecord record(int id) {
        return records.get(id);
    }

    public void put(AreaRecord record) {
        requireUsable();
        records.put(record.id(), record);
        setDirty();
    }

    /** Test-only cleanup so GameTest batches leave no synthetic areas behind. */
    void removeForTest(int id) {
        requireUsable();
        if (records.remove(id) != null) {
            setDirty();
        }
    }

    @Override
    public boolean isDirty() {
        return raw == null && super.isDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag kept = raw;
        if (kept != null) {
            return kept.copy();
        }
        tag.putInt("v", VERSION);
        tag.putInt("nextId", nextId);
        tag.put("records", NbtBridge.encode(RECORDS, List.copyOf(records.values())));
        return tag;
    }

    private void requireUsable() {
        if (quarantineReason != null) {
            throw new MatchRefusedException(
                    "the area registry blob is quarantined, so areas are off: " + quarantineReason);
        }
    }
}
