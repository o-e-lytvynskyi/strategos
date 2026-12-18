package dev.strategos.mod.client.hud;

import dev.strategos.core.client.HintBook;
import dev.strategos.core.client.hud.BarterCard;
import dev.strategos.core.client.hud.CardController;
import dev.strategos.core.client.hud.CarrierCard;
import dev.strategos.core.client.hud.ClientFactionView;
import dev.strategos.core.client.hud.CommandCard;
import dev.strategos.core.client.hud.EconomyNotices;
import dev.strategos.core.client.hud.GroupBar;
import dev.strategos.core.client.hud.HudLayout;
import dev.strategos.core.client.hud.HudRect;
import dev.strategos.core.client.hud.HudTheme;
import dev.strategos.core.client.hud.Income;
import dev.strategos.core.client.hud.Minimap;
import dev.strategos.core.client.hud.MinimapOrders;
import dev.strategos.core.client.hud.NotificationFeed;
import dev.strategos.core.client.hud.PhasePanel;
import dev.strategos.core.client.hud.ResourceBar;
import dev.strategos.core.client.hud.SelectionPanel;
import dev.strategos.core.client.hud.SelectionSummary;
import dev.strategos.core.client.hud.TechTreeModel;
import dev.strategos.core.client.input.Action;
import dev.strategos.core.client.pick.Picking;
import dev.strategos.core.client.replay.ReplayBarModel;
import dev.strategos.core.client.select.Selection;
import dev.strategos.core.client.tutorial.TutorialProgress.Step;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.FeedbackMsg;
import dev.strategos.core.protocol.FormationShape;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchNews;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.Tribute;
import dev.strategos.core.protocol.UiQuery;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.UnitHud;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.shared.MatchId;
import dev.strategos.core.shared.Stance;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.UnitState;
import dev.strategos.core.sim.civ.ResourceRule;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.net.ClientPayloads;
import dev.strategos.mod.client.rts.RtsMode;
import dev.strategos.mod.client.rts.RtsScreen;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.payload.PingPayload;
import dev.strategos.mod.server.net.payload.UiQueryPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.jspecify.annotations.Nullable;

/**
 * The RTS HUD (UI-02, UI-06): while RTS mode is on, GUI layers above vanilla's draw the selection panel, the command
 * card, the control-group bar and the hover tooltip in {@link HudLayout}'s rectangles, and the vanilla hotbar,
 * crosshair, health, food, armour, air, experience and spectator layers are cancelled ({@code RenderGuiLayerEvent.Pre}).
 * The view-models are rebuilt once a client tick, after RTS mode's own tick; the layers only draw them, and a click on
 * the card or the panel goes to {@link CardController}. It times both, for PERF-14.
 */
public final class RtsHud {
    public static final ResourceLocation SELECTION = Ids.id("rts_selection");
    public static final ResourceLocation CARD = Ids.id("rts_command_card");
    public static final ResourceLocation RESOURCES = Ids.id("rts_resources");
    public static final ResourceLocation NOTICES = Ids.id("rts_notices");
    public static final ResourceLocation END = Ids.id("rts_match_end");
    public static final ResourceLocation MINIMAP = Ids.id("rts_minimap");
    public static final ResourceLocation GROUPS = Ids.id("rts_groups");
    public static final ResourceLocation TOOLTIP = Ids.id("rts_tooltip");
    public static final ResourceLocation INSPECT = Ids.id("first_person_inspect");

    /** What RTS mode hides: a commander has no hotbar, crosshair or survival bars. */
    private final Set<ResourceLocation> hidden = Set.of(
            VanillaGuiLayers.HOTBAR,
            VanillaGuiLayers.CROSSHAIR,
            VanillaGuiLayers.PLAYER_HEALTH,
            VanillaGuiLayers.FOOD_LEVEL,
            VanillaGuiLayers.ARMOR_LEVEL,
            VanillaGuiLayers.AIR_LEVEL,
            VanillaGuiLayers.VEHICLE_HEALTH,
            VanillaGuiLayers.JUMP_METER,
            VanillaGuiLayers.EXPERIENCE_BAR,
            VanillaGuiLayers.EXPERIENCE_LEVEL,
            VanillaGuiLayers.SELECTED_ITEM_NAME,
            VanillaGuiLayers.SPECTATOR_TOOLTIP);

    /** The hovered unit's tooltip: its type's name and its faction. */
    record Tooltip(String name, int faction) {}

