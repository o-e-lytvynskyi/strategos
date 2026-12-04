package dev.strategos.mod.client.menu;

import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.net.ClientPayloads;
import dev.strategos.mod.server.net.payload.TutorialRequestPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Adds the Strategos entry points beside Minecraft's play buttons on the title screen. */
public final class SkirmishEntry {
    private static final int GAP = 4;

    private SkirmishEntry() {}

    public static void onInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof TitleScreen title)) return;
        Minecraft mc = Minecraft.getInstance();
        Component singleplayer = Component.translatable("menu.singleplayer");
        Component multiplayer = Component.translatable("menu.multiplayer");
        for (GuiEventListener listener : List.copyOf(event.getListenersList())) {
            if (!(listener instanceof Button button)) continue;
            if (button.getMessage().equals(singleplayer)) {
                addBeside(event, button, "strategos.skirmish.button", () -> mc.setScreen(new SkirmishScreen(title)));
            } else if (button.getMessage().equals(multiplayer)) {
                addBeside(
                        event,
                        button,
                        "strategos.tutorial.button",
                        () -> StrategosClient.arena()
                                .launchWhenReady(
                                        mc, title, () -> ClientPayloads.toServer(TutorialRequestPayload.START)));
            }
        }
    }

    private static void addBeside(ScreenEvent.Init.Post event, Button original, String label, Runnable action) {
        int half = (original.getWidth() - GAP) / 2;
        original.setWidth(half);
        event.addListener(Button.builder(Component.translatable(label), press -> action.run())
                .bounds(original.getX() + half + GAP, original.getY(), half, original.getHeight())
                .build());
    }
}
