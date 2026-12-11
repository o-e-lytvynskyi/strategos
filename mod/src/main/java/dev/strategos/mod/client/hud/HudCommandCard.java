package dev.strategos.mod.client.hud;

import dev.strategos.core.client.hud.BarterCard;
import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.hud.PhasePanel;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import org.jspecify.annotations.Nullable;

/** The command card's drawing: a cell per button. Split out of {@link RtsHud} in M11 T2. Client thread only. */
final class HudCommandCard {
    private final HudPaint paint;
    private final HudTheme theme;
    private final HudCardPresentation cardPresentation;
    private final HudBuildingCard buildingCard;

    HudCommandCard(HudPaint paint, HudCardPresentation cardPresentation, HudBuildingCard buildingCard) {
        this.paint = paint;
        this.theme = paint.theme;
        this.cardPresentation = cardPresentation;
        this.buildingCard = buildingCard;
    }

    /** The card {@code c} (with buttons): dimmed where the stock does not cover a button, {@code hovered} lit. */
    void draw(
            GuiGraphics g,
            CommandCard c,
            CommandCard.@Nullable Button hovered,
            @Nullable PhasePanel phasePanel,
            RtsMode mode) {
        Font font = Minecraft.getInstance().font;
        TemplateSet templates = StrategosClient.templates();
        HudRect r = RtsHud.layout().commandCard();
        int pad = theme.padding();
        paint.panel(g, r);
        buildingCard.phasePanel(g, font, r, phasePanel);
        for (CommandCard.Button b : c.buttons()) {
            HudRect cell = CommandCard.cell(r, pad, b.slot());
            g.fill(
                    cell.x(),
                    cell.y(),
                    cell.right(),
                    cell.bottom(),
                    b.equals(hovered) ? theme.accent() & 0x60FFFFFF : 0x40FFFFFF);
            switch (b.kind()) {
                case TRAIN, BUILD -> cardPresentation.icon(g, font, templates, b.template(), cell);
                case RESEED -> paint.item(g, "minecraft:wheat_seeds", cell);
                case BUILD_PAGE -> paint.item(g, "minecraft:bricks", cell);
                case BACK -> paint.item(g, "minecraft:arrow", cell);
                case MORE -> paint.item(g, "minecraft:spectral_arrow", cell);
                case STOP -> paint.item(g, "minecraft:barrier", cell);
                case AUTO_RESEED -> {
                    paint.item(g, "minecraft:hay_block", cell);
                    if (!b.on()) { // off: dimmed
                        g.fill(cell.x(), cell.y(), cell.right(), cell.bottom(), 0x80202020);
                    }
                }
                case STANCE -> {
                    paint.item(g, HudCardPresentation.stanceItem(b.stance()), cell);
                    if (b.on()) { // the whole selection holds it: framed
                        int edge = theme.accent();
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), edge);
                    }
                }
                case CANCEL_BUILDING, CANCEL_NEXT -> paint.item(g, "minecraft:barrier", cell);
                case AUTO_RESEED_ENABLE -> paint.item(g, "minecraft:wheat_seeds", cell);
                case AUTO_RESEED_DISABLE -> paint.item(g, "minecraft:barrier", cell);
                case RING_BELL -> paint.item(g, "minecraft:bell", cell);
                case ALL_CLEAR -> paint.item(g, "minecraft:lime_banner", cell);
                case DEMOLISH -> {
                    paint.item(g, "minecraft:tnt", cell);
                    if (b.on()) { // asked: one more click demolishes
                        g.fill(cell.x(), cell.y(), cell.right(), cell.bottom(), 0x60FF0000);
                    }
                }
                case ABILITY -> {
                    cardPresentation.abilityIcon(g, font, templates, b.template(), cell);
                    if (b.template() == mode.abilityArmed()) { // waiting for its target: framed
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), theme.accent());
                    }
                    if (b.cooldown() > 0) { // the sweep: what is left of the rest darkens the cell from the top
                        int total = Math.max(
                                1, templates.abilities().get(b.template()).cooldown());
                        int h = (int) Math.ceil(cell.height() * Math.min(1.0, (double) b.cooldown() / total));
                        g.fill(cell.x(), cell.y(), cell.right(), cell.y() + h, 0xA0101010);
                        String left = String.valueOf((b.cooldown() + 19) / 20);
                        g.drawString(
                                font,
                                left,
                                cell.x() + (cell.width() - font.width(left)) / 2,
                                cell.y() + (cell.height() - font.lineHeight) / 2 + 1,
                                theme.text(),
                                true);
                    }
                }
                case FORMATION -> {
                    String icon = switch (FormationShape.ofCode(b.template())) {
                        case BOX -> "minecraft:white_banner";
                        case LINE -> "minecraft:lead";
                        case STAGGERED -> "minecraft:ladder";
                        case FLANK -> "minecraft:crossbow";
                    };
                    paint.item(g, icon, cell);
                    if (b.template() == mode.formationArmed()) { // waiting for its ground click: framed
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), theme.accent());
                    }
                }
                case PATROL, GUARD -> {
                    boolean patrol = b.kind() == CommandCard.Kind.PATROL;
                    paint.item(g, patrol ? "minecraft:compass" : "minecraft:shield", cell);
                    if (patrol ? mode.standing().patrolArmed() : mode.standing().guardArmed()) { // waiting for clicks
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), theme.accent());
                    }
                }
                case ATTACK_GROUND -> {
                    paint.item(g, "minecraft:cobblestone", cell);
                    if (mode.attackGroundArmed()) { // waiting for its click: framed
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), theme.accent());
                    }
                }
                case PICK_UP -> paint.item(g, "minecraft:gilded_blackstone", cell);
                case UNLOAD -> paint.item(g, "minecraft:oak_chest_boat", cell);
                case BARTER_SELL, BARTER_BUY -> {
                    List<String> resources = StrategosClient.resources();
                    String resource = b.template() < resources.size() ? resources.get(b.template()) : "?";
                    String item = BarterCard.icon(resource);
                    if (item != null) {
                        paint.item(g, item, cell);
                    } else {
                        String letter = resource.substring(0, 1);
                        g.drawString(
                                font,
                                letter,
                                cell.x() + (cell.width() - font.width(letter)) / 2,
                                cell.y() + (cell.height() - font.lineHeight) / 2 + 1,
                                theme.text(),
                                false);
                    }
                    if (b.kind() == CommandCard.Kind.BARTER_SELL && b.on()) { // the resource picked to sell: framed
                        g.renderOutline(cell.x(), cell.y(), cell.width(), cell.height(), theme.accent());
                    }
                }
                case RESEARCH -> {
                    TechDef tech = templates.techByIndex(b.template());
                    paint.item(g, tech == null || tech.icon().isBlank() ? "minecraft:book" : tech.icon(), cell);
                    if (!b.affordable()) { // unmet or queued: dimmed
                        g.fill(cell.x(), cell.y(), cell.right(), cell.bottom(), 0x80202020);
                    }
                }
            }
            g.drawString(
                    font,
                    String.valueOf(CommandCard.hotkey(b.slot())),
                    cell.x() + 1,
                    cell.y() + 1,
                    theme.dimText(),
                    true); // its key, with Alt (UI-08)
            if (!b.affordable()) {
                g.fill(cell.x(), cell.y(), cell.right(), cell.bottom(), 0x90400000);
            }
        }
    }
}
