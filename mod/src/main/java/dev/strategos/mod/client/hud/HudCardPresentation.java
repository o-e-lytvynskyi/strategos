package dev.strategos.mod.client.hud;

import dev.strategos.core.client.hud.BarterCard;
import dev.strategos.core.client.hud.CardBreakdown;
import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.content.AbilityDef;
import dev.strategos.core.content.MarketRules;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TechEffect;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.shared.Stance;
import dev.strategos.mod.client.StrategosClient;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Card labels, icons and cursor coordinates shared by the HUD's drawing paths. */
final class HudCardPresentation {
    private final HudTheme theme = HudTheme.DEFAULT;
    private final HudPaint paint;

    HudCardPresentation(HudPaint paint) {
        this.paint = paint;
    }

    /** A translated UI string from {@code key} and optional format arguments. */
    static String tr(String key, Object... args) {
        return args.length == 0
                ? Component.translatable(key).getString()
                : Component.translatable(key, args).getString();
    }

    /** A template's name, its translation key in the language files. */
    static String name(TemplateSet templates, int index) {
        return templates.has(index) ? tr(templates.byIndex(index).name()) : "?";
    }

    /** What the hovered card button does, and what it costs. */
    String describe(CommandCard.Button b, TemplateSet templates) {
        return describe(b, templates, StrategosClient.resources());
    }

    static String describe(CommandCard.Button b, TemplateSet templates, List<String> resources) {
        String what = switch (b.kind()) {
            case TRAIN -> tr("strategos.card.train", name(templates, b.template()));
            case BUILD -> tr("strategos.card.build", name(templates, b.template()));
            case RESEED -> tr("strategos.card.reseed");
            case BUILD_PAGE -> tr("strategos.card.build_page");
            case BACK -> tr("strategos.card.back");
            case MORE -> tr("strategos.card.more_buildings");
            case STOP -> tr("strategos.card.stop");
            case AUTO_RESEED -> tr(b.on() ? "strategos.card.auto_reseed.on" : "strategos.card.auto_reseed.off");
            case CANCEL_BUILDING -> tr("strategos.card.cancel_building");
            case STANCE -> stanceLabel(b);
            case RING_BELL -> tr("strategos.card.ring_bell");
            case ALL_CLEAR -> tr("strategos.card.all_clear");
            case DEMOLISH -> tr(b.on() ? "strategos.card.demolish.confirm" : "strategos.card.demolish");
            case RESEARCH -> research(templates, b.template());
            case ABILITY -> ability(templates, b.template());
            case PATROL -> tr("strategos.card.patrol");
            case GUARD -> tr("strategos.card.guard");
            case FORMATION ->
                tr("strategos.card.formation."
                        + FormationShape.ofCode(b.template()).id());
            case CANCEL_NEXT -> tr("strategos.card.cancel_next");
            case AUTO_RESEED_ENABLE -> tr("strategos.card.auto_reseed.enable");
            case AUTO_RESEED_DISABLE -> tr("strategos.card.auto_reseed.disable");
            case ATTACK_GROUND -> tr("strategos.card.attack_ground");
            case PICK_UP -> tr("strategos.card.pick_up");
            case UNLOAD -> tr("strategos.card.unload");
            case BARTER_SELL, BARTER_BUY -> {
                MarketRules market = MarketRules.of(templates);
                yield BarterCard.describe(
                        b,
                        resources,
                        StrategosClient.model().faction(),
                        market == null ? 100 : market.fee());
            }
        };
        StringBuilder text = new StringBuilder(what);
        for (int k = 0; k < b.cost().size(); k++) {
            if (b.cost().get(k) > 0) {
                text.append(" · ")
                        .append(b.cost().get(k) / 1000)
                        .append(' ')
                        .append(k < resources.size() ? resources.get(k) : "?");
            }
        }
        if (b.kind() == CommandCard.Kind.TRAIN || b.kind() == CommandCard.Kind.BUILD) {
            for (CardBreakdown.Line line : CardBreakdown.of(templates, b.template())) {
                text.append(" · ").append(line.label()).append(' ').append(plain(line.value()));
            }
        }
        TechDef tech = b.kind() == CommandCard.Kind.RESEARCH ? templates.techByIndex(b.template()) : null;
        if (tech != null) { // UI-13: the time, then what it changes
            text.append(" · ").append(plain(tech.time())).append(" s");
            for (var effect : tech.effects()) {
                text.append(" · ").append(techEffect(effect).getString());
            }
        }
        String reason = b.reason();
        if (reason != null) {
            text.append(" — ").append(reason);
        }
        return text.toString();
    }

