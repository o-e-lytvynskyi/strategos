package dev.strategos.mod.client.menu;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.Victory;
import dev.strategos.core.sim.ai.AiDisclosure;
import dev.strategos.core.sim.victory.VictoryRules;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.server.content.AiDisclosures;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/** The four pages share one editable draft. Start is available on the first page with the default two-player setup. */
public final class SkirmishScreen extends Screen {
    private enum Page {
        MAP,
        RULES,
        SLOTS,
        PRESETS
    }

    private static final String PREFIX = "strategos.skirmish.";
    private static final String RANDOM_PERSONALITY = "random";
    private static final int TOGGLE_PADDING = 8; // a button's text keeps a few pixels clear on each side
    private static final int DISCLOSURE_COLOR = 0xa0a0a0;
    private final Screen parent;
    private final FullSetupEditor edit = new FullSetupEditor();
    private Page page = Page.MAP;
    private int slot;
    private String presetName = "";
    private String selectedPreset = "";
    private Map<String, FullSetup> presets = Map.of();
    private Component status = Component.empty();
    private Component validation = Component.empty();
    private List<Component> disclosures = List.of();
    private @Nullable DisclosureLayout disclosureLayout;
    private @Nullable Button startButton;
    private @Nullable Button saveButton;
    private boolean valid;

