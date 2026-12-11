package dev.strategos.mod.client.menu;

import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.server.match.MatchLobby;
import dev.strategos.mod.server.net.LobbyAction;
import dev.strategos.mod.server.net.LobbyConfiguration;
import dev.strategos.mod.server.net.LobbyReply;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import org.jspecify.annotations.Nullable;

/** Canonical private lobby view with bounded intents; it never assigns occupants or acknowledges settings locally. */
public final class MultiplayerLobbyScreen extends Screen {
    private static final ResourceLocation ROMAN_BADGE =
            ResourceLocation.fromNamespaceAndPath("strategos", "textures/gui/roman_badge.png");

    private final @Nullable Screen parent;
    private @Nullable LobbyScreenModel shown;
    private @Nullable LobbyReply error;
    private boolean waiting;
    private boolean compact;
    private int left;
    private int top;
    private int panelWidth;
    private int tableLeft;
    private int rowsY;
    private int footerY;
    private int statusY;
    private int[] columns = {76, 54, 48, 42, 60, 48, 50};
    private List<LobbyScreenModel.Row> rows = List.of();

    public MultiplayerLobbyScreen(@Nullable Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String key) {
        return Component.translatable("strategos.lobby." + key);
    }

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    @Override
    protected void init() {
        shown = ClientLobby.session().model();
        error = ClientLobby.session().error();
        waiting = ClientLobby.session().waiting();
        panelWidth = Math.min(560, width - 20);
        left = (width - panelWidth) / 2;
        compact = panelWidth < 426;
        columns = compact ? new int[] {54, 46, 40, 36, 42, 44} : new int[] {76, 54, 48, 42, 60, 48, 50};
        LobbyScreenModel model = shown;
        rows = model == null ? List.of() : model.rows();
        int contentHeight = model == null ? 170 : 132 + 22 * rows.size();
        top = Math.max(4, (height - contentHeight) / 2);
        int tableWidth = IntStream.of(columns).sum() + 4 * (columns.length - 1);
        tableLeft = left + (panelWidth - tableWidth) / 2;
        rowsY = top + 48;
        if (model == null) {
            entry();
            return;
        }
        for (int i = 0; i < rows.size(); i++) row(model, rows.get(i), rowsY + 22 * i);
        int settingsY = rowsY + 22 * rows.size() + 2;
        settings(model, settingsY);
        footerY = settingsY + 24;
        statusY = footerY + 26;
        int freeSeat = IntStream.range(0, MatchLobby.MAX_SEATS)
                .filter(i -> rows.stream().noneMatch(row -> row.configuration().player() == i))
                .findFirst()
                .orElse(-1);
        if (model.mayConfigure() && freeSeat >= 0) {
            var add = addRenderableWidget(Button.builder(text("add_observer"), b -> addObserver(freeSeat))
                    .bounds(left + panelWidth - 94, top + 8, 86, 20)
                    .build());
            add.active = !waiting;
        }
        int part = (panelWidth - 24) / 3;
        var ready = addRenderableWidget(Button.builder(
                        text(model.ownReady() ? "not_ready" : "ready"),
                        button -> ClientLobby.request(model.readyIntent()))
                .bounds(left + 8, footerY, part, 20)
                .build());
        ready.active = model.mayReady() && !waiting;
        var start =
                addRenderableWidget(Button.builder(text("start"), button -> ClientLobby.request(model.startIntent()))
                        .bounds(left + 12 + part, footerY, part, 20)
                        .build());
        start.active = model.mayStart() && !waiting;
        addRenderableWidget(Button.builder(text(model.mayLeave() ? "leave" : "back"), button -> onClose())
                .bounds(left + 16 + 2 * part, footerY, part, 20)
                .build());
    }

    private void entry() {
        int part = (panelWidth - 24) / 3;
        var create = addRenderableWidget(Button.builder(
                        text("create"),
                        b -> ClientLobby.request(new LobbyAction.Open(LobbyScreenModel.defaultConfiguration())))
                .bounds(left + 8, top + 56, part, 20)
                .build());
        create.active = ClientLobby.available() && ClientLobby.mayHost() && !waiting;
        var join = addRenderableWidget(
                Button.builder(text("join"), b -> ClientLobby.request(new LobbyAction.JoinAvailable()))
                        .bounds(left + 12 + part, top + 56, part, 20)
                        .build());
        join.active = ClientLobby.available() && !waiting;
        var watch = addRenderableWidget(Button.builder(text("watch"), b -> ClientLobby.request(new LobbyAction.Watch()))
                .bounds(left + 16 + 2 * part, top + 56, part, 20)
                .build());
        watch.active = ClientLobby.available() && !waiting;
        var teamSkirmish = addRenderableWidget(Button.builder(
                        text("create_team_skirmish"),
                        b -> ClientLobby.request(new LobbyAction.Open(LobbyScreenModel.teamSkirmishConfiguration())))
                .bounds(left + 8, top + 82, panelWidth - 16, 20)
                .build());
        teamSkirmish.active = ClientLobby.available() && ClientLobby.mayHost() && !waiting;
        footerY = top + 108;
        statusY = top + 136;
        addRenderableWidget(Button.builder(text("back"), b -> onClose())
                .bounds(left + 8, footerY, panelWidth - 16, 20)
                .build());
    }

