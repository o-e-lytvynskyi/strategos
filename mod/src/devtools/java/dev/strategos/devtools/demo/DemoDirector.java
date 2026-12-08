package dev.strategos.devtools.demo;

import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Runs the chosen chapters one after another, from the server's tick: each on the next plot, the player moved there
 * first so its chunks load, then its script a step at a time; its match is disposed after it, failed or not. The log
 * carries {@code DEMO start}, {@code DEMO say} and {@code DEMO end} lines for a narrator. The client side reads
 * {@link #look()} for the camera and {@link #finished()} for the end.
 */
public final class DemoDirector {
    private static final Logger LOG = LogUtils.getLogger();
    /** Ticks on a new plot before its setup: the player's chunks there load and send. */
    private static final int ARRIVE = 60;

    private static final String STOP_REASON = "server stopped during the chapter";

    private static volatile DemoScript.@Nullable Look look;
    private static volatile DemoScript.@Nullable HudStyle hudStyle;
    private static final AtomicLong LOOKS = new AtomicLong();
    private static volatile boolean viewerAway;
    private static final AtomicLong SAYS = new AtomicLong();

    /** The live resource boundary where the client scenario asks the server to stop. */
    public enum AbortAt {
        NONE,
        GENERATION,
        IMPORT;

        /** Whether the observed stop matches the requested abort and ended only River for that reason. */
        public boolean acceptsStop(AbortAt stoppedAt, List<String> shown, List<String> failures) {
            return this != NONE
                    && this == stoppedAt
                    && shown.isEmpty()
                    && failures.equals(List.of("river: " + STOP_REASON));
        }
    }

    private final MinecraftServer server;
    private final ServerPlayer player;
    private final List<DemoChapter> chapters;
    private final AbortAt abortAt;
    private final Consumer<ServerTickEvent.Post> tickListener = this::onTick;
    private final Consumer<ServerStoppingEvent> stoppingListener = this::onStopping;
    private final List<String> failures = new ArrayList<>();
    private final List<String> shown = new ArrayList<>();
    private int next;
    private @Nullable DemoChapter chapter;
    private @Nullable DemoStage stage;
    private List<DemoScript.Step> steps = List.of();
    private int step;
    private int inStep;
    private int arriving;
    private volatile boolean finished;
    private volatile boolean abortReady;
    private volatile boolean abortBoundaryAtStop;
    private volatile AbortAt verifiedAbortAt = AbortAt.NONE;

    public DemoDirector(MinecraftServer server, ServerPlayer player, List<DemoChapter> chapters, AbortAt abortAt) {
        this.server = server;
        this.player = player;
        this.chapters = List.copyOf(chapters);
        this.abortAt = abortAt;
    }

    /** Starts the show: it runs off the server's ticks. */
    public void start() {
        player.setGameMode(GameType.SPECTATOR);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, tickListener);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ServerStoppingEvent.class, stoppingListener);
    }

    public boolean finished() {
        return finished;
    }

    public boolean abortReady() {
        return abortReady;
    }

    public boolean abortBoundaryAtStop() {
        return abortBoundaryAtStop;
    }

    public AbortAt verifiedAbortAt() {
        return verifiedAbortAt;
    }

    public List<String> failures() {
        return List.copyOf(failures);
    }

    public List<String> shown() {
        return List.copyOf(shown);
    }

    /** The camera the script asks for last, and how many it asked for so far. */
    public static DemoScript.@Nullable Look look() {
        return look;
    }

    public static long lookSeq() {
        return LOOKS.get();
    }

    /** The temporary HUD style requested by the active chapter. */
    public static DemoScript.@Nullable HudStyle hudStyle() {
        return hudStyle;
    }

    static void hudStyle(DemoScript.HudStyle style) {
        hudStyle = style;
    }

    /**
     * Whether the script sent the viewer away from its match (M13's march): the demo client then leaves RTS mode and
     * does not enter it again until the script brings the viewer back, so the RTS camera does not pull it home.
     */
    public static boolean viewerAway() {
        return viewerAway;
    }

    static void viewerAway(boolean away) {
        viewerAway = away;
    }

    /** How many lines the show has said so far. */
    public static long says() {
        return SAYS.get();
    }

    static void look(DemoScript.Look l) {
        look = l;
        LOOKS.incrementAndGet();
    }

    /** A line under the screen's middle, and in the log. */
    static void say(Stage stage, String line) {
        LOG.info("DEMO say {}", line);
        SAYS.incrementAndGet();
        stage.command("title @a times 5 80 15");
        stage.command("title @a subtitle " + new JsonPrimitive(line));
        stage.command("title @a title \"\"");
    }

    private void onTick(ServerTickEvent.Post event) {
        if (event.getServer() != server || finished || abortReady) {
            return;
        }
        if (chapter == null) {
            begin();
            return;
        }
        DemoStage s = stage;
        if (s == null) {
            return;
        }
        if (arriving > 0) {
            arriving--;
            return;
        }
        try {
            if (step >= steps.size()) {
                end(null, false);
            } else if (steps.get(step).tick(s, inStep++)) {
                step++;
                inStep = 0;
            }
            if (atAbortBoundary(s)) {
                if (abortAt == AbortAt.IMPORT) {
                    // The level tick cannot flush import writes while frozen, so this stays PREPARING.
                    server.tickRateManager().setFrozen(true);
                }
                abortReady = true;
            }
        } catch (RuntimeException e) {
            LOG.warn("DEMO chapter {} failed; {}", chapter.id(), describe(s), e);
            end(e.getMessage() == null ? e.toString() : e.getMessage(), false);
        }
    }

    private boolean atAbortBoundary(DemoStage s) {
        return switch (abortAt) {
            case NONE -> false;
            case GENERATION -> s.generationBlocked();
            case IMPORT -> s.matchImporting();
        };
    }

    private void onStopping(ServerStoppingEvent event) {
        if (event.getServer() != server) {
            return;
        }
        try {
            DemoStage active = stage;
            abortBoundaryAtStop = abortReady && active != null && atAbortBoundary(active);
            boolean cleaned = end(STOP_REASON, true);
            if (abortBoundaryAtStop && cleaned) {
                verifiedAbortAt = abortAt;
            }
        } finally {
            finish();
        }
    }

    private void finish() {
        NeoForge.EVENT_BUS.unregister(tickListener);
        NeoForge.EVENT_BUS.unregister(stoppingListener);
        finished = true;
        LOG.info("DEMO finished: {} shown, {} failed", shown.size(), failures.size());
    }

    private static String describe(DemoStage s) {
        try {
            return s.describe();
        } catch (RuntimeException e) {
            return "cannot describe: " + e;
        }
    }

    private void begin() {
        if (next >= chapters.size()) {
            finish();
            return;
        }
        DemoChapter c = chapters.get(next);
        DemoStage s = new DemoStage(server, player, next, abortAt == AbortAt.GENERATION);
        next++;
        chapter = c;
        stage = s;
        DemoScript script = new DemoScript();
        c.script(script);
        steps = script.steps;
        step = 0;
        inStep = 0;
        arriving = ARRIVE;
        LOG.info("DEMO start {} {}/{}: {}", c.id(), next, chapters.size(), c.title());
        s.command("title @a times 10 60 20");
        s.command("title @a subtitle " + new JsonPrimitive(next + " / " + chapters.size()));
        s.command("title @a title " + new JsonPrimitive(c.title()));
        player.teleportTo(
                s.level(), s.centre().getX() + 0.5, s.floor() + 40, s.centre().getZ() - 30.5, 0, 50);
        look(new DemoScript.Look(s.centre().getX() + 0.5, s.centre().getZ() + 0.5, 60));
    }

    private boolean end(@Nullable String failure, boolean stopping) {
        DemoChapter c = chapter;
        DemoStage s = stage;
        if (c == null || s == null) {
            return false;
        }
        hudStyle = null;
        RuntimeException cleanup = null;
        if (!stopping) {
            try {
                s.command("tick sprint stop");
                s.command("tick unfreeze");
            } catch (RuntimeException e) {
                cleanup = e;
            }
        }
        viewerAway = false;
        try {
            s.dispose(!stopping);
        } catch (RuntimeException e) {
            if (cleanup == null) {
                cleanup = e;
            } else {
                cleanup.addSuppressed(e);
            }
        }
        if (cleanup != null) {
            LOG.warn("DEMO chapter {} cleanup failed", c.id(), cleanup);
            String detail = "cleanup failed: " + cleanup;
            failure = failure == null ? detail : failure + "; " + detail;
        }
        if (failure == null) {
            shown.add(c.id());
            try {
                DemoCatalog.markSeen(DemoCatalog.seenFile(), c);
            } catch (RuntimeException e) {
                LOG.warn("DEMO cannot mark {} seen", c.id(), e);
            }
            LOG.info("DEMO end {} ok", c.id());
        } else {
            failures.add(c.id() + ": " + failure);
            LOG.info("DEMO end {} failed: {}", c.id(), failure);
        }
        chapter = null;
        stage = null;
        return cleanup == null;
    }
}
