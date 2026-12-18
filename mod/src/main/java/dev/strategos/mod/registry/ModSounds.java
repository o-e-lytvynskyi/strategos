package dev.strategos.mod.registry;

import dev.strategos.mod.Strategos;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Strategos's sound events, registered on both physical sides. */
public final class ModSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(Registries.SOUND_EVENT, Strategos.MOD_ID);

    public static final DeferredHolder<SoundEvent, SoundEvent> VILLAGE = sound("music.village");
    public static final DeferredHolder<SoundEvent, SoundEvent> TOWN = sound("music.town");
    public static final DeferredHolder<SoundEvent, SoundEvent> CITY = sound("music.city");

    public static final DeferredHolder<SoundEvent, SoundEvent> MATCH_START = sound("cue.match_start");
    public static final DeferredHolder<SoundEvent, SoundEvent> PHASE_ADVANCE = sound("cue.phase_advance");
    public static final DeferredHolder<SoundEvent, SoundEvent> UNDER_ATTACK = sound("cue.under_attack");
    public static final DeferredHolder<SoundEvent, SoundEvent> VICTORY = sound("cue.victory");
    public static final DeferredHolder<SoundEvent, SoundEvent> DEFEAT = sound("cue.defeat");

    private ModSounds() {}

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUND_EVENTS.register(name, SoundEvent::createVariableRangeEvent);
    }

    public static void register(IEventBus bus) {
        SOUND_EVENTS.register(bus);
    }
}