    /**
     * In first person, the unit under the crosshair (CAM-07.4): its type's name, faction and handle, and what the
     * client knows of it: an own unit's hit points and state from {@code unit_detail}, an enemy's share of its hit
     * points from {@code unit_hud}.
     */
    record Inspect(String name, int faction, int handle, String detail) {}

    private final RtsMode mode;
    private final HudTheme theme = HudTheme.DEFAULT;
    private final HudPaint paint = new HudPaint();
    private final HudCardPresentation cardPresentation = new HudCardPresentation(paint);
    private final HudBanners banners = new HudBanners(paint);
    private SelectionSummary summary = SelectionSummary.EMPTY;
    private SelectionPanel panel = SelectionPanel.EMPTY;
    private CommandCard card = CommandCard.EMPTY;
    private final CardController controller = new CardController();
    private Map<Integer, Integer> templateOfUnit =
            Map.of(); // the selection's bodies' templates, for the card's abilities
    private CommandCard.@Nullable Button hovered;
    private GroupBar bar = new GroupBar(List.of());
    private @Nullable Tooltip tooltip;
    private final Income income = new Income();
    private ResourceBar resources = ResourceBar.EMPTY;
    private List<ResourceBarSegments.Segment> segments = List.of();
    private @Nullable String barHover;
    private final HudNews news = new HudNews();
    private final HudBuildingCard buildingCard = new HudBuildingCard(paint, cardPresentation);
    private final HudSelectionPanel selectionPanel = new HudSelectionPanel(paint, cardPresentation, buildingCard);
    private final HudCommandCard commandCard = new HudCommandCard(paint, cardPresentation, buildingCard);
    private final HudOverlays overlays = new HudOverlays(paint);
    private final TutorialHud tutorial = new TutorialHud(paint);
    private final HudTooltips tooltips = new HudTooltips(paint, cardPresentation);
    private List<EconomyNotices.Shown> shownNotices = List.of();
    private long clientTicks;
    private final RtsMinimap minimap = new RtsMinimap();
    private final TeamRosterHud teamRoster = new TeamRosterHud();
    private @Nullable PhasePanel phasePanel;

    private @Nullable Inspect inspect;
    private long buildNanos;
    /** Ticks between two {@code ui_query}s: four a second, the server's limit. */
    private static final int QUERY_EVERY = 5;

    private List<Integer> queried = List.of();
    private int sinceQuery = QUERY_EVERY;
    private long drawNanos;
    private long drawing;

    public RtsHud(RtsMode mode) {
        this.mode = mode;
    }