    /** A translated effect description shared by the research tooltips. */
    static Component techEffect(TechEffect effect) {
        Component op = Component.translatable(
                switch (effect.op()) {
                    case REPLACE -> "strategos.tech.effect.op.replace";
                    case MUL -> "strategos.tech.effect.op.mul";
                    case ADD -> "strategos.tech.effect.op.add";
                    case TOKENS -> "strategos.tech.effect.op.tokens";
                });
        String value = CommandCard.effectValue(effect);
        return effect.filter().isBlank()
                ? Component.translatable("strategos.tech.effect", effect.path(), op, value)
                : Component.translatable("strategos.tech.effect.filtered", effect.path(), op, value, effect.filter());
    }

    /** An ability button's tooltip: its name, what it does, how long it rests (UNIT-10). */
    private static String ability(TemplateSet templates, int index) {
        if (index < 0 || index >= templates.abilities().size()) {
            return "?";
        }
        AbilityDef def = templates.abilities().get(index);
        String text = tr(def.nameKey());
        String about = tr(def.descriptionKey());
        if (!about.equals(def.descriptionKey())) {
            text += " · " + about;
        }
        return def.cooldown() > 0 ? tr("strategos.card.ability.rests", text, plain(def.cooldown() / 20.0)) : text;
    }

    private static String research(TemplateSet templates, int techIndex) {
        TechDef tech = templates.techByIndex(techIndex);
        return tr("strategos.card.research", tech == null ? "?" : tr(tech.name()));
    }

    /** A stance button's tooltip: its translated name, and that the selection holds it. */
    private static String stanceLabel(CommandCard.Button b) {
        Stance stance = b.stance();
        String name = stance == null ? "?" : tr(CommandCard.stanceKey(stance));
        return b.on() ? tr("strategos.card.stance.current", name) : name;
    }

    /** The item a stance button is drawn with. */
    static String stanceItem(@Nullable Stance stance) {
        return switch (stance == null ? Stance.AGGRESSIVE : stance) {
            case VIOLENT -> "minecraft:iron_axe";
            case AGGRESSIVE -> "minecraft:iron_sword";
            case DEFENSIVE -> "minecraft:shield";
            case STAND_GROUND -> "minecraft:iron_boots";
            case PASSIVE -> "minecraft:white_banner";
        };
    }

    /** A number as a player reads it: a whole one bare, else to one decimal. */
    static String plain(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** An ability button's icon: its item, or the first letter of its name. */
    void abilityIcon(GuiGraphics g, Font font, TemplateSet templates, int index, HudRect cell) {
        AbilityDef def = templates.abilities().get(index);
        if (!def.icon().isEmpty()) {
            paint.item(g, def.icon(), cell);
            return;
        }
        String letter = Component.translatable(def.nameKey()).getString().substring(0, 1);
        g.drawString(
                font,
                letter,
                cell.x() + (cell.width() - font.width(letter)) / 2,
                cell.y() + (cell.height() - font.lineHeight) / 2 + 1,
                theme.text(),
                false);
    }

    void icon(GuiGraphics g, Font font, TemplateSet templates, int template, HudRect cell) {
        String id = CommandCard.icon(templates, template);
        if (id != null) {
            paint.item(g, id, cell);
        } else {
            String letter = name(templates, template).substring(0, 1);
            g.drawString(
                    font,
                    letter,
                    cell.x() + (cell.width() - font.width(letter)) / 2,
                    cell.y() + (cell.height() - font.lineHeight) / 2 + 1,
                    theme.text(),
                    false);
        }
    }

    /** The cursor in GUI pixels, as Minecraft turns window points into a screen's mouse position. */
    static double[] cursorGui(Minecraft mc) {
        return new double[] {
            mc.mouseHandler.xpos()
                    * mc.getWindow().getGuiScaledWidth()
                    / mc.getWindow().getScreenWidth(),
            mc.mouseHandler.ypos()
                    * mc.getWindow().getGuiScaledHeight()
                    / mc.getWindow().getScreenHeight()
        };
    }

    static DepositState.@Nullable Entry deposit(@Nullable Integer node) {
        if (node == null) {
            return null;
        }
        for (DepositState.Entry e : StrategosClient.model().deposits()) {
            if (e.node() == node) {
                return e;
            }
        }
        return null;
    }

    static BuildingState.@Nullable Entry entry(@Nullable Integer handle) {
        if (handle == null) {
            return null;
        }
        for (BuildingState.Entry e : StrategosClient.model().buildings()) {
            if (e.handle() == handle) {
                return e;
            }
        }
        return null;
    }
}
