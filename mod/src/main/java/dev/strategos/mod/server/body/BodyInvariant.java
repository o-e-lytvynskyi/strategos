package dev.strategos.mod.server.body;

import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/**
 * The one-body-per-unit rule (CORE-09, M13 §2.6): the level holds at most one live body entity for each handle of a
 * match, and the registry's body of a handle is that one. {@link BodyRegistry} creates a body only for a handle it holds
 * none for; this check is the proof, run where a second body could come from: after a materialisation (only while GameTests
 * {@linkplain #enableChecks enable} it; production reads one property per body made) and always when a saved match is restored.
 * Server thread only.
 */
public final class BodyInvariant {
    /** The system property that switches the check after materialisation on. */
    public static final String PROPERTY = "strategos.bodyInvariant";

    private BodyInvariant() {}

    /** GameTests: checks after every materialisation that made a body (on) or none (off, the default). */
    public static void enableChecks(boolean on) {
        if (on) {
            System.setProperty(PROPERTY, "true");
        } else {
            System.clearProperty(PROPERTY);
        }
    }

    /** Whether {@link BodyRegistry#materialise} checks after making bodies. */
    public static boolean checksEnabled() {
        return Boolean.getBoolean(PROPERTY);
    }

    /**
     * Fails with the duplicate handles when {@code level} holds two live bodies of one handle of match {@code id}, or
     * when a body {@code bodies} registers is not the one the level holds for its handle.
     *
     * @throws IllegalStateException naming the match and the handles
     */
    public static void onePerHandle(MatchId id, BodyRegistry bodies, ServerLevel level) {
        IntArrayList handles = new IntArrayList();
        IntRBTreeSet unregistered = new IntRBTreeSet();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof UnitEntity body && !body.isRemoved()) {
                UnitSpawnData data = body.spawnData();
                if (data != null && data.matchId() == id.value()) {
                    handles.add(data.handle());
                    UnitEntity registered = bodies.get(data.handle());
                    if (registered != null && !registered.equals(body)) {
                        unregistered.add(data.handle());
                    }
                }
            }
        }
        IntRBTreeSet duplicates = duplicates(handles);
        if (!duplicates.isEmpty() || !unregistered.isEmpty()) {
            throw new IllegalStateException(id + ": two bodies for handles " + duplicates
                    + (unregistered.isEmpty() ? "" : "; the registry's body is not the level's for " + unregistered));
        }
    }

    /** The handles that occur more than once in {@code handles}, ascending. */
    public static IntRBTreeSet duplicates(IntArrayList handles) {
        IntRBTreeSet seen = new IntRBTreeSet();
        IntRBTreeSet duplicates = new IntRBTreeSet();
        for (int i = 0; i < handles.size(); i++) {
            if (!seen.add(handles.getInt(i))) {
                duplicates.add(handles.getInt(i));
            }
        }
        return duplicates;
    }
}
