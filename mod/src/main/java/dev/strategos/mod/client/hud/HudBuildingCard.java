package dev.strategos.mod.client.hud;

import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.hud.PhasePanel;
import dev.strategos.core.client.hud.SelectionPanel;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.QueueEntry;
import dev.strategos.mod.client.StrategosClient;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import org.jspecify.annotations.Nullable;

/**
 * What the HUD draws about an own building: its entry in the selection panel (state, queue, a field's crop) and the
 * next phase's checklist above the command card (UI-13). Split out of {@link RtsHud} in M6 T1. Client thread only.
 */
final class HudBuildingCard {
    private final HudPaint paint;
    private final HudTheme theme;
    private final HudCardPresentation cardPresentation;

    /** The phase panel's tree button as last drawn (TECH-05), null while no panel shows. */
    private @Nullable HudRect treeButton;

    HudBuildingCard(HudPaint paint, HudCardPresentation cardPresentation) {
        this.paint = paint;
        this.theme = paint.theme;
        this.cardPresentation = cardPresentation;
    }

    /** One building: its name and state, then its queue with the head's progress, or a field's crop. */
    void building(GuiGraphics g, Font font, TemplateSet templates, HudRect r, int pad, BuildingState.Entry b) {
        cardPresentation.icon(g, font, templates, b.template(), SelectionPanel.icon(r, pad));
        paint.text(
                g, font, r, 0, HudCardPresentation.name(templates, b.template()), StrategosClient.colour(b.faction()));
        String state = switch (b.state()) {
            case 0 -> HudCardPresentation.tr("strategos.building.foundation");
            case 1 -> HudCardPresentation.tr("strategos.building.building", b.progress() / 10);
            default -> {
                long hp = Math.round(100.0 * b.health() / UnitHud.WHOLE);
                yield HudCardPresentation.tr("strategos.building.hp", hp);
            }
        };
        String stateLine = b.rally() ? HudCardPresentation.tr("strategos.building.rally_set", state) : state;
        paint.text(g, font, r, 1, stateLine, theme.text());
        if (!b.captureShares().isEmpty()) { // CMB-10: each faction's share of the capture points, Gaia's grey (TERR-04)
            HudRect bar = SelectionPanel.captureBar(r, pad);
            g.fill(bar.x(), bar.y(), bar.right(), bar.bottom(), theme.border());
            for (int[] seg : SelectionPanel.captureSegments(bar, b, players())) {
                g.fill(
                        seg[1],
                        bar.y(),
                        seg[1] + seg[2],
                        bar.bottom(),
                        seg[0] == SelectionPanel.GAIA_SLOT
                                ? SelectionPanel.captureColour(theme, seg[0])
                                : StrategosClient.colour(seg[0]));
            }
        }
        if (b.fieldLeft() >= 0) {
            String crop;
            if (b.fieldRipening() > 0) {
                crop = HudCardPresentation.tr("strategos.building.crop_ripening", (b.fieldRipening() + 19) / 20);
            } else if (b.fieldLeft() > 0) {
                crop = HudCardPresentation.tr("strategos.building.crop_left", b.fieldLeft() / 1000);
            } else {
                crop = HudCardPresentation.tr("strategos.building.crop_empty");
            }
            paint.text(g, font, r, 2, crop, theme.dimText());
            return;
        }
        for (int k = 0; k < b.queue().size(); k++) {
            HudRect cell = SelectionPanel.queueCell(r, pad, k);
            g.fill(cell.x(), cell.y(), cell.right(), cell.bottom(), theme.border());
            entryIcon(g, font, templates, b.queue().get(k), cell);
            if (b.batch(k) > 1) { // a batch (PROD-02): its count in the corner
                String n = "×" + b.batch(k);
                g.drawString(
                        font, n, cell.right() - font.width(n), cell.bottom() - font.lineHeight + 1, theme.text(), true);
            }
            if (k == 0) {
                int w = (int) Math.round(cell.width() * Math.min(1000, b.trained()) / 1000.0);
                g.fill(cell.x(), cell.bottom() - 2, cell.x() + w, cell.bottom(), theme.accent());
            }
        }
    }

    /**
     * How many player factions the joined match has: a capture share in a slot past them is Gaia's (TERR-04). Before a
     * join, or with none listed, the shares' own slots are the players' and none is grey.
     */
    private static int players() {
        MatchJoin join = StrategosClient.match();
        return join == null ? Integer.MAX_VALUE : join.factions();
    }

    /** UI-13: the next phase's leaves above the card, met ones green, the rest with their amounts. */
    void phasePanel(GuiGraphics g, Font font, HudRect card, @Nullable PhasePanel p) {
        treeButton = null;
        if (p == null) {
            return;
        }
        int line = font.lineHeight + 2;
        int height = (p.rows().size() + 1) * line + 2 * theme.padding();
        HudRect r = new HudRect(card.x(), card.y() - height - 2, card.width(), height);
        paint.panel(g, r);
        int x = r.x() + theme.padding();
        int y = r.y() + theme.padding();
        String headerKey = p.rows().isEmpty() ? "strategos.building.phase_ready" : "strategos.building.phase_needs";
        String phaseName = HudCardPresentation.tr(p.title(StrategosClient.viewerCiv()));
        g.drawString(font, HudCardPresentation.tr(headerKey, phaseName), x, y, 0xFFFFD040, false);
        String tree = HudCardPresentation.tr("strategos.techtree.button");
        int w = font.width(tree) + 8;
        treeButton = new HudRect(r.right() - w - theme.padding(), r.y() + 2, w, font.lineHeight + 2);
        g.fill(treeButton.x(), treeButton.y(), treeButton.right(), treeButton.bottom(), theme.border());
        g.drawString(font, tree, treeButton.x() + 4, treeButton.y() + 2, theme.text(), false);
        for (PhasePanel.Row row : p.rows()) {
            y += line;
            String text = (row.met() ? "✔ " : "✘ ")
                    + row.label()
                    + (row.need() > 1 ? " " + row.have() + "/" + row.need() : "");
            g.drawString(font, text, x, y, row.met() ? 0xFF80FF80 : 0xFFFF8080, false);
        }
    }

    /** Whether the tree button of the phase panel, if one shows, is at ({@code x}, {@code y}). */
    boolean treeButtonAt(double x, double y) {
        return treeButton != null && treeButton.contains(x, y);
    }

    /** A queue entry's icon: a unit's via {@link HudCardPresentation}, or for a technology (TECH-01) its own item. */
    private void entryIcon(GuiGraphics g, Font font, TemplateSet templates, int entry, HudRect cell) {
        if (!QueueEntry.isTech(entry)) {
            cardPresentation.icon(g, font, templates, entry, cell);
            return;
        }
        TechDef tech = templates.techByIndex(QueueEntry.techIndex(entry));
        paint.item(g, tech == null ? "minecraft:barrier" : tech.icon(), cell);
    }
}
