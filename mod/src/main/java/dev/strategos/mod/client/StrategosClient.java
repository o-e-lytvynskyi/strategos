package dev.strategos.mod.client;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.strategos.core.client.look.FactionPalette;
import dev.strategos.core.client.look.PaletteMode;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.client.model.ClientPresentation;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionLook;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.FactionState;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.MatchPresentation;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.civ.CivRules;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.core.sim.econ.ResourceDef;
import dev.strategos.mod.Strategos;
import dev.strategos.mod.client.audio.FxPlayer;
import dev.strategos.mod.client.debug.ClientDebugState;
import dev.strategos.mod.client.debug.DebugOverlayHost;
import dev.strategos.mod.client.fog.ShroudRenderer;
import dev.strategos.mod.client.fx.RelicRenderer;
import dev.strategos.mod.client.fx.ShotArcRenderer;
import dev.strategos.mod.client.fx.ShotArcs;
import dev.strategos.mod.client.hud.RtsHud;
import dev.strategos.mod.client.hud.TeamPingModel;
import dev.strategos.mod.client.hud.TeamPingRenderer;
import dev.strategos.mod.client.menu.ArenaWorldLauncher;
import dev.strategos.mod.client.menu.ClientLobby;
import dev.strategos.mod.client.menu.LobbyEntry;
import dev.strategos.mod.client.menu.SkirmishEntry;
import dev.strategos.mod.client.net.ClientPayloads;
import dev.strategos.mod.client.overlay.FarMarkers;
import dev.strategos.mod.client.overlay.HealthBarOverlay;
import dev.strategos.mod.client.overlay.NightTint;
import dev.strategos.mod.client.rts.RtsMode;
import dev.strategos.mod.client.territory.BorderEcho;
import dev.strategos.mod.client.territory.BorderRenderer;
import dev.strategos.mod.registry.ModEntityTypes;
import dev.strategos.mod.server.net.payload.PayloadArrived;
import dev.strategos.mod.server.persist.ReplayFiles;
import dev.strategos.mod.server.world.BlockClassTable;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jspecify.annotations.Nullable;

/**
 * The client entry, loaded only on a client, and the client's holder (B8): the match this player sits in and its last
 * state, as the server last told them, and the developer overlay's state; all clear when the player leaves the server.
 */
@Mod(value = Strategos.MOD_ID, dist = Dist.CLIENT)
public final class StrategosClient {
    private static final FactionPalette LEGACY_PALETTE = new FactionPalette(FactionPresentation.legacy(16));
    private static final ClientPresentation PRESENTATION = new ClientPresentation();
    private static final ClientDebugState DEBUG = new ClientDebugState();
    private static final RtsMode RTS = new RtsMode();
    private static final RtsHud HUD = new RtsHud(RTS);
    private static final TeamPingModel TEAM_PINGS = new TeamPingModel();
    private static final ClientMatchModel MODEL = new ClientMatchModel();
    private static final FarMarkers FAR = new FarMarkers(MODEL);
    private static final HealthBarOverlay BARS = new HealthBarOverlay(MODEL, RTS);
    private static final ShroudRenderer SHROUD = new ShroudRenderer(MODEL);
    private static final ShotArcs ARCS = new ShotArcs();
    private static final FxPlayer SOUNDS = new FxPlayer(RTS, ARCS);
    private static final UnitLod LOD = new UnitLod();
    private static final ArenaWorldLauncher ARENA = new ArenaWorldLauncher();
    private static final ReplayFiles REPLAY_FILES = new ReplayFiles();
    private static final BorderEcho BORDER_ECHO = new BorderEcho();
    private static volatile @Nullable MatchJoin match;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(StrategosClient.class);
    private static volatile long matchEpoch;
    private static volatile List<String> resources = List.of();
    private static volatile @Nullable RulesCache rules;
    private static volatile @Nullable MatchStateMsg state;
    private static volatile TemplateSet templates = TemplateSet.builtin();
    private static volatile @Nullable BlockClassTable blockClasses;

    /**
     * The nav class of every block state as the server's pages classify it, built on first use (the placement ghost's
     * shore rule, PATH-14) without the server's data-map overrides, which are not synced; dropped on leaving a world.
     */
    public static BlockClassTable blockClasses() {
        BlockClassTable table = blockClasses;
        if (table == null) {
            table = BlockClassTable.build(block -> null);
            blockClasses = table;
        }
        return table;
    }