    public SkirmishScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        startButton = null;
        saveButton = null;
        disclosureLayout = null;
        int x = left();
        int w = panelWidth();
        int half = (w - 4) / 2;
        int i = 0;
        for (Page target : Page.values()) {
            int from = w * i / Page.values().length;
            int to = w * (i + 1) / Page.values().length;
            Button tab = button(x + from, 24, to - from - 2, label("page." + key(target)), () -> show(target));
            tab.active = target != page;
            i++;
        }
        switch (page) {
            case MAP -> mapPage(x, w);
            case RULES -> rulesPage(x, w);
            case SLOTS -> slotsPage(x, w, half);
            case PRESETS -> presetsPage(x, w, half);
        }
        startButton = button(
                x,
                height - 25,
                w / 3 - 2,
                label("start"),
                () -> StrategosClient.arena().launchFull(Minecraft.getInstance(), this, edit.build()));
        int third = w / 3;
        button(
                x + third,
                height - 25,
                third - 2,
                Component.translatable("strategos.replay.title"),
                () -> Minecraft.getInstance().setScreen(new ReplayBrowserScreen(this)));
        button(x + 2 * third, height - 25, w - 2 * third, CommonComponents.GUI_CANCEL, this::onClose);
        validateDraft();
    }

    /** An authored map's name: the lang key {@code strategos.map.<path>} when there is one, else its id. */
    private static Component authoredName(String map) {
        if (map.equals(FullSetupEditor.CUSTOM)) {
            return label("map_custom");
        }
        String key = "strategos.map." + map.substring(map.indexOf(':') + 1);
        return Language.getInstance().has(key) ? Component.translatable(key) : Component.literal(map);
    }

    private void mapPage(int x, int w) {
        cycle(
                x,
                row(0),
                w,
                "map",
                List.of(FullSetup.MapKind.values()),
                edit.mapKind,
                kind -> label("map_kind." + kind.id()),
                kind -> {
                    edit.mapKind = kind;
                    rebuildWidgets();
                });
        if (edit.mapKind == FullSetup.MapKind.AUTHORED) {
            boolean custom = edit.custom();
            int half = (w - 4) / 2;
            cycle(
                    x,
                    row(1),
                    custom ? half : w,
                    "map_id",
                    edit.authoredChoices(),
                    edit.authoredChoice(),
                    SkirmishScreen::authoredName,
                    value -> {
                        edit.chooseAuthored(value);
                        rebuildWidgets();
                    });
            if (custom) {
                EditBox box = new EditBox(font, x + half + 4, row(1), w - half - 4, 20, label("map_custom"));
                box.setMaxLength(128);
                box.setValue(edit.customId());
                box.setResponder(value -> {
                    edit.typeCustom(value);
                    status = Component.empty();
                    validateDraft();
                });
                addRenderableWidget(box);
            }
        } else {
            cycle(
                    x,
                    row(1),
                    w,
                    "size",
                    List.of(256, 384, 512),
                    edit.size,
                    size -> Component.translatable(PREFIX + "dimensions", size, size),
                    value -> edit.size = value);
        }
        field(x, row(2), w, "seed", 20, edit.seed, value -> edit.seed = value);
        boolean sixthRowFits = row(5) + 20 <= height - 41;
        if (sixthRowFits) {
            cycle(x, row(3), w, "players", List.of(2, 4), edit.players(), SkirmishScreen::number, value -> {
                edit.setPlayers(value);
                slot = Math.min(slot, value - 1);
                rebuildWidgets();
            });
        } else {
            int playersW = 72; // "Players: 4" fits; the four toggles share the rest (53 pixels at the widest panel)
            int toggleW = (w - playersW - 16) / 4;
            cycle(x, row(3), playersW, "players", List.of(2, 4), edit.players(), SkirmishScreen::number, value -> {
                edit.setPlayers(value);
                slot = Math.min(slot, value - 1);
                rebuildWidgets();
            });
            addVictoryToggles(x + playersW + 4, row(3), toggleW, true);
        }
        cycle(
                x,
                row(4),
                w,
                "victory",
                List.of(Victory.CONQUEST, Victory.CIVIC_CENTRE, Victory.NONE),
                edit.baseVictory(),
                value -> label("victory." + value.id()),
                edit::setBaseVictory);
        if (sixthRowFits) {
            addVictoryToggles(x, row(5), (w - 12) / 4, false);
        }
    }

    /**
     * The four victory toggles in a row, each {@code each} wide with 4 pixels between them. A {@code compact} row (a short
     * screen, where each is under 60 pixels) shows only the label, green when on and grey when off, as "Regicide: OFF"
     * would be cut.
     */
    private void addVictoryToggles(int x, int y, int each, boolean shortScreen) {
        boolean compact = shortScreen || !fullToggleFits(each, widestToggleText());
        toggle(x, y, each, compact, "wonder", edit.wonder(), label("victory.wonder.tooltip"), edit::setWonder);
        toggle(
                x + each + 4,
                y,
                each,
                compact,
                "regicide",
                edit.regicide(),
                label("victory.regicide.tooltip"),
                edit::setRegicide);
        toggle(x + 2 * each + 8, y, each, compact, "relics", edit.relics(), relicsTooltip(), edit::setRelics);
        toggle(x + 3 * each + 12, y, each, compact, "sites", edit.sites(), sitesTooltip(), edit::setSites);
    }

    /** Pixels the widest full toggle label ("Regicide: OFF") needs, in the current font and language. */
    private int widestToggleText() {
        int widest = 0;
        for (String key : List.of("wonder", "regicide", "relics", "sites")) {
            Component name = label("victory." + key);
            for (Component state : List.of(CommonComponents.OPTION_ON, CommonComponents.OPTION_OFF)) {
                widest = Math.max(widest, font.width(CommonComponents.optionNameValue(name, state)));
            }
        }
        return widest;
    }

    /** Whether a toggle {@code each} pixels wide holds a label {@code textWidth} wide with its button padding. */
    static boolean fullToggleFits(int each, int textWidth) {
        return each >= textWidth + TOGGLE_PADDING;
    }

    private void toggle(
            int x,
            int y,
            int each,
            boolean compact,
            String key,
            boolean initial,
            Component tooltip,
            Consumer<Boolean> set) {
        Component name = label("victory." + key);
        CycleButton.Builder<Boolean> builder = compact
                ? CycleButton.booleanBuilder(
                                name.copy().withStyle(ChatFormatting.GREEN),
                                name.copy().withStyle(ChatFormatting.GRAY))
                        .displayOnlyValue()
                        .withInitialValue(initial)
                : CycleButton.onOffBuilder(initial);
        addRenderableWidget(
                builder.withTooltip(value -> Tooltip.create(tooltip)).create(x, y, each, 20, name, (button, value) -> {
                    set.accept(value);
                    validateDraft();
                }));
    }

    private void rulesPage(int x, int w) {
        cycle(
                x,
                row(0),
                w,
                "resources",
                List.of(SkirmishSetup.StartResources.values()),
                edit.resources,
                value -> label("resources." + key(value)),
                value -> edit.resources = value);
        addRenderableWidget(new PopulationSlider(x, row(1), w));
        cycle(
                x,
                row(2),
                w,
                "visibility",
                List.of(SkirmishSetup.Visibility.values()),
                edit.visibility,
                value -> label("visibility." + key(value)),
                value -> edit.visibility = value);
        boolean sixthRowFits = row(5) + 20 <= height - 41;
        // a short screen puts day and night and the commander hero side by side, so the diplomacy option always shows
        int each = sixthRowFits ? w : (w - 4) / 2;
        addRenderableWidget(CycleButton.onOffBuilder(edit.dayNight)
                .withTooltip(value -> Tooltip.create(label("daynight.tooltip")))
                .create(
                        x,
                        row(3),
                        each,
                        20,
                        label(sixthRowFits ? "daynight" : "daynight.short"),
                        (button, value) -> edit.dayNight = value));
        addRenderableWidget(CycleButton.onOffBuilder(edit.commanderHero)
                .withTooltip(value -> Tooltip.create(label("commander_hero.tooltip")))
                .create(
                        sixthRowFits ? x : x + each + 4,
                        sixthRowFits ? row(4) : row(3),
                        each,
                        20,
                        label(sixthRowFits ? "commander_hero" : "commander_hero.short"),
                        (button, value) -> edit.commanderHero = value));
        // the diplomacy and shared-vision options share a row side by side unless a seventh row fits
        boolean seventhRowFits = sixthRowFits && row(6) + 20 <= height - 41;
        int optionRow = sixthRowFits ? 5 : 4;
        int optionWidth = seventhRowFits ? w : (w - 4) / 2;
        String suffix = seventhRowFits ? "" : ".short";
        cycle(
                x,
                row(optionRow),
                optionWidth,
                "diplomacy" + (seventhRowFits ? "" : ".short"),
                List.of(false, true),
                edit.openDiplomacy,
                open -> label("diplomacy." + (open ? "open" : "locked") + suffix),
                value -> edit.openDiplomacy = value);
        cycle(
                seventhRowFits ? x : x + optionWidth + 4,
                row(seventhRowFits ? 6 : optionRow),
                optionWidth,
                "sharedvision" + (seventhRowFits ? "" : ".short"),
                List.of(false, true),
                edit.techVision,
                tech -> label("sharedvision." + (tech ? "technology" : "start") + suffix),
                value -> edit.techVision = value);
    }

    private void slotsPage(int x, int w, int half) {
        List<Integer> slots = IntStream.range(0, edit.players()).boxed().toList();
        cycle(
                x,
                row(0),
                half,
                "slot",
                slots,
                slot,
                value -> value == 0 ? label("civ.you") : Component.translatable(PREFIX + "computer_slot", value),
                value -> {
                    slot = value;
                    rebuildWidgets();
                });
        cycle(
                x + half + 4,
                row(0),
                half,
                "team",
                slots,
                edit.team(slot),
                value -> number(value + 1),
                value -> edit.setTeam(slot, value));
        List<CivId> civs = new ArrayList<>(
                StrategosClient.templates().civs().stream().map(CivDef::id).toList());
        CivId selected = edit.civ(slot);
        if (!civs.contains(selected)) {
            civs.add(selected);
        }
        cycle(x, row(1), w, "civilisation", civs, selected, SkirmishScreen::civName, value -> edit.setCiv(slot, value));
        if (slot > 0) {
            updateDisclosures(edit.ai(slot).level());
            addRenderableWidget(CycleButton.<SkirmishSetup.Level>builder(value -> label("level." + key(value)))
                    .withValues(SkirmishSetup.Level.values())
                    .withInitialValue(edit.ai(slot).level())
                    .withTooltip(value -> Tooltip.create(label("level." + key(value) + ".handicaps")))
                    .create(x, row(2), w, 20, label("level"), (button, value) -> {
                        edit.setAi(
                                slot,
                                new FullSetup.AiChoice(value, edit.ai(slot).personalityId()));
                        updateDisclosures(value);
                    }));
            List<String> choices = new ArrayList<>();
            choices.add(RANDOM_PERSONALITY);
            choices.addAll(FullSetup.personalityIds());
            var personalityButton = cycle(
                    x,
                    row(3),
                    w,
                    "personality",
                    choices,
                    edit.ai(slot).personalityId().orElse(RANDOM_PERSONALITY),
                    value -> label("personality." + value),
                    value -> edit.setAi(
                            slot,
                            new FullSetup.AiChoice(
                                    edit.ai(slot).level(),
                                    value.equals(RANDOM_PERSONALITY) ? Optional.empty() : Optional.of(value))));
            personalityButton.setTooltip(Tooltip.create(label("personality.tooltip")));
        }
    }

    private void presetsPage(int x, int w, int half) {
        if (!presets.isEmpty()) {
            cycle(
                    x,
                    row(0),
                    w,
                    "preset",
                    List.copyOf(presets.keySet()),
                    selectedPreset,
                    Component::literal,
                    value -> selectedPreset = value);
        }
        field(x, row(1), w, "preset_name", 64, presetName, value -> presetName = value);
        button(x, row(2), half, label("load_preset"), this::loadPreset).active = !presets.isEmpty();
        saveButton = button(x + half + 4, row(2), half, label("save_preset"), this::savePreset);
    }

    private void show(Page target) {
        status = Component.empty();
        page = target;
        if (target == Page.PRESETS) {
            refreshPresets();
        }
        rebuildWidgets();
    }

    private static Path presetDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/strategos/setup-presets");
    }

    private static UUID profile() {
        return Minecraft.getInstance().getUser().getProfileId();
    }

    private void refreshPresets() {
        try {
            presets = edit.presets(presetDirectory(), profile());
            if (!presets.containsKey(selectedPreset)) {
                selectedPreset = presets.keySet().stream().findFirst().orElse("");
            }
        } catch (IOException | IllegalArgumentException ex) {
            presets = Map.of();
            selectedPreset = "";
            status = label("preset_read_failed");
        }
    }

    private void savePreset() {
        try {
            edit.savePreset(presetDirectory(), profile(), presetName);
            selectedPreset = presetName;
            status = label("preset_saved");
            refreshPresets();
        } catch (IOException | IllegalArgumentException ex) {
            status = label("preset_save_failed");
        }
        rebuildWidgets();
    }

    private void loadPreset() {
        FullSetup selected = presets.get(selectedPreset);
        if (selected != null) {
            edit.load(selected);
            slot = 0;
            presetName = selectedPreset;
            status = label("preset_loaded");
            page = Page.MAP;
            rebuildWidgets();
        }
    }

    private void validateDraft() {
        valid = false;
        try {
            edit.build();
            valid = IntStream.range(0, edit.players())
                    .allMatch(i -> StrategosClient.templates().civ(edit.civ(i)) != null);
            validation = valid ? Component.empty() : label("invalid_civ");
        } catch (IllegalArgumentException ex) {
            validation = label(edit.validSeed() ? "invalid_map" : "invalid_seed");
        }
        boolean missingOpponent = !edit.victory.equals(Victory.NONE) && !hasDistinctTeams();
        if (valid && missingOpponent) {
            validation = label("invalid_teams");
        }
        if (startButton != null) {
            startButton.active = valid && !missingOpponent;
        }
        if (saveButton != null) {
            saveButton.active = valid && !presetName.isBlank();
        }
    }

    private boolean hasDistinctTeams() {
        int first = edit.team(0);
        return IntStream.range(1, edit.players()).anyMatch(i -> edit.team(i) != first);
    }

    private void field(int x, int y, int w, String key, int limit, String text, Consumer<String> changed) {
        int indent = Math.min(70, w / 3);
        EditBox box = new EditBox(font, x + indent, y, w - indent, 20, label(key));
        box.setMaxLength(limit);
        box.setValue(text);
        box.setResponder(value -> {
            changed.accept(value);
            status = Component.empty();
            validateDraft();
        });
        addRenderableWidget(box);
    }

    private <T> CycleButton<T> cycle(
            int x,
            int y,
            int w,
            String name,
            List<T> values,
            T initial,
            Function<T, Component> display,
            Consumer<T> changed) {
        return addRenderableWidget(CycleButton.builder(display)
                .withValues(values)
                .withInitialValue(initial)
                .create(x, y, w, 20, label(name), (button, value) -> {
                    changed.accept(value);
                    validateDraft();
                }));
    }

    private Button button(int x, int y, int w, Component text, Runnable action) {
        return addRenderableWidget(
                Button.builder(text, button -> action.run()).bounds(x, y, w, 20).build());
    }

    private int panelWidth() {
        return Math.min(300, width - 16);
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private int row(int index) {
        return 48 + index * Math.clamp((height - 90) / 4, 20, 25);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 9, 0xffffff);
        if (page == Page.MAP) {
            graphics.drawString(font, label("seed"), left(), row(2) + 6, 0xffffff);
        } else if (page == Page.PRESETS) {
            graphics.drawString(font, label("preset_name"), left(), row(1) + 6, 0xffffff);
            if (presets.isEmpty()) {
                graphics.drawCenteredString(font, label("no_presets"), width / 2, row(0) + 6, 0xffffff);
            }
        }
        DisclosureLayout layout = disclosureLayout;
        if (layout != null) {
            renderDisclosures(graphics, layout);
        }
        boolean hasValidation = !validation.getString().isEmpty();
        graphics.drawCenteredString(
                font, hasValidation ? validation : status, width / 2, height - 39, hasValidation ? 0xff7777 : 0xffffff);
    }

    private void updateDisclosures(SkirmishSetup.Level level) {
        disclosures = disclosureLines(level);
        int widest = disclosures.stream().mapToInt(font::width).max().orElse(0);
        int blockHeight = disclosures.size() * (font.lineHeight + 2) - 1;
        disclosureLayout =
                DisclosureLayout.fit(left(), panelWidth(), row(3) + 24, height - 42, widest + 1, blockHeight);
    }

    private void renderDisclosures(GuiGraphics graphics, DisclosureLayout layout) {
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(layout.x(), layout.y(), 0);
        pose.scale(layout.scale(), layout.scale(), 1);
        int lineStep = font.lineHeight + 2;
        for (int i = 0; i < disclosures.size(); i++) {
            graphics.drawString(font, disclosures.get(i), 0, i * lineStep, DISCLOSURE_COLOR);
        }
        pose.popPose();
    }

    record DisclosureLayout(int x, int y, float scale) {
        static DisclosureLayout fit(int left, int panelWidth, int belowY, int bottom, int width, int height) {
            int safeWidth = Math.max(1, width);
            int safeHeight = Math.max(1, height);
            int top = belowY;
            int available = bottom - top;
            if (available <= 0) {
                top = Math.max(0, belowY - 2);
                available = Math.max(1, (bottom + 15) - top);
            }
            float scale = Math.min(1, Math.min((float) panelWidth / safeWidth, (float) available / safeHeight));
            return new DisclosureLayout(left, top, scale);
        }
    }

    /** What the chosen level is denied or given, one line each (AI-15): {@link AiDisclosures}'s records, as text. */
    static List<Component> disclosureLines(SkirmishSetup.Level level) {
        List<Component> lines = new ArrayList<>();
        for (AiDisclosure.Entry e : AiDisclosures.of(level)) {
            switch (e.kind()) {
                case HANDICAP -> lines.add(Component.translatable("strategos.skirmish.disclosure.handicap", what(e)));
                case BONUS -> lines.add(Component.translatable("strategos.skirmish.disclosure.bonus", what(e)));
                case FOG -> lines.add(Component.translatable("strategos.skirmish.disclosure.fog"));
                case PERSONALITY ->
                    lines.add(Component.translatable("strategos.skirmish.disclosure.personality", e.what()));
            }
        }
        if (lines.isEmpty()) {
            lines.add(Component.translatable("strategos.skirmish.disclosure.none"));
        }
        return lines;
    }

    private static Component what(AiDisclosure.Entry e) {
        return Component.translatable("strategos.skirmish.disclosure.what." + e.what(), trimmed(e.value()));
    }

    private static String trimmed(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1_000_000
                ? Long.toString((long) value)
                : Double.toString(value);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    /** The relics tooltip with the count and the hold the rules file gives (the shipped defaults: the screen has no match yet). */
    private static Component relicsTooltip() {
        VictoryRules rules = VictoryRules.DEFAULTS;
        long minutes = Math.max(1, Math.round(rules.relicHoldTicks() / (20.0 * 60)));
        return Component.translatable(PREFIX + "victory.relics.tooltip", rules.relicCount(), minutes);
    }

    /** The sites tooltip with the hold the rules file gives (the shipped defaults: the screen has no match yet). */
    private static Component sitesTooltip() {
        VictoryRules rules = VictoryRules.DEFAULTS;
        long minutes = Math.max(1, Math.round(rules.siteHoldTicks() / (20.0 * 60)));
        return Component.translatable(PREFIX + "victory.sites.tooltip", minutes);
    }

    private static Component label(String name) {
        return Component.translatable(PREFIX + name);
    }

    private static Component number(int value) {
        return Component.literal(Integer.toString(value));
    }

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static Component civName(CivId id) {
        CivDef civ = StrategosClient.templates().civ(id);
        return civ == null ? Component.literal(id.value()) : Component.translatable(civ.name());
    }

    /** D-01's 50–200 population slider in steps of ten. */
    private final class PopulationSlider extends AbstractSliderButton {
        PopulationSlider(int x, int y, int w) {
            super(
                    x,
                    y,
                    w,
                    20,
                    Component.empty(),
                    (double) (edit.population - SkirmishSetup.MIN_POPULATION)
                            / (SkirmishSetup.MAX_POPULATION - SkirmishSetup.MIN_POPULATION));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable(PREFIX + "population", edit.population));
        }

        @Override
        protected void applyValue() {
            int span = SkirmishSetup.MAX_POPULATION - SkirmishSetup.MIN_POPULATION;
            int raw = SkirmishSetup.MIN_POPULATION + (int) Math.round(value * span);
            edit.population =
                    Mth.clamp(Math.round(raw / 10.0f) * 10, SkirmishSetup.MIN_POPULATION, SkirmishSetup.MAX_POPULATION);
        }
    }
}
