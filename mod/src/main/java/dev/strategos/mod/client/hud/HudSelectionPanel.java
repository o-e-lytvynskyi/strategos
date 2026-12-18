package dev.strategos.mod.client.hud;

import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.hud.SelectionPanel;
import dev.strategos.core.client.hud.SelectionSummary;
import dev.strategos.core.client.order.CarrierOrders;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.sim.UnitState;
import dev.strategos.mod.client.StrategosClient;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** The selection panel's drawing: split out of {@link RtsHud} in M11 T2. Client thread only. */
final class HudSelectionPanel {
    private final HudPaint paint;
    private final HudTheme theme;
    private final HudCardPresentation cardPresentation;
    private final HudBuildingCard buildingCard;

    HudSelectionPanel(HudPaint paint, HudCardPresentation cardPresentation, HudBuildingCard buildingCard) {
        this.paint = paint;
        this.theme = paint.theme;
        this.cardPresentation = cardPresentation;
        this.buildingCard = buildingCard;
    }

    /** The panel for a non-empty selection {@code p}, in its rectangle. */
    void draw(GuiGraphics g, SelectionPanel p) {
        Font font = Minecraft.getInstance().font;
        TemplateSet templates = StrategosClient.templates();
        HudRect r = RtsHud.layout().selectionPanel();
        int pad = theme.padding();
        paint.panel(g, r);
        switch (p.kind()) {
            case TYPES -> {
                int capacity = SelectionPanel.typeCapacity(r, pad);
                List<SelectionSummary.TypeCount> types = p.summary().types();
                for (int k = 0; k < types.size() && k < capacity; k++) {
                    HudRect cell = SelectionPanel.typeCell(r, pad, k);
                    boolean more = k == capacity - 1 && types.size() > capacity;
                    if (!more) {
                        cardPresentation.icon(g, font, templates, types.get(k).template(), cell);
                    }
                    String count = more
                            ? "+" + (types.size() - k)
                            : String.valueOf(types.get(k).count());
                    g.drawString(
                            font,
                            count,
                            cell.right() - font.width(count),
                            cell.bottom() - font.lineHeight + 1,
                            theme.text(),
                            true);
                }
            }
            case UNIT -> {
                SelectionPanel.Unit u = java.util.Objects.requireNonNull(p.unit());
                cardPresentation.icon(g, font, templates, u.template(), SelectionPanel.icon(r, pad));
                paint.text(
                        g,
                        font,
                        r,
                        0,
                        HudCardPresentation.name(templates, u.template()),
                        StrategosClient.colour(u.faction()));
                paint.text(
                        g,
                        font,
                        r,
                        1,
                        u.own()
                                ? HudCardPresentation.tr(
                                        "strategos.hud.unit.hp_own", Math.round(u.health()), Math.round(u.maxHealth()))
                                : HudCardPresentation.tr(
                                        "strategos.hud.unit.hp_other", Math.round(100.0 * u.health() / u.maxHealth())),
                        theme.text());
                if (u.own()) {
                    String state = UnitState.ofCode(u.state()).id();
                    List<String> resources = StrategosClient.resources();
                    if (u.carried() >= 0 && u.load() > 0) {
                        state += " · " + u.load() / 1000 + " "
                                + (u.carried() < resources.size() ? resources.get(u.carried()) : "?");
                    }
                    if (u.cargo() >= 0) { // a transport: how many are aboard (UNIT-08)
                        state += " · "
                                + CarrierOrders.cargoLine(u.cargo(), CarrierOrders.capacity(templates, u.template()));
                    }
                    String rank = SelectionPanel.rankLine(u.standing());
                    paint.text(g, font, r, 2, rank.isEmpty() ? state : state + " · " + rank, theme.dimText());
                }
            }
            case BUILDING -> {
                BuildingState.Entry selected = java.util.Objects.requireNonNull(p.building());
                buildingCard.building(g, font, templates, r, pad, selected);
                MatchJoin joined = StrategosClient.match();
                if (!selected.own() && joined != null && joined.controlsFaction(selected.faction())) {
                    paint.text(
                            g, font, r, 3, HudCardPresentation.tr("strategos.hud.allied_resources"), theme.dimText());
                }
            }
            case DEPOSIT -> {
                DepositState.Entry d = java.util.Objects.requireNonNull(p.deposit());
                List<String> resources = StrategosClient.resources();
                cardPresentation.icon(g, font, templates, d.template(), SelectionPanel.icon(r, pad));
                paint.text(g, font, r, 0, HudCardPresentation.name(templates, d.template()), theme.text());
                paint.text(
                        g,
                        font,
                        r,
                        1,
                        SelectionPanel.depositLine(
                                d, d.resource() < resources.size() ? resources.get(d.resource()) : "?"),
                        theme.text());
            }
            default -> {}
        }
    }
}
