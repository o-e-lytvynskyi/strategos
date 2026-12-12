package dev.strategos.mod.client.audio;

import dev.strategos.core.client.audio.PhaseMusicController;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.mod.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.SelectMusicEvent;
import org.jspecify.annotations.Nullable;

/** Owns the client music channel while a phase track is selected. */
public final class PhaseMusicPlayer {
    private final PhaseMusicController controller = new PhaseMusicController();
    private @Nullable SoundEvent desired;
    private @Nullable SoundInstance instance;
    private int retryTicks;

    /** MusicManager consults this before scheduling its next track. */
    public void selectMusic(SelectMusicEvent event) {
        if (desired != null) {
            event.overrideMusic(null);
        }
    }

    public void tick(Minecraft game, @Nullable MatchJoin join, @Nullable FactionState faction, boolean ended) {
        SoundManager sounds = game.getSoundManager();
        switch (controller.update(join, faction, ended)) {
            case PLAY_VILLAGE -> change(game, ModSounds.VILLAGE.get());
            case PLAY_TOWN -> change(game, ModSounds.TOWN.get());
            case PLAY_CITY -> change(game, ModSounds.CITY.get());
            case STOP -> {
                stopInstance(sounds);
                desired = null;
            }
            case KEEP -> {}
        }
        SoundEvent track = desired;
        SoundInstance playing = instance;
        if (track == null || (playing != null && sounds.isActive(playing))) {
            return;
        }
        if (retryTicks > 0) {
            retryTicks--;
            return;
        }
        if (game.options.getSoundSourceVolume(SoundSource.MUSIC) > 0
                && game.options.getSoundSourceVolume(SoundSource.MASTER) > 0) {
            // Same channel and listener settings as forMusic, with looping enabled for the streamed
            // audio.
            SoundInstance next = new SimpleSoundInstance(
                    track.getLocation(),
                    SoundSource.MUSIC,
                    1.0F,
                    1.0F,
                    SoundInstance.createUnseededRandom(),
                    true,
                    0,
                    SoundInstance.Attenuation.NONE,
                    0,
                    0,
                    0,
                    true);
            sounds.play(next);
            instance = next;
            // The engine can decline a start during a device change or resource reload.
            retryTicks = 20;
        }
    }

    public void stop(Minecraft game) {
        tick(game, null, null, false);
    }

    private void change(Minecraft game, SoundEvent track) {
        stopInstance(game.getSoundManager());
        if (desired == null) {
            game.getMusicManager().stopPlaying();
        }
        desired = track;
        retryTicks = 0;
    }

    private void stopInstance(SoundManager sounds) {
        SoundInstance playing = instance;
        if (playing != null) {
            sounds.stop(playing);
            instance = null;
        }
    }
}