    public void register(IEventBus modBus) {
        modBus.addListener(RegisterGuiLayersEvent.class, e -> {
            e.registerAboveAll(SELECTION, this::drawSelection);
            e.registerAboveAll(CARD, this::drawCard);
            e.registerAboveAll(RESOURCES, this::drawResources);
            e.registerAboveAll(NOTICES, this::drawNotices);
            e.registerAboveAll(END, this::drawEnd);
            e.registerAboveAll(MINIMAP, this::drawMinimap);
            e.registerAboveAll(GROUPS, this::drawGroups);
            e.registerAboveAll(TOOLTIP, this::drawTooltip);
            e.registerAboveAll(INSPECT, this::drawInspect);
        });
        NeoForge.EVENT_BUS.addListener(RenderGuiLayerEvent.Pre.class, this::onLayer);
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> build());
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> tutorial.reset());
    }

    /** Nanoseconds the last client tick spent building the view-models. */
    public long buildNanos() {
        return buildNanos;
    }

    /** Nanoseconds the last frame spent drawing the layers. */
    public long drawNanos() {
        return drawNanos;
    }

    SelectionSummary summary() {
        return summary;
    }

    /** The command card as last built, for scenarios. */
    public CommandCard card() {
        return card;
    }

    /** The selection panel as last built, for scenarios. */
    public SelectionPanel panel() {
        return panel;
    }

    /**
     * A mouse press at GUI point ({@code x}, {@code y}): on the command card or a shown selection panel it is the HUD's,
     * the left button pressing what is under it; elsewhere it is the world's.
     */
    public boolean click(double x, double y, int button) {
        if (!shown()) {
            return false;
        }
        if (tutorial.click(x, y, button, mode)) {
            return true;
        }
        if (tutorial.step() == null && overlays.click(x, y, mode.active())) { // UI-14: dismiss the profile hint
            return true;
        }
        HudLayout l = layout();
        int pad = theme.padding();
        if (button == 0 && buildingCard.treeButtonAt(x, y)) {
            openTechTree(); // TECH-05: the phase panel's button
            return true;
        }
        MatchJoin join = StrategosClient.match();
        if (join != null && minimap.ready() && l.minimap().contains(x, y)) {
            Minimap m = new Minimap(l.minimap(), join.sizeX(), join.sizeZ());
            if (button == 0 && m.contains(x, y)) { // UI-11: the camera to the clicked column
                double[] at = m.toWorld(x, y);
                mode.centreOn(join.originX() + at[0], join.originZ() + at[1]);
            } else if (button == 1
                    && m.contains(x, y)
                    && !mode.selection().handles().isEmpty()) {
                MinimapOrders.rightClick(
                                m,
                                x,
                                y,
                                mode.selection().handles(),
                                net.minecraft.client.gui.screens.Screen.hasShiftDown())
                        .ifPresent(mode::send); // UI-20: one move of the selection, Shift queues
            } else if (button == 2 && m.contains(x, y) && !join.slot().isAdmin()) {
                double[] at = m.toWorld(x, y);
                ClientPayloads.toServer(new PingPayload(0, (int) at[0], (int) at[1]));
            }
            return true;
        }
        List<ResourceBarSegments.Segment> parts = segments;
        if (!parts.isEmpty() && l.resourceBar().contains(x, y)) {
            if (button == 0 && parts.get(parts.size() - 1).at().contains(x, y)) {
                mode.nextIdleWorker(); // the idle count is the idle-worker button
            }
            return true;
        }
        if (!card.buttons().isEmpty() && l.commandCard().contains(x, y)) {
            if (button == 0) {
                press(card.at(l.commandCard(), pad, x, y));
            }
            return true;
        }
        if (panel.kind() != SelectionPanel.Kind.EMPTY && l.selectionPanel().contains(x, y)) {
            BuildingState.Entry own = ownBuilding();
            int k = panel.queueAt(l.selectionPanel(), pad, x, y);
            if (button == 0 && own != null && k >= 0) {
                controller.cancel(own, k, mode::send);
            }
            return true;
        }
        return false;
    }

    /**
     * The card's cell {@code slot} pressed by its key (UI-08): as a click on its button, if it shows one; whether it
     * did.
     */
    public boolean pressCard(int slot) {
        for (CommandCard.Button b : card.buttons()) {
            if (b.slot() == slot) {
                press(b);
                return true;
            }
        }
        return false;
    }

    private void press(CommandCard.@Nullable Button b) {
        if (b != null && !b.affordable()) {
            return; // its reason is in the tooltip; the server would refuse it the same way
        }
        CardController.Click c = controller.click(
                b,
                mode.selection().handles(),
                h -> templateOfUnit.getOrDefault(h, -1),
                ownBuilding(),
                StrategosClient.templates(),
                mode::send,
                net.minecraft.client.gui.screens.Screen.hasShiftDown()); // a batch of five (PROD-02)
        switch (c.effect()) {
            case ARM -> mode.armPlacement(c.template());
            case TARGET -> mode.armAbility(c.template()); // the next click aims it (UNIT-10)
            case FORMATION ->
                mode.armFormation(FormationShape.ofCode(c.template())); // the next ground click marches (ORD-06)
            case PATROL -> mode.standing().armPatrol(); // the next ground clicks are its points (ORD-07)
            case GROUND -> mode.armAttackGround(); // the next click picks the cell (CMB-15)
            case PICK_UP -> mode.pickUp(); // the nearest relic on the ground (MATCH-10)
            case UNLOAD -> mode.unloadHere(); // each loaded transport at the landing nearest it (UNIT-08)
            case GUARD -> mode.standing().armGuard(); // the next click on a friendly unit or building is the charge
            default -> {}
        }
        build();
    }

    /** The selected own building's entry, or null. */
    private BuildingState.@Nullable Entry ownBuilding() {
        Integer handle = mode.selection().building();
        return handle == null ? null : HudCardPresentation.entry(handle);
    }

    private void onLayer(RenderGuiLayerEvent.Pre event) {
        if (mode.active() && hidden.contains(event.getName())) {
            event.setCanceled(true);
        }
    }

    /** A feedback message from the server: the economy's become notices (UI-10). */
    public void feedback(FeedbackMsg msg) {
        news.feedback(msg, clientTicks, mode::takeCarrierSent);
        tutorial.feedback(msg);
    }

    /** The feed's entries shown now, for scenarios and goldens. */
    public List<NotificationFeed.Entry> feedShown() {
        return news.feed().visible(clientTicks);
    }

    /** The notices shown now, the newest first, for scenarios. */
    public List<EconomyNotices.Shown> notices() {
        return shownNotices;
    }

    private void build() {
        long start = System.nanoTime();
        clientTicks++;
        StrategosClient.teamPings().tick();
        Minecraft client = Minecraft.getInstance();
        minimap.tick(client);
        news.poll(clientTicks);
        tutorial.tick(mode);
        Minecraft mc = Minecraft.getInstance();
        if (!mode.active() || mc.level == null) {
            summary = SelectionSummary.EMPTY;
            panel = SelectionPanel.EMPTY;
            card = CommandCard.EMPTY;
            hovered = null;
            bar = new GroupBar(List.of());
            tooltip = null;
            inspect = mode.firstPerson() && mc.level != null ? inspected() : null;
            return;
        }
        inspect = null;
        Map<Integer, UnitSpawnData> bodies = new HashMap<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body && body.spawnData() != null) {
                bodies.put(body.spawnData().handle(), body.spawnData());
            }
        }
        TemplateSet templates = StrategosClient.templates();
        Selection selection = mode.selection();
        Integer inspected = selection.inspected();
        UnitSpawnData inspectedData = inspected == null ? null : bodies.get(inspected);
        summary = SelectionSummary.of(
                selection.handles(),
                h -> {
                    UnitSpawnData d = bodies.get(h);
                    return d == null ? -1 : d.templateIndex();
                },
                t -> HudCardPresentation.name(templates, t),
                inspectedData == null ? null : HudCardPresentation.name(templates, inspectedData.templateIndex()));
        selection.pruneBuilding(h -> HudCardPresentation.entry(h) != null);
        BuildingState.Entry shown = HudCardPresentation.entry(selection.shownBuilding());
        panel = SelectionPanel.of(
                summary, unit(selection, bodies), shown, HudCardPresentation.deposit(selection.deposit()));
        controller.selected(selection.handles(), selection.building());
        List<Integer> unitTemplates = new ArrayList<>();
        List<Stance> stances = new ArrayList<>();
        Map<Integer, Stance> received = new HashMap<>();
        Map<Integer, List<UnitDetail.Cooldown>> resting = new HashMap<>();
        Map<Integer, Integer> aboard = new HashMap<>(); // the transports' cargo (UNIT-08)
        for (UnitDetail.Unit u : StrategosClient.model().details()) {
            aboard.put(u.handle(), u.cargo());
            Stance sent = u.stance() == UnitDetail.NO_STANCE ? null : Stance.of(u.stance());
            if (sent != null) {
                received.put(u.handle(), sent);
            }
            resting.put(u.handle(), u.cooldowns());
        }
        List<List<UnitDetail.Cooldown>> restingOf = new ArrayList<>();
        Map<Integer, Integer> templateOf = new HashMap<>();
        for (int h : selection.handles()) {
            UnitSpawnData d = bodies.get(h);
            if (d != null) {
                unitTemplates.add(d.templateIndex());
                templateOf.put(h, d.templateIndex());
                restingOf.add(resting.getOrDefault(h, List.of()));
                stances.add(CardController.stanceOf(templates, d.templateIndex(), received.get(h)));
            }
        }
        templateOfUnit = templateOf;
        BuildingState.Entry own = selection.building() == null ? null : shown;
        MatchJoin join = StrategosClient.match();
        var viewerRules = StrategosClient.viewerRules();
        card = join != null && join.slot().isAdmin()
                ? CommandCard.EMPTY
                : CommandCard.of(
                        new CommandCard.Input(
                                templates,
                                StrategosClient.resources(),
                                StrategosClient.model().faction(),
                                unitTemplates,
                                controller.buildPage(),
                                StrategosClient.model().buildings(),
                                own != null && controller.demolishAsked(own.handle()),
                                CardController.shared(stances),
                                StrategosClient.viewerCiv(),
                                CommandCard.cooldowns(templates, unitTemplates, restingOf),
                                controller.buildPageNo(),
                                StrategosClient.model().relicOnGround()),
                        own,
                        faction -> join != null && join.controlsFaction(faction),
                        StrategosClient::civ);
        if (join == null || !join.slot().isAdmin()) {
            controller.barterState(StrategosClient.model().faction());
            card = BarterCard.with( // ECO-13: an own finished market's barter rows
                    card,
                    templates,
                    own,
                    StrategosClient.model().faction(),
                    StrategosClient.resources(),
                    controller.barterSell());
            card = CarrierCard.with(
                    card,
                    templates,
                    selection.handles(),
                    h -> templateOf.getOrDefault(h, -1),
                    h -> aboard.getOrDefault(h, -1));
        }
        phasePanel = PhasePanel.of( // UI-13: the next phase's checklist, the server's own evaluation
                templates,
                new ClientFactionView(
                        templates,
                        StrategosClient.model().faction(),
                        StrategosClient.model().buildings(),
                        StrategosClient.viewerCiv()),
                own);
        if (tutorial.step() == null) {
            overlays.update(
                    !selection.handles().isEmpty() || selection.building() != null,
                    StrategosClient.model().faction());
        }
        double[] gui = HudCardPresentation.cursorGui(mc);
        hovered = card.at(layout().commandCard(), theme.padding(), gui[0], gui[1]);
        bar = GroupBar.of(mode.groups());
        FactionState faction = StrategosClient.model().faction();
        if (faction != null) {
            income.accept(faction);
            news.notices().population(faction.populationUsed(), faction.populationCap());
        }
        shownNotices = news.notices().shown(clientTicks);
        ResourceRule used = viewerRules.resource();
        int slot = faction == null ? 0 : faction.faction();
        resources = ResourceBar.of(faction, StrategosClient.resources(), income, r -> used.uses(slot, r));
        segments = ResourceBarSegments.of(mc.font, layout().resourceBar(), resources);
        barHover = null;
        for (ResourceBarSegments.Segment s : segments) {
            if (s.at().contains(gui[0], gui[1])) {
                barHover = s.tooltip();
            }
        }
        tooltip = hovered == null && barHover == null ? hovered(mc, templates) : null;
        query(selection.handles());
        buildNanos = System.nanoTime() - start;
    }

    /** The resource bar as last built, for scenarios. */
    public ResourceBar resources() {
        return resources;
    }

    private void drawResources(GuiGraphics g, DeltaTracker delta) {
        List<ResourceBarSegments.Segment> parts = segments;
        if (!shown() || parts.isEmpty() || resources.resources().isEmpty()) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        paint.panel(g, layout().resourceBar());
        for (ResourceBarSegments.Segment s : parts) {
            if (s.icon() != null) {
                paint.small(g, s.icon(), s.at().x(), s.at().y() + 2);
            }
            g.drawString(font, s.text(), s.at().x() + 10, s.at().y() + 2, s.colour(), false);
        }
    }

    /** The minimap's pixel of match-local column ({@code x}, {@code z}), ARGB, for scenarios; 0 for none. */
    public int minimapPixel(int x, int z) {
        return minimap.pixel(x, z);
    }

    /** The HUD's ticks so far: what its blinking and fading count in, for a scenario that frames them. */
    public long clientTicks() {
        return clientTicks;
    }

    /** The HUD's ticks since the latest alert was heard; large when there was none. */
    public long alertAge() {
        return clientTicks - news.alertAt();
    }

    /** The camera to the latest alert (UI-12's jump key); whether there was one. */
    public boolean jumpToAlert() {
        Vec2d newest = news.feed().newestAlert();
        if (newest != null) { // UI-21: the newest alert in the feed, a wave's muster included
            mode.centreOn(newest.x(), newest.z());
            return true;
        }
        MatchNews alert = StrategosClient.model().alert();
        MatchJoin join = StrategosClient.match();
        if (alert == null || join == null) {
            return false;
        }
        mode.centreOn(join.originX() + alert.x(), join.originZ() + alert.z());
        return true;
    }

    /** One unit's details: the one own unit selected, from its {@code unit_detail}, or the enemy inspected. */
    private SelectionPanel.@Nullable Unit unit(Selection selection, Map<Integer, UnitSpawnData> bodies) {
        MatchJoin join = StrategosClient.match();
        if (join == null) {
            return null;
        }
        if (selection.handles().size() == 1) {
            int handle = selection.handles().get(0);
            for (UnitDetail.Unit u : StrategosClient.model().details()) {
                if (u.handle() == handle) {
                    return SelectionPanel.Unit.of(u, join.primaryFaction());
                }
            }
            UnitSpawnData publicData = bodies.get(handle);
            if (publicData != null)
                return new SelectionPanel.Unit(
                        publicData.handle(),
                        publicData.templateIndex(),
                        publicData.faction(),
                        StrategosClient.model().health(Handle.index(handle)),
                        UnitHud.WHOLE,
                        -1,
                        -1,
                        0,
                        false,
                        UnitDetail.Standing.NONE);
            return null;
        }
        Integer inspected = selection.inspected();
        UnitSpawnData d = inspected == null ? null : bodies.get(inspected);
        if (d == null || !selection.handles().isEmpty()) {
            return null;
        }
        int health = StrategosClient.model().health(Handle.index(d.handle()));
        return new SelectionPanel.Unit(
                d.handle(),
                d.templateIndex(),
                d.faction(),
                health,
                UnitHud.WHOLE,
                -1,
                -1,
                0,
                false,
                UnitDetail.Standing.NONE);
    }

    /** The selection's details, asked for again when it changes, at most every {@value #QUERY_EVERY} ticks (NET-08). */
    private void query(List<Integer> handles) {
        List<Integer> wanted = handles.size() > UiQuery.MAX_HANDLES ? handles.subList(0, UiQuery.MAX_HANDLES) : handles;
        sinceQuery++;
        if (wanted.equals(queried) || sinceQuery < QUERY_EVERY) {
            return;
        }
        if (ClientPayloads.toServer(new UiQueryPayload(new UiQuery(wanted)))) {
            queried = List.copyOf(wanted);
            sinceQuery = 0;
        }
    }

    /** The unit under the first-person crosshair, its own details asked for (CAM-07.4). */
    private @Nullable Inspect inspected() {
        UnitEntity body = mode.crosshairUnit();
        MatchJoin join = StrategosClient.match();
        UnitSpawnData data = body == null ? null : body.spawnData();
        if (data == null || join == null) {
            return null;
        }
        String detail;
        if (data.faction() == join.primaryFaction()) {
            query(List.of(data.handle()));
            UnitDetail.Unit known = null;
            for (UnitDetail.Unit u : StrategosClient.model().details()) {
                if (u.handle() == data.handle()) {
                    known = u;
                }
            }
            if (known == null) {
                detail = "…";
            } else {
                String state = UnitState.ofCode(known.state()).id();
                detail = HudCardPresentation.tr(
                        "strategos.hud.inspect.own", Math.round(known.health()), Math.round(known.maxHealth()), state);
            }
        } else {
            int health = StrategosClient.model().health(Handle.index(data.handle()));
            long pct = Math.round(100.0 * health / UnitHud.WHOLE);
            detail = HudCardPresentation.tr("strategos.hud.inspect.other", pct);
        }
        return new Inspect(
                HudCardPresentation.name(StrategosClient.templates(), data.templateIndex()),
                data.faction(),
                data.handle(),
                detail);
    }

    /** The first-person inspection, for scenarios; null when the crosshair is on no unit. */
    public @Nullable String inspecting() {
        Inspect i = inspect;
        return i == null ? null : i.name() + " " + i.detail();
    }

    private @Nullable Tooltip hovered(Minecraft mc, TemplateSet templates) {
        double[] at = mode.cursor();
        if (at == null || mc.level == null) {
            return null;
        }
        RtsMode.Pick pick = mode.find(
                Picking.toWindow(
                        at[0],
                        mc.getWindow().getGuiScaledWidth(),
                        mc.getWindow().getScreenWidth()),
                Picking.toWindow(
                        at[1],
                        mc.getWindow().getGuiScaledHeight(),
                        mc.getWindow().getScreenHeight()));
        Entity e = pick == null || pick.entityId() < 0 ? null : mc.level.getEntity(pick.entityId());
        if (!(e instanceof UnitEntity body) || body.spawnData() == null) {
            return null;
        }
        return new Tooltip(
                HudCardPresentation.name(templates, body.spawnData().templateIndex()),
                body.spawnData().faction());
    }

    /** Draws playback controls, also used by client scenarios with an explicitly supplied replay state. */
    public static void drawReplayBar(GuiGraphics graphics, HudLayout.ReplayBarLayout layout, ReplayBarModel bar) {
        fillReplay(graphics, layout.panel(), 0xEF101821);
        replayButton(
                graphics,
                layout.play(),
                Component.translatable(bar.paused() ? "strategos.replay.play" : "strategos.replay.pause"));
        replayButton(graphics, layout.speed(), Component.translatable("strategos.replay.speed", bar.speed()));
        replayButton(graphics, layout.exit(), Component.translatable("strategos.replay.exit"));
        HudRect timeline = layout.timeline();
        int mid = timeline.y() + timeline.height() / 2;
        int handle = timeline.x() + Math.round((timeline.width() - 1) * bar.fraction());
        int trackHalf = Math.round(timeline.height() / 8f);
        int knobHalf = Math.round(timeline.height() * 5 / 16f);
        graphics.fill(timeline.x(), mid - trackHalf, timeline.right(), mid + trackHalf, 0xFF405164);
        graphics.fill(timeline.x(), mid - trackHalf, handle + 1, mid + trackHalf, 0xFF8CCEE8);
        graphics.fill(
                Math.max(timeline.x(), handle - trackHalf),
                mid - knobHalf,
                Math.min(timeline.right(), handle + trackHalf + 1),
                mid + knobHalf,
                0xFFF8F3E9);
        HudRect time = layout.time();
        graphics.drawCenteredString(
                Minecraft.getInstance().font,
                Component.translatable(
                        "strategos.replay.time",
                        replayTime(bar.visibleTick() - bar.startTick()),
                        replayTime(bar.endTick() - bar.startTick())),
                time.x() + time.width() / 2,
                replayTextY(time),
                0xF8F3E9);
    }

    private static void replayButton(GuiGraphics graphics, HudRect rect, Component label) {
        fillReplay(graphics, rect, 0xFF293747);
        graphics.drawCenteredString(
                Minecraft.getInstance().font, label, rect.x() + rect.width() / 2, replayTextY(rect), 0xF8F3E9);
    }

    private static int replayTextY(HudRect rect) {
        return rect.y() + (rect.height() - Minecraft.getInstance().font.lineHeight + 1) / 2;
    }

    private static void fillReplay(GuiGraphics graphics, HudRect rect, int colour) {
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), colour);
    }

    private static String replayTime(long ticks) {
        long seconds = ticks / 20;
        return String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    /** The HUD's parts for the window as it is now. */
    public static HudLayout layout() {
        Minecraft mc = Minecraft.getInstance();
        int scale = (int) Math.round(mc.getWindow().getGuiScale());
        return HudLayout.compute(
                mc.getWindow().getWidth(), mc.getWindow().getHeight(), Math.max(1, scale), StrategosClient.hudScale());
    }

    private void drawSelection(GuiGraphics g, DeltaTracker delta) {
        drawing = System.nanoTime();
        SelectionPanel p = panel;
        if (!shown() || p.kind() == SelectionPanel.Kind.EMPTY) {
            return;
        }
        selectionPanel.draw(g, p);
    }

    /** The command card: a cell per button with its icon, dimmed where the stock does not cover it. */
    private void drawCard(GuiGraphics g, DeltaTracker delta) {
        CommandCard c = card;
        if (!shown() || c.buttons().isEmpty()) {
            return;
        }
        commandCard.draw(g, c, hovered, phasePanel, mode);
    }

    private void drawGroups(GuiGraphics g, DeltaTracker delta) {
        if (shown()) {
            banners.groups(g, bar);
        }
    }

    private void drawTooltip(GuiGraphics g, DeltaTracker delta) {
        tooltips.tooltips(g, shown(), hovered, barHover, tooltip);
        drawNanos = System.nanoTime() - drawing;
    }

    /** Under the first-person crosshair: a panel with the unit's name, faction swatch and what is known of it. */
    private void drawInspect(GuiGraphics g, DeltaTracker delta) {
        tooltips.inspect(g, inspect, mode.active());
    }

    /** The technology tree screen over the HUD (TECH-05); the screen closes with Esc or the key that opened it. */
    public void openTechTree() {
        TechTreeModel tree = TechTreeModel.of(
                StrategosClient.templates(),
                new ClientFactionView(
                        StrategosClient.templates(),
                        StrategosClient.model().faction(),
                        StrategosClient.model().buildings(),
                        StrategosClient.viewerCiv()),
                StrategosClient.viewerCiv(),
                StrategosClient.model().buildings());
        Minecraft.getInstance()
                .setScreen(new TechTreeScreen(tree, (key, scan) -> mode.isKey(Action.TECH_TREE, key, scan)));
    }

    private void sendDiplomacy(Command command) {
        if (command instanceof Tribute) {
            news.tributeSent(clientTicks);
        }
        mode.send(command);
    }

    /** The diplomacy panel over the HUD (MATCH-11); the screen closes with Esc or the key that opened it. */
    public void openDiplomacy() {
        Minecraft.getInstance()
                .setScreen(new DiplomacyScreen(
                        this::sendDiplomacy, (key, scan) -> mode.isKey(Action.DIPLOMACY, key, scan)));
    }

    /** UI-14's overlay on or off (its key, K by default). */
    public void toggleControls() {
        overlays.toggleControls();
    }

    /** Whether the controls overlay shows, for scenarios. */
    public boolean controlsShown() {
        return overlays.controlsShown();
    }

    /** The hint shown now, or null, for scenarios. */
    public HintBook.@Nullable Hint hint() {
        return overlays.hint();
    }

    /**
     * Arms UI-18 for one explicitly launched guided match, even if its join has not arrived.
     * Enable the conquest result only for a scenario whose victory requires vanquishing its combat opponent.
     */
    public void beginTutorial(MatchId match, boolean conquestVictoryCompletesFight) {
        tutorial.begin(match, conquestVictoryCompletesFight);
    }

    /** Clears the current or pending tutorial when a guided launch is cancelled. */
    public void resetTutorial() {
        tutorial.reset();
    }

    /** An explicit, authoritative combat win in a guided scenario. */
    public void tutorialCombatWin(MatchId match) {
        tutorial.combatWin(match);
    }

    /** The current tutorial objective, or null outside an active guided match. */
    public @Nullable Step tutorialStep() {
        return tutorial.step();
    }

    /** In RTS mode with the GUI shown: F1 hides the HUD as it hides vanilla's. */
    private boolean shown() {
        return mode.active() && !Minecraft.getInstance().options.hideGui;
    }

    private void drawNotices(GuiGraphics g, DeltaTracker delta) {
        if (shown()) {
            banners.notices(g, List.of(), clientTicks - news.alertAt() < 100);
            banners.feed(g, news.feed().visible(clientTicks), clientTicks);
            banners.raidBar(g);
            banners.countdowns(g);
            Step step = tutorial.step();
            if (step != null && step != Step.COMPLETE) tutorial.draw(g);
            overlays.draw(g, step == null);
            if (step == null) drawScenarioObjectives(g);
        }
    }

    private void drawScenarioObjectives(GuiGraphics g) {
        var current = StrategosClient.match();
        var view = StrategosClient.model().scenarioObjectives();
        MatchStateMsg state = StrategosClient.state();
        Minecraft mc = Minecraft.getInstance();
        if (current == null
                || view == null
                || current.matchId() != view.matchId()
                || view.objectives().isEmpty()
                || mc.isPaused()
                || StrategosClient.model().end() != null
                || (state != null && state.lifecycle() != MatchStateMsg.Lifecycle.RUNNING)) return;
        layout().scenarioObjectives(1 + Math.min(6, view.objectives().size())).ifPresent(rect -> {
            paint.panel(g, rect);
            paint.text(
                    g,
                    mc.font,
                    rect,
                    0,
                    Component.translatable("strategos.scenario.objectives").getString(),
                    0xffefdaaf);
            int rows = (rect.height() - 6) / 10 - 1;
            int shown = view.objectives().size() > rows ? rows - 1 : rows;
            for (int i = 0; i < shown; i++) {
                var objective = view.objectives().get(i);
                String key = switch (objective.state()) {
                    case ACTIVE -> "strategos.scenario.objective.active";
                    case COMPLETED -> "strategos.scenario.objective.completed";
                    case FAILED -> "strategos.scenario.objective.failed";
                    case HIDDEN -> throw new IllegalStateException("hidden objective in visible view");
                };
                Component text = Component.translatable(key, Component.translatable(objective.titleKey()));
                paint.text(g, mc.font, rect, i + 1, text.getString(), 0xffeeeeee);
            }
            if (shown < view.objectives().size()) {
                Component more = Component.translatable(
                        "strategos.scenario.objective.more", view.objectives().size() - shown);
                paint.text(g, mc.font, rect, shown + 1, more.getString(), 0xffb9b9b9);
            }
        });
    }

    private void drawEnd(GuiGraphics g, DeltaTracker delta) {
        banners.end(g);
        if (shown() && tutorial.step() == Step.COMPLETE) tutorial.draw(g);
    }

    private void drawMinimap(GuiGraphics g, DeltaTracker delta) {
        if (shown()) {
            if (Minecraft.getInstance().screen instanceof RtsScreen) teamRoster.draw(g, layout(), paint);
            minimap.draw(g, mode, paint, clientTicks, news.alertAt());
        }
    }
}
