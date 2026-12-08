package dev.strategos.mod.client.menu;

import dev.strategos.core.client.replay.ReplayPlaybackController.TemplateMismatchException;
import dev.strategos.mod.client.StrategosClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Lists local replay exports and recordings belonging to singleplayer saves. */
public final class ReplayBrowserScreen extends Screen {
    private static final Logger LOG = LoggerFactory.getLogger(ReplayBrowserScreen.class);
    private static final int ROW = 24;
    private final Screen parent;
    private final List<ReplayFile> replays = new ArrayList<>();
    private int page;
    private Component status = Component.empty();

    public ReplayBrowserScreen(Screen parent) {
        super(Component.translatable("strategos.replay.title"));
        this.parent = parent;
        Path game = Minecraft.getInstance().gameDirectory.toPath();
        scan(game.resolve("strategos/replays"), "");
        scan(game.resolve("strategos/journals"), "");
        Path saves = game.resolve("saves");
        if (Files.isDirectory(saves)) {
            try (Stream<Path> worlds = Files.list(saves)) {
                worlds.filter(Files::isDirectory)
                        .forEach(world -> scan(
                                world.resolve("strategos/journals"),
                                world.getFileName().toString()));
            } catch (IOException | RuntimeException error) {
                listFailed(error);
            }
        }
        replays.sort(Comparator.comparing(ReplayFile::world).thenComparing(ReplayFile::name));
    }

    private void scan(Path folder, String world) {
        if (!Files.exists(folder)) return;
        try (Stream<Path> files = Files.list(folder)) {
            files.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".strj"))
                    .forEach(file -> replays.add(
                            new ReplayFile(file, world, file.getFileName().toString())));
        } catch (IOException | RuntimeException error) {
            listFailed(error);
        }
    }

    private void listFailed(Exception error) {
        LOG.warn("Could not list local replays", error);
        status = Component.translatable("strategos.replay.list_error");
    }

    @Override
    protected void init() {
        int visible = Math.max(1, (height - 85) / ROW);
        int pages = Math.max(1, (replays.size() + visible - 1) / visible);
        page = Math.clamp(page, 0, pages - 1);
        int panel = Math.min(360, width - 16);
        int left = (width - panel) / 2;
        int from = page * visible;
        for (int i = from; i < Math.min(from + visible, replays.size()); i++) {
            ReplayFile replay = replays.get(i);
            Component label = replay.world().isEmpty()
                    ? Component.translatable("strategos.replay.file", replay.name())
                    : Component.translatable("strategos.replay.world_file", replay.world(), replay.name());
            addRenderableWidget(Button.builder(label, button -> open(replay))
                    .bounds(left, 34 + (i - from) * ROW, panel, 20)
                    .build());
        }
        addRenderableWidget(Button.builder(
                                        Component.translatable("strategos.replay.previous"), button -> changePage(-1))
                                .bounds(left, height - 27, 64, 20)
                                .build())
                        .active =
                page > 0;
        addRenderableWidget(Button.builder(Component.translatable("strategos.replay.next"), button -> changePage(1))
                                .bounds(left + panel - 64, height - 27, 64, 20)
                                .build())
                        .active =
                page + 1 < pages;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
                .bounds(width / 2 - 32, height - 27, 64, 20)
                .build());
    }

    private void changePage(int delta) {
        page += delta;
        clearWidgets();
        init();
    }

    private void open(ReplayFile replay) {
        try {
            StrategosClient.rts().openReplay(replay.path());
        } catch (TemplateMismatchException error) {
            LOG.warn("Could not open replay {}", replay.path(), error);
            status = Component.translatable("strategos.replay.template_mismatch");
        } catch (IOException | RuntimeException error) {
            LOG.warn("Could not open replay {}", replay.path(), error);
            playbackFailed();
        }
    }

    public void playbackFailed() {
        status = Component.translatable("strategos.replay.open_error");
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        if (replays.isEmpty()) {
            graphics.drawCenteredString(
                    font, Component.translatable("strategos.replay.empty"), width / 2, height / 2, 0xDCE4EA);
        }
        graphics.drawCenteredString(font, status, width / 2, height - 43, 0xFFD2A4);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    private record ReplayFile(Path path, String world, String name) {}
}