    public StrategosClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, StrategosClientConfig.SPEC, StrategosClientConfig.FILE);
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class, e -> {
            e.registerEntityRenderer(ModEntityTypes.UNIT_HUMANOID.get(), UnitRenderer::new);
            e.registerEntityRenderer(ModEntityTypes.UNIT_FAUNA.get(), FaunaRenderer::new);
            e.registerEntityRenderer(ModEntityTypes.UNIT_MOUNT.get(), MountRenderer::new);
            e.registerEntityRenderer(ModEntityTypes.UNIT_LARGE.get(), LargeRenderer::new);
            e.registerEntityRenderer(ModEntityTypes.UNIT_SHIP.get(), ShipRenderer::new);
        });
        modBus.addListener(EntityRenderersEvent.RegisterLayerDefinitions.class, e -> {
            e.registerLayerDefinition(MountModel.LAYER, MountModel::layer);
            e.registerLayerDefinition(RamModel.LAYER, RamModel::layer);
            e.registerLayerDefinition(CatapultModel.LAYER, CatapultModel::layer);
            for (ShipModel.Hull hull : ShipModel.hulls()) {
                e.registerLayerDefinition(hull.layer(), () -> ShipModel.layer(hull));
            }
        });
        NeoForge.EVENT_BUS.addListener(PayloadArrived.class, ClientPayloads::onPayload);
        NeoForge.EVENT_BUS.addListener(
                ClientPlayerNetworkEvent.LoggingIn.class, e -> ARENA.onLoggedIn(Minecraft.getInstance()));
        NeoForge.EVENT_BUS.addListener(ScreenEvent.Init.Post.class, SkirmishEntry::onInit);
        NeoForge.EVENT_BUS.addListener(ScreenEvent.Init.Post.class, LobbyEntry::onInit);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            ClientLobby.clear();
            RTS.disconnected(); // save under the old confirmed scope before clearing private state
            match = null;
            blockClasses = null;
            matchEpoch = 0;
            PRESENTATION.clear();
            TEAM_PINGS.clear();
            resources = List.of();
            state = null;
            DEBUG.reset();
            MODEL.clear();
            ARCS.clear();
        });
        NeoForge.EVENT_BUS.addListener(RenderLevelStageEvent.class, new ShotArcRenderer(ARCS)::render);
        NeoForge.EVENT_BUS.addListener(RenderLevelStageEvent.class, TeamPingRenderer::render);
        NeoForge.EVENT_BUS.addListener(RenderLevelStageEvent.class, RelicRenderer::render);
        new DebugOverlayHost(modBus, DEBUG);
        RTS.register(modBus);
        HUD.register(modBus); // after RTS mode: its tick builds from the tick RTS mode just ran
        NightTint.register(modBus); // MATCH-16: the fallback night, below every other layer
        FAR.register();
        SHROUD.register();
        BorderRenderer.register();
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, e -> LOD.frame());
        BARS.register();
    }

    /** The borders' second dirty pass (TERR-03). */
    public static BorderEcho borderEcho() {
        return BORDER_ECHO;
    }

    /** The client's replay-archive locks, for reading archives at the menu (no server running). */
    public static ReplayFiles replayFiles() {
        return REPLAY_FILES;
    }

    /** The fog shroud (FOW-07); the client thread's only. */
    public static ShroudRenderer shroud() {
        return SHROUD;
    }

    /** Opens or creates the skirmish arena world (MATCH-14). */
    public static ArenaWorldLauncher arena() {
        return ARENA;
    }

    /** The bodies' level of detail on this client (M4 T3). */
    public static UnitLod unitLod() {
        return LOD;
    }

    /** What replication told this client of its match (NET-08); the client thread's only. */
    public static ClientMatchModel model() {
        return MODEL;
    }

    /** The match's sounds (AUD-01); the client thread's only. */
    public static FxPlayer sounds() {
        return SOUNDS;
    }

    /** The health bars (CMB-06). */
    public static HealthBarOverlay healthBars() {
        return BARS;
    }

    /** The far-unit markers (NET-08). */
    public static FarMarkers farMarkers() {
        return FAR;
    }

    /** The RTS HUD (UI-02); the client thread's only. */
    public static RtsHud hud() {
        return HUD;
    }

    /** RTS mode on this client (CAM-02, CAM-04); the client thread's only. */
    public static RtsMode rts() {
        return RTS;
    }

    /** The developer overlay's state (PATH-10); the client thread's only. */
    public static ClientDebugState debug() {
        return DEBUG;
    }

    public static @Nullable MatchJoin match() {
        return match;
    }

    public static long epoch() {
        return matchEpoch;
    }

    public static void match(MatchJoin join) {
        match(matchEpoch, join);
    }

    public static void match(long epoch, MatchJoin join) {
        RTS.confirmed(epoch, join);
        matchEpoch = epoch;
        MODEL.clear();
        state = null;
        DEBUG.reset();
        match = join;
        PRESENTATION.joined(join.matchId(), join.factions());
        TEAM_PINGS.join(epoch, join);
        ARCS.joined(join.matchId());
        resources = resources(join);
    }

    /**
     * Faction {@code faction}'s civilisation as the joined match lists it (CIV-01), from the client's copy of the set;
     * the default's when the match lists none; null when the set lacks it (a stale copy: the roster is then not narrowed).
     */
    public static @Nullable CivDef civ(int faction) {
        MatchJoin join = match;
        TemplateSet set = templates;
        return set.civ(join == null ? CivId.DEFAULT : join.civ(faction));
    }

    /** The viewer's civilisation; the default's before the first {@code faction_state}. */
    public static @Nullable CivDef viewerCiv() {
        FactionState f = MODEL.faction();
        return civ(f == null ? 0 : f.faction());
    }

    /**
     * The viewer's civilisation's rule seams, made by the core's catalogue (CIV-05): the placement preview and the
     * resource bar run the same rules as the server. Cached for the civilisation it was made from.
     */
    public static CivRules viewerRules() {
        CivDef civ = viewerCiv();
        RulesCache cached = rules;
        if (cached == null || !java.util.Objects.equals(cached.civ(), civ)) {
            cached = new RulesCache(civ, ViewerRules.resolve(RuleCatalogue.DEFAULT, civ, LOG::warn));
            rules = cached;
        }
        return cached.rules();
    }

    private record RulesCache(@Nullable CivDef civ, CivRules rules) {}

    /** The class token of faction {@code faction}'s centres, from its civilisation (CIV-01). */
    public static String centreClass(int faction) {
        CivDef civ = civ(faction);
        return civ == null ? CivDef.DEFAULT_CENTRE_CLASS : civ.centreClass();
    }

    public static TeamPingModel teamPings() {
        return TEAM_PINGS;
    }

    public static @Nullable MatchPresentation presentation() {
        return PRESENTATION.view();
    }

    public static void presentation(MatchPresentation frame) {
        PRESENTATION.accept(frame);
    }

    /** Accessibility palette mode from {@link StrategosClientConfig}, defaulting before config loads. */
    public static PaletteMode paletteMode() {
        return StrategosClientConfig.SPEC.isLoaded()
                ? StrategosClientConfig.INSTANCE.paletteMode.get()
                : PaletteMode.DEFAULT;
    }

    /** HUD scale factor from {@link StrategosClientConfig}, defaulting to {@code 1.0} before config loads. */
    public static double hudScale() {
        return StrategosClientConfig.SPEC.isLoaded() ? StrategosClientConfig.INSTANCE.hudScale.get() : 1.0;
    }

    public static int colour(int faction) {
        return PRESENTATION.palette().colour(faction, paletteMode());
    }

    public static FactionPalette palette(int matchId) {
        MatchJoin joined = match;
        return joined != null && joined.matchId() == matchId ? PRESENTATION.palette() : LEGACY_PALETTE;
    }

    /** A permission update changes neither the joined world nor its private primary perspective. */
    public static void authority(PlayerAuthority authority) {
        MatchJoin joined = match;
        if (joined != null) {
            MatchJoin current = joined.withAuthority(authority);
            match = current;
            TEAM_PINGS.authority(current.authority());
        }
    }

    /** The joined match's resources in their order, from the rules it was joined with; empty before a join. */
    public static List<String> resources() {
        return resources;
    }

    private static List<String> resources(MatchJoin join) {
        try {
            MatchRules rules = MatchRules.CODEC
                    .parse(JsonOps.INSTANCE, JsonParser.parseString(join.rules()))
                    .getOrThrow();
            return rules.economy().resources().stream().map(ResourceDef::id).toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    public static @Nullable MatchStateMsg state() {
        return state;
    }

    /** Faction {@code faction}'s equipment tiers as the last {@code match_state} said (TECH-03); the starting gear before one. */
    public static FactionLook looks(int faction) {
        MatchStateMsg current = state;
        return current != null && faction >= 0 && faction < current.looks().size()
                ? current.looks().get(faction)
                : FactionLook.BASE;
    }

    public static void state(MatchStateMsg update) {
        state = update;
        MatchJoin joined = match;
        if (joined != null) MODEL.accept(update, joined.matchId());
        if (update.lifecycle() == MatchStateMsg.Lifecycle.ENDED
                || update.lifecycle() == MatchStateMsg.Lifecycle.FAULTED
                || update.lifecycle() == MatchStateMsg.Lifecycle.DISPOSED) {
            TEAM_PINGS.clear();
        }
        if (update.lifecycle() == MatchStateMsg.Lifecycle.ENDED) {
            ARCS.clear();
        }
    }

    /** The server's template set as this client decoded it (DATA-03); the bundled one before the first arrives. */
    public static TemplateSet templates() {
        return templates;
    }

    public static void templates(TemplateSet set) {
        templates = set;
    }
}
