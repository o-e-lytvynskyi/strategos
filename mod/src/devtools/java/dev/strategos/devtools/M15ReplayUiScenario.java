package dev.strategos.devtools;

import dev.strategos.core.client.hud.HudLayout.ReplayBarLayout;
import dev.strategos.core.client.look.PaletteMode;
import dev.strategos.core.client.replay.ReplayPlaybackController;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.SpawnUnits;
import dev.strategos.core.protocol.Stop;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.CorePorts;
import dev.strategos.core.sim.MatchBounds;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.TickInputs;
import dev.strategos.core.sim.journal.JournalExport;
import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.core.sim.journal.JournalWriter;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.StrategosClientConfig;
import dev.strategos.mod.client.hud.RtsHud;
import dev.strategos.mod.client.rts.RtsScreen;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

/** Exercises the detached replay map and transport bar with a real local journal. */
final class M15ReplayUiScenario implements Scenario {
    static final String NAME = "m15_replay_ui";

    private static final int END_TICK = 120;

    private @Nullable PaletteMode originalPalette;
    private double originalScale;
    private int frames;
    private int capture;
    private @Nullable ReplayBarLayout defaultLayout;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean runsWithoutWorld() {
        return true;
    }

    @Override
    public boolean prepareTitle(Minecraft mc, ScenarioContext ctx) {
        originalPalette = StrategosClient.paletteMode();
        originalScale = StrategosClient.hudScale();
        configure(PaletteMode.DEFAULT, 1.0);
        Path path = ctx.out.resolve("m15-replay.strj");
        try {
            writeReplay(path);
            StrategosClient.rts().openReplay(path);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open the replay fixture", e);
        }
        ReplayPlaybackController playback =
                Objects.requireNonNull(StrategosClient.rts().replay());
        playback.setSpeed(2);
        playback.seekFraction(0.5f);
        return true;
    }

    @Override
    public void frameEnd() {
        frames++;
    }

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        if (frames < 2 || ctx.captureName != null) {
            return false;
        }
        var rts = StrategosClient.rts();
        var bar = Objects.requireNonNull(rts.replay()).bar();
        var units = StrategosClient.model().units();
        if (units.stream().filter(unit -> unit.faction() == 0).count() != 6
                || units.stream().filter(unit -> unit.faction() == 1).count() != 6) {
            throw new IllegalStateException("replay did not project both recorded factions");
        }
        if (!(mc.screen instanceof RtsScreen)
                || mc.level != null
                || bar.startTick() != 0
                || bar.endTick() != END_TICK
                || bar.currentTick() != END_TICK / 2
                || Float.compare(bar.fraction(), 0.5f) != 0
                || !bar.paused()
                || bar.speed() != 2
                || rts.send(new Stop(UnitSet.of(units.getFirst().index())))) {
            throw new IllegalStateException("unexpected replay transport or command availability: " + bar);
        }

        var layout = RtsHud.layout().replayBar();
        switch (capture) {
            case 0 -> {
                checkStyle(PaletteMode.DEFAULT, 1.0);
                defaultLayout = layout;
                ctx.capture("replay_bar_default");
            }
            case 1 -> {
                configure(PaletteMode.DEUTERANOPIA, 1.25);
                frames = 0;
            }
            case 2 -> {
                checkStyle(PaletteMode.DEUTERANOPIA, 1.25);
                var original = Objects.requireNonNull(defaultLayout);
                if (layout.panel().y() >= original.panel().y()
                        || layout.panel().height() <= original.panel().height()
                        || layout.play().width() <= original.play().width()
                        || layout.play().height() <= original.play().height()) {
                    throw new IllegalStateException("HUD scaling did not enlarge and reposition the replay bar");
                }
                ctx.capture("replay_bar_deuteranopia_scaled");
            }
            default -> {
                ctx.result.addProperty("replayTick", bar.currentTick());
                ctx.result.addProperty("speed", bar.speed());
                ctx.result.addProperty("commandsLocked", true);
                return true;
            }
        }
        capture++;
        return false;
    }

    @Override
    public void cleanup() {
        PaletteMode palette = originalPalette;
        if (palette != null) {
            originalPalette = null;
            try {
                StrategosClient.rts().exitReplay();
            } finally {
                configure(palette, originalScale);
            }
        }
    }

    private static void configure(PaletteMode palette, double scale) {
        StrategosClientConfig.INSTANCE.paletteMode.set(palette);
        StrategosClientConfig.INSTANCE.hudScale.set(scale);
    }

    private static void checkStyle(PaletteMode palette, double scale) {
        if (StrategosClient.paletteMode() != palette || Double.compare(StrategosClient.hudScale(), scale) != 0) {
            throw new IllegalStateException("replay HUD configuration was not applied");
        }
    }

    private static void writeReplay(Path path) throws IOException {
        var config = new MatchConfig(new MatchId(1), 9, new MatchBounds(32, 32, 0, 16, 1), 2, MatchRules.DEFAULTS);
        var core = MatchCore.create(config, StrategosClient.templates(), CorePorts.of(() -> 0L));
        var writer = new JournalWriter(core.snapshot(), 20, 600, 40);
        for (int tick = 1; tick <= END_TICK; tick++) {
            TickInputs inputs = tick == 1
                    ? new TickInputs(tick, List.of(spawn(1, 0, new Vec2d(8, 12)), spawn(2, 1, new Vec2d(24, 20))))
                    : TickInputs.empty(tick);
            core.step(inputs);
            writer.record(inputs);
            if (tick % 20 == 0) {
                writer.checkpoint(tick, core.stateHash());
            }
            if (writer.segmentDue()) {
                writer.startSegment(core.snapshot());
            }
        }
        Files.createDirectories(path.getParent());
        Files.write(path, JournalFormat.encode(new JournalExport(writer.view(), END_TICK, core.stateHash())));
    }

    private static CommandEnvelope spawn(int sequence, int faction, Vec2d point) {
        return new CommandEnvelope(
                PlayerSlot.ADMIN,
                sequence,
                0,
                new SpawnUnits(TemplateSet.WORKER, new FactionSlot(faction), point, 6, 2));
    }
}