    private int column(int index) {
        int x = tableLeft;
        for (int i = 0; i < index; i++) x += columns[i] + 4;
        return x;
    }

    private void row(LobbyScreenModel model, LobbyScreenModel.Row row, int y) {
        var seat = row.configuration();
        boolean edit = model.mayConfigure() && !waiting;
        var kind = addRenderableWidget(CycleButton.<LobbyConfiguration.Kind>builder(v -> text("kind." + key(v)))
                .withValues(LobbyConfiguration.Kind.values())
                .withInitialValue(seat.kind())
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.literal(row.name())))
                .create(
                        column(1),
                        y,
                        columns[1],
                        20,
                        text("slot"),
                        (b, v) -> changeSeat(
                                seat.player(),
                                s -> new LobbyConfiguration.Seat(
                                        s.player(),
                                        v,
                                        v == LobbyConfiguration.Kind.OBSERVER
                                                ? -1
                                                : s.faction() < 0
                                                        ? s.player()
                                                                % model.state()
                                                                        .configuration()
                                                                        .factionCapacity()
                                                        : s.faction(),
                                        s.team(),
                                        s.civilisation(),
                                        s.colour()))));
        kind.active = edit && !row.occupied();
        boolean observer = seat.kind() == LobbyConfiguration.Kind.OBSERVER;
        var faction = addRenderableWidget(CycleButton.<Integer>builder(v ->
                        v < 0 ? text("observer_all") : Component.translatable("strategos.lobby.faction_value", v + 1))
                .withValues(model.factionsFor(seat.player()))
                .withInitialValue(seat.faction())
                .displayOnlyValue()
                .create(column(2), y, columns[2], 20, text("faction"), (b, v) -> {
                    if (observer) {
                        changeSeat(
                                seat.player(),
                                s -> new LobbyConfiguration.Seat(
                                        s.player(), s.kind(), v, s.team(), s.civilisation(), s.colour()));
                    } else {
                        ClientLobby.request(model.factionIntent(seat.player(), v));
                    }
                }));
        faction.active = edit && (observer || seat.kind() == LobbyConfiguration.Kind.HUMAN);
        var team = addRenderableWidget(CycleButton.<Integer>builder(
                        v -> Component.translatable("strategos.lobby.team_value", v + 1))
                .withValues(IntStream.range(0, 16).boxed().toList())
                .withInitialValue(seat.team())
                .displayOnlyValue()
                .create(
                        column(3),
                        y,
                        columns[3],
                        20,
                        text("team"),
                        (b, v) -> changeFaction(
                                seat.player(),
                                s -> new LobbyConfiguration.Seat(
                                        s.player(), s.kind(), s.faction(), v, s.civilisation(), s.colour()))));
        team.active = edit && seat.kind().plays();
        if (!compact) {
            var civilisation = addRenderableWidget(Button.builder(
                            civilisationLabel(model.state().configuration(), seat), b -> {
                                var choices = LobbyCivChoices.of(
                                        StrategosClient.templates().civs());
                                edit(config -> {
                                    var current = config.seats().stream()
                                            .filter(s -> s.player() == seat.player())
                                            .findFirst()
                                            .orElseThrow();
                                    return LobbyCivChoices.apply(
                                            config, current.faction(), LobbyCivChoices.next(choices, config, current));
                                });
                            })
                    .bounds(column(4), y, columns[4], 20)
                    .build());
            civilisation.active = edit && seat.kind().plays();
        }
        int colourColumn = compact ? 4 : 5;
        var choices = IntStream.range(0, 16)
                .filter(value -> value == seat.colour()
                        || model.state().configuration().seats().stream()
                                .noneMatch(
                                        s -> s.kind().plays() && s.faction() != seat.faction() && s.colour() == value))
                .boxed()
                .toList();
        var colour = addRenderableWidget(CycleButton.<Integer>builder(v -> {
                    String name = Component.translatable(
                                    "color.minecraft." + DyeColor.byId(v).getName())
                            .getString();
                    int available = columns[colourColumn] - 8;
                    return Component.literal(
                            font.width(name) <= available
                                    ? name
                                    : font.plainSubstrByWidth(name, available - font.width("...")) + "...");
                })
                .withValues(choices)
                .withTooltip(v -> Tooltip.create(Component.translatable(
                        "color.minecraft." + DyeColor.byId(v).getName())))
                .withInitialValue(seat.colour())
                .displayOnlyValue()
                .create(
                        column(colourColumn),
                        y,
                        columns[colourColumn],
                        20,
                        text("colour"),
                        (b, v) -> changeFaction(
                                seat.player(),
                                s -> new LobbyConfiguration.Seat(
                                        s.player(), s.kind(), s.faction(), s.team(), s.civilisation(), v))));
        colour.active = edit && seat.kind().plays();
    }

    private void addObserver(int player) {
        edit(config -> {
            var seats = new ArrayList<>(config.seats());
            seats.add(new LobbyConfiguration.Seat(
                    player, LobbyConfiguration.Kind.OBSERVER, -1, 0, CivilisationArt.PLACEHOLDER, 0));
            return new LobbyConfiguration(config.factionCapacity(), seats, config.setup());
        });
    }

    private void changeSeat(int player, UnaryOperator<LobbyConfiguration.Seat> change) {
        edit(config -> new LobbyConfiguration(
                config.factionCapacity(),
                config.seats().stream()
                        .map(s -> s.player() == player ? change.apply(s) : s)
                        .toList(),
                config.setup()));
    }

    private Component civilisationLabel(LobbyConfiguration config, LobbyConfiguration.Seat seat) {
        var civ = config.setup().civ(seat.faction());
        if (!civ.equals(CivId.DEFAULT)) {
            var def = StrategosClient.templates().civ(civ);
            return def == null ? Component.literal(civ.value()) : Component.translatable(def.name());
        }
        return text(
                switch (seat.civilisation()) {
                    case CivilisationArt.PLACEHOLDER -> "civilisation_default";
                    case CivilisationArt.ROMAN -> "civilisation_roman";
                    default -> "civilisation_server";
                });
    }

    private void changeFaction(int player, UnaryOperator<LobbyConfiguration.Seat> change) {
        edit(config -> {
            int faction = config.seats().stream()
                    .filter(s -> s.player() == player)
                    .findFirst()
                    .orElseThrow()
                    .faction();
            return new LobbyConfiguration(
                    config.factionCapacity(),
                    config.seats().stream()
                            .map(s -> s.kind().plays() && s.faction() == faction ? change.apply(s) : s)
                            .toList(),
                    config.setup());
        });
    }

    private void edit(UnaryOperator<LobbyConfiguration> update) {
        var model = ClientLobby.session().model();
        if (model == null || !model.mayConfigure() || ClientLobby.session().waiting()) return;
        try {
            ClientLobby.request(new LobbyAction.Edit(update.apply(model.state().configuration())));
        } catch (IllegalArgumentException invalid) {
            ClientLobby.reply(LobbyReply.REFUSED);
        }
    }

    private void setup(UnaryOperator<SkirmishSetup> change) {
        edit(config -> new LobbyConfiguration(config.factionCapacity(), config.seats(), change.apply(config.setup())));
    }

    private void settings(LobbyScreenModel model, int y) {
        var chosen = model.state().configuration().setup();
        int part = (panelWidth - 28) / 4;
        boolean edit = model.mayConfigure() && !waiting;
        var level = addRenderableWidget(CycleButton.<SkirmishSetup.Level>builder(v -> Component.translatable(
                        "strategos.lobby.ai_value", Component.translatable("strategos.skirmish.level." + key(v))))
                .withValues(SkirmishSetup.Level.values())
                .withInitialValue(chosen.level())
                .displayOnlyValue()
                .create(
                        left + 8,
                        y,
                        part,
                        20,
                        text("ai"),
                        (b, v) -> setup(
                                s -> new SkirmishSetup(s.map(), v, s.resources(), s.populationCap(), s.visibility()))));
        level.active = edit;
        var resources = addRenderableWidget(CycleButton.<SkirmishSetup.StartResources>builder(
                        v -> Component.translatable("strategos.skirmish.resources." + key(v)))
                .withValues(SkirmishSetup.StartResources.values())
                .withInitialValue(chosen.resources())
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("strategos.skirmish.resources")))
                .create(
                        left + 12 + part,
                        y,
                        part,
                        20,
                        text("resources"),
                        (b, v) -> setup(
                                s -> new SkirmishSetup(s.map(), s.level(), v, s.populationCap(), s.visibility()))));
        resources.active = edit;
        var populations = java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(50, 75, 100, 125, 150, 175, 200),
                        java.util.stream.Stream.of(chosen.populationCap()))
                .distinct()
                .sorted()
                .toList();
        var population = addRenderableWidget(CycleButton.<Integer>builder(
                        v -> Component.translatable("strategos.lobby.population_value", v))
                .withValues(populations)
                .withInitialValue(chosen.populationCap())
                .displayOnlyValue()
                .create(
                        left + 16 + 2 * part,
                        y,
                        part,
                        20,
                        text("population"),
                        (b, v) -> setup(s -> new SkirmishSetup(s.map(), s.level(), s.resources(), v, s.visibility()))));
        population.active = edit;
        var visibility = addRenderableWidget(CycleButton.<SkirmishSetup.Visibility>builder(
                        v -> Component.translatable("strategos.skirmish.visibility." + key(v)))
                .withValues(SkirmishSetup.Visibility.values())
                .withInitialValue(chosen.visibility())
                .displayOnlyValue()
                .create(
                        left + 20 + 3 * part,
                        y,
                        part,
                        20,
                        text("visibility"),
                        (b, v) -> setup(
                                s -> new SkirmishSetup(s.map(), s.level(), s.resources(), s.populationCap(), v))));
        visibility.active = edit;
    }

    @Override
    public void tick() {
        super.tick();
        if (!Objects.equals(shown, ClientLobby.session().model())
                || error != ClientLobby.session().error()
                || waiting != ClientLobby.session().waiting()) rebuildWidgets();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        ClientLobby.leave();
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0xFF10151B);
        g.fill(left, top, left + panelWidth, statusY + 32, 0xFF202A35);
        for (int i = 0; i < rows.size(); i++)
            if (rows.get(i).self())
                g.fill(left + 4, rowsY + i * 22, left + panelWidth - 4, rowsY + i * 22 + 20, 0xFF2A4052);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, top + 8, 0xFFFFFF);
        LobbyScreenModel model = shown;
        if (model == null) {
            g.drawWordWrap(font, text("entry_hint"), left + 10, top + 25, panelWidth - 20, 0xCDD5DD);
        } else {
            String map = model.state().configuration().setup().map();
            Component name;
            if (map.equals(SkirmishSetup.FIRST_SKIRMISH)) {
                name = Component.translatable("strategos.map.first_skirmish");
            } else if (map.equals(SkirmishSetup.TEAM_SKIRMISH)) {
                name = text("team_skirmish");
            } else {
                name = text("server_map");
            }
            g.drawCenteredString(
                    font, Component.translatable("strategos.lobby.map_value", name), width / 2, top + 24, 0xB9C7D4);
            String[] labels = compact
                    ? new String[] {"player", "slot", "faction", "team", "colour", "readiness"}
                    : new String[] {"player", "slot", "faction", "team", "civilisation", "colour", "readiness"};
            for (int i = 0; i < labels.length; i++)
                g.drawCenteredString(font, text(labels[i]), column(i) + columns[i] / 2, rowsY - 11, 0xA8B4C0);
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                int y = rowsY + i * 22 + 6;
                String nameText = row.occupied() ? row.name() + (row.host() ? " *" : "") : "—";
                nameText =
                        font.plainSubstrByWidth((row.configuration().player() + 1) + ". " + nameText, columns[0] - 6);
                g.drawCenteredString(font, nameText, column(0) + columns[0] / 2, y, row.self() ? 0xAAFFAA : 0xFFFFFF);
                if (!compact && CivilisationArt.ROMAN.equals(row.configuration().civilisation())) {
                    g.blit(ROMAN_BADGE, column(4) + 1, y - 2, 12, 12, 0, 0, 16, 16, 16, 16);
                }
                int readyColumn = columns.length - 1;
                Component ready = row.configuration().kind() != LobbyConfiguration.Kind.HUMAN
                        ? text("not_applicable")
                        : text(!row.occupied() ? "waiting_player" : row.ready() ? "ready" : "not_ready");
                g.drawCenteredString(
                        font,
                        ready,
                        column(readyColumn) + columns[readyColumn] / 2,
                        y,
                        row.ready() ? 0xAAFFAA : 0xD3D9E0);
            }
        }
        Component status = error != null
                ? Component.translatable(error.translationKey())
                : waiting
                        ? text("waiting_server")
                        : model == null ? text("entry_status") : Component.translatable(model.statusKey());
        g.drawWordWrap(font, status, left + 10, statusY, panelWidth - 20, error == null ? 0xCDD5DD : 0xFFAAA0);
    }
}
