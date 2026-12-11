package dev.strategos.mod.client.hud;

import dev.strategos.core.client.hud.DiplomacyPanel;
import dev.strategos.core.client.hud.DiplomacyPanel.Button;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.protocol.Command;
import dev.strategos.mod.client.StrategosClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The diplomacy panel (MATCH-11, M14 T18): a {@link DiplomacyPanel} drawn over the HUD, read afresh every frame so a
 * stance change or a gift shows at once. A click presses the button under it as the model says: a stance goes to the
 * server as SET_RELATION, a tribute as TRIBUTE (a hundred, Shift five hundred). Esc or the key that opened it closes
 * it, and the RTS screen comes back by itself. Client thread only.
 */
public final class DiplomacyScreen extends Screen {
    private static final int TOP = 40;

    private final Consumer<Command> send;
    private final BiPredicate<Integer, Integer> closeKey;
    private final HudPaint paint = new HudPaint();
    private int picked;
    private int scroll;

    public DiplomacyScreen(Consumer<Command> send, BiPredicate<Integer, Integer> closeKey) {
        super(Component.translatable("strategos.diplomacy.title"));
        this.send = send;
        this.closeKey = closeKey;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (closeKey.test(keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** The model of this frame: relations and the viewer's own stances as the server sent them. */
    private DiplomacyPanel panel() {
        return DiplomacyPanel.of(
                StrategosClient.match(),
                StrategosClient.presentation(),
                StrategosClient.resources(),
                picked,
                scroll,
                DiplomacyPanel.fit(height, TOP),
                f -> StrategosClient.model().defeated(f));
    }

    private int left(DiplomacyPanel panel) {
        return panel.left(width);
    }

    /** The wheel pages through the rows when they do not all fit. */
    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        DiplomacyPanel panel = panel();
        if (panel.maxScroll() > 0 && scrollY != 0) {
            scroll = panel.withScroll(panel.scroll() + (scrollY < 0 ? 1 : -1)).scroll();
            return true;
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        DiplomacyPanel panel = panel();
        if (button == 0) {
            var faction = StrategosClient.model().faction();
            var hit = panel.buttonAt(faction, left(panel), TOP, x, y);
            if (hit.isPresent()) {
                if (hit.get().kind() == DiplomacyPanel.Kind.PICK) {
                    picked = hit.get().arg();
                } else {
                    panel.press(hit.get(), faction, hasShiftDown()).ifPresent(send);
                }
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(g);
        Font f = font;
        DiplomacyPanel panel = panel();
        int left = left(panel);
        g.drawString(f, title, left, TOP - f.lineHeight - 8, paint.theme.text(), false);
        if (panel.rows().isEmpty()) {
            g.drawString(
                    f, Component.translatable("strategos.diplomacy.none"), left, TOP, paint.theme.dimText(), false);
            return;
        }
        var faction = StrategosClient.model().faction();
        @Nullable Button hovered = null;
        for (Button b : panel.buttons(faction)) {
            HudRect r = panel.rect(b, left, TOP);
            drawButton(g, panel, b, r);
            if (r.contains(mouseX, mouseY)) {
                hovered = b;
            }
        }
        for (int i = panel.scroll(); i < panel.scroll() + panel.shown(); i++) {
            DiplomacyPanel.Row row = panel.rows().get(i);
            int y = panel.rowTop(i, TOP);
            g.fill(left, y + 1, left + 5, y + 13, 0xFF000000 | StrategosClient.colour(row.faction()));
            String relation = Component.translatable(
                            row.defeated()
                                    ? "strategos.diplomacy.defeated"
                                    : "strategos.diplomacy.relation."
                                            + row.relation().name().toLowerCase(Locale.ROOT))
                    .getString();
            String name = f.plainSubstrByWidth(row.name(), DiplomacyPanel.NAME_W - 8);
            g.drawString(f, name, left + 8, y, row.defeated() ? paint.theme.dimText() : paint.theme.text(), false);
            g.drawString(
                    f,
                    f.plainSubstrByWidth(relation, DiplomacyPanel.NAME_W - 8),
                    left + 8,
                    y + 8,
                    paint.theme.dimText(),
                    false);
        }
        if (panel.maxScroll() > 0) {
            g.drawString(
                    f,
                    f.plainSubstrByWidth(
                            Component.translatable(
                                            "strategos.diplomacy.scroll",
                                            panel.scroll() + 1,
                                            panel.scroll() + panel.shown(),
                                            panel.rows().size())
                                    .getString(),
                            panel.width()),
                    left,
                    TOP + panel.height() + 2,
                    paint.theme.dimText(),
                    false);
        }
        if (hovered != null) {
            g.renderComponentTooltip(f, tooltip(panel, hovered), mouseX, mouseY);
        }
    }

    private void drawButton(GuiGraphics g, DiplomacyPanel panel, Button b, HudRect r) {
        g.fill(r.x(), r.y(), r.right(), r.bottom(), paint.theme.panel());
        g.renderOutline(r.x(), r.y(), r.width(), r.height(), b.on() ? paint.theme.accent() : paint.theme.border());
        String label = switch (b.kind()) {
            case PICK -> b.arg() < panel.resources().size() ? panel.resources().get(b.arg()) : "?";
            case RELATE ->
                Component.translatable("strategos.diplomacy." + stance(b.arg())).getString();
            case TRIBUTE ->
                Component.translatable("strategos.diplomacy.give", DiplomacyPanel.STEP)
                        .getString();
        };
        int colour = b.enabled() ? (b.on() ? paint.theme.accent() : paint.theme.text()) : paint.theme.dimText();
        String fitted = font.plainSubstrByWidth(label, r.width() - 6);
        g.drawString(font, fitted, r.x() + (r.width() - font.width(fitted)) / 2, r.y() + 3, colour, false);
    }

    private static String stance(int stance) {
        return stance == 0 ? "ally" : stance == 1 ? "neutral" : "enemy";
    }

    private static List<Component> tooltip(DiplomacyPanel panel, Button b) {
        List<Component> out = new ArrayList<>();
        boolean named = b.kind() != DiplomacyPanel.Kind.RELATE
                && b.arg() < panel.resources().size();
        String resource = named ? panel.resources().get(b.arg()) : "?";
        switch (b.kind()) {
            case PICK -> out.add(Component.translatable("strategos.diplomacy.tooltip.pick", resource));
            case RELATE -> {
                out.add(Component.translatable(
                        "strategos.diplomacy.tooltip.stance",
                        panel.rows().get(b.row()).name()));
                if (!b.enabled()) {
                    out.add(Component.translatable("strategos.diplomacy.tooltip.locked"));
                }
            }
            case TRIBUTE ->
                out.add(Component.translatable(
                        "strategos.diplomacy.tooltip.give",
                        DiplomacyPanel.STEP,
                        resource,
                        panel.rows().get(b.row()).name(),
                        DiplomacyPanel.SHIFT_STEP));
        }
        return out;
    }
}
