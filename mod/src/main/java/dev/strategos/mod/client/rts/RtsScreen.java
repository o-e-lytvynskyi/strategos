package dev.strategos.mod.client.rts;

import dev.strategos.core.client.input.Action;
import dev.strategos.core.client.input.ActionContext;
import dev.strategos.core.client.input.InputState;
import dev.strategos.core.client.input.KeyCode;
import dev.strategos.core.client.input.Modifiers;
import dev.strategos.core.client.input.ScreenKeys;
import dev.strategos.core.client.pick.Picking;
import dev.strategos.core.client.replay.ReplayPlaybackController;
import dev.strategos.core.client.select.Seen;
import dev.strategos.core.client.select.Selection;
import dev.strategos.core.client.select.UnitRole;
import dev.strategos.core.protocol.BuildingState;
import dev.strategos.core.protocol.DepositState;
import dev.strategos.core.protocol.MatchControl;
import dev.strategos.core.protocol.MatchStateMsg;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.hud.RtsHud;
import dev.strategos.mod.client.net.ClientPayloads;
import dev.strategos.mod.server.net.payload.MatchControlPayload;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The RTS screen (CAM-04, ADR-0017, 04 §13.3): non-pausing and full-window, it owns every input, so vanilla's attack,
 * use, hotbar, inventory, drop, spectator menu and scroll-to-fly are inert by construction ({@code Minecraft#tick} skips
 * {@code handleKeybinds} while a screen is open). It forwards F1, F2, F3 and F11, opens chat and the command line on
 * their keys, turns Escape into "cancel, else pause", leaves RTS mode on the RTS toggle, and hands the rest to the
 * action layer; it draws nothing behind the world, only the selection box.
 */
public final class RtsScreen extends Screen {
    private static final int BOX = 0x80FFFFFF;

    private final RtsMode mode;

    /** Whether the press now held went to the HUD, so its release does too. */
    private boolean hudPress;

    RtsScreen(RtsMode mode) {
        super(Component.translatable("strategos.screen.rts"));
        this.mode = mode;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        ReplayPlaybackController playback = mode.replay();
        if (playback != null) {
            mode.drawReplayMap(graphics, width, height);
            RtsHud.drawReplayBar(graphics, RtsHud.layout().replayBar(), playback.bar());
            return;
        }
        InputState in = mode.input();
        if (in == null) {
            return;
        }
        double[] from = in.dragFrom();
        if (from.length == 2 && !mode.placement().isWall()) { // a wall's drag is its ghost, not a selection box
            int x0 = (int) Math.min(from[0], mouseX);
            int y0 = (int) Math.min(from[1], mouseY);
            int x1 = (int) Math.max(from[0], mouseX);
            int y1 = (int) Math.max(from[1], mouseY);
            graphics.renderOutline(x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0), BOX);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        Minecraft mc = Minecraft.getInstance();
        InputState in = mode.input();
        if (in == null) {
            return false;
        }
        if (mode.replay() != null) {
            if (keyCode == KeyCode.ESCAPE) {
                mode.exitReplay();
            } else {
                in.keyDown(KeyCode.key(keyCode), modifiers, Util.getMillis());
            }
            return true;
        }
        // placing a building is the placement context, however it was armed: Escape disarms it, not
        // pause
        ActionContext context = mode.placement().armed() ? ActionContext.PLACEMENT : in.context();
        switch (ScreenKeys.route(keyCode, context)) {
            case HIDE_GUI -> mc.options.hideGui = !mc.options.hideGui;
            case SCREENSHOT ->
                Screenshot.grab(
                        mc.gameDirectory,
                        mc.getMainRenderTarget(),
                        message -> mc.execute(() -> mc.gui.getChat().addMessage(message)));
            case DEBUG_SCREEN -> mc.getDebugOverlay().toggleOverlay();
            case FULLSCREEN -> {
                mc.getWindow().toggleFullScreen();
                mc.options.fullscreen().set(mc.getWindow().isFullscreen());
            }
            case CANCEL -> {
                mode.placement().cancel();
                in.context(ActionContext.RTS);
            }
            case PAUSE -> {
                if (!mode.cancelAttackGround() && !mode.standing().cancel()) { // Escape drops a targeting first
                    mc.setScreen(null);
                    mc.pauseGame(false);
                }
            }
            case ACTIONS -> {
                return actionKey(mc, in, keyCode, scanCode, modifiers);
            }
        }
        return true;
    }

    private boolean actionKey(Minecraft mc, InputState in, int keyCode, int scanCode, int modifiers) {
        if (mc.options.keyChat.matches(keyCode, scanCode)) {
            mc.setScreen(new ChatScreen(""));
            return true;
        }
        if (mc.options.keyCommand.matches(keyCode, scanCode)) {
            mc.setScreen(new ChatScreen("/"));
            return true;
        }
        if (mode.keys().mapping(Action.TOGGLE_RTS).matches(keyCode, scanCode)) {
            mode.leave();
            return true;
        }
        handle(in.keyDown(KeyCode.key(keyCode), modifiers, Util.getMillis()));
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        InputState in = mode.input();
        if (in != null) {
            in.keyUp(KeyCode.key(keyCode), modifiers);
        }
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        ReplayPlaybackController playback = mode.replay();
        if (playback != null) {
            var layout = RtsHud.layout().replayBar();
            if (button == 0 && layout.panel().contains(mouseX, mouseY)) {
                if (layout.timeline().contains(mouseX, mouseY)) {
                    playback.previewSeek(layout.fractionAt(mouseX));
                } else if (layout.play().contains(mouseX, mouseY)) {
                    playback.togglePause();
                } else if (layout.speed().contains(mouseX, mouseY)) {
                    int speed = playback.bar().speed();
                    playback.setSpeed(speed == 4 ? 1 : speed * 2);
                } else if (layout.exit().contains(mouseX, mouseY)) {
                    mode.exitReplay();
                }
            } else if (button == 2) {
                InputState in = mode.input();
                if (in != null) in.mouseDown(button, mouseX, mouseY, modifiers(), Util.getMillis());
            }
            return true;
        }
        if (StrategosClient.hud().click(mouseX, mouseY, button)) {
            hudPress = true;
            return true;
        }
        InputState in = mode.input();
        if (in != null) {
            handle(in.mouseDown(button, mouseX, mouseY, modifiers(), Util.getMillis()));
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        ReplayPlaybackController playback = mode.replay();
        if (playback != null) {
            if (button == 0 && playback.previewing()) {
                mode.commitReplaySeek(RtsHud.layout().replayBar().fractionAt(mouseX));
            } else if (button == 2) {
                InputState in = mode.input();
                if (in != null) in.mouseUp(button, mouseX, mouseY, modifiers(), Util.getMillis());
            }
            return true;
        }
        if (hudPress) {
            hudPress = false;
            return true;
        }
        InputState in = mode.input();
        if (in != null) {
            handle(in.mouseUp(button, mouseX, mouseY, modifiers(), Util.getMillis()));
        }
        return true;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        mode.cursor(mouseX, mouseY);
        InputState in = mode.input();
        if (in != null) {
            in.mouseMove(mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        ReplayPlaybackController playback = mode.replay();
        if (playback != null && button == 0 && playback.previewing()) {
            playback.previewSeek(RtsHud.layout().replayBar().fractionAt(mouseX));
        } else {
            mouseMoved(mouseX, mouseY);
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        mode.zoom(scrollY);
        return true;
    }

    /** Selection (UI-03), control groups (UI-04) and orders (UI-05). */
    private void handle(List<InputState.Event> events) {
        Selection selection = mode.selection();
        InputState keys = mode.input();
        for (InputState.Event e : events) {
            mode.fired(e.action());
            boolean shift = Modifiers.shift(e.modifiers());
            switch (e.action()) {
                case SELECT -> {
                    if (mode.fireArmed(x(e.x()), y(e.y()), shift)) {
                        // an armed ability (UNIT-10), formation march (ORD-06) or patrol or guard (ORD-07) took
                        // the
                        // click
                    } else if (!mode.placement().place(shift)) {
                        RtsMode.Pick pick = pickAt(e.x(), e.y());
                        Seen unit = RtsPicks.seenAt(pick);
                        BuildingState.Entry building = unit == null ? RtsPicks.buildingAt(pick) : null;
                        DepositState.Entry deposit =
                                unit == null && building == null && !shift ? RtsPicks.depositAt(pick) : null;
                        if (building != null) {
                            selection.clickBuilding(building.handle(), building.faction());
                        } else if (deposit != null) {
                            selection.clickDeposit(deposit.node());
                        } else if (unit != null && Modifiers.alt(e.modifiers())) {
                            selection.clickFormation(
                                    onScreen(RtsPicks.seen(mode.view())), unit, shift); // Alt: its whole formation
                        } else {
                            selection.click(unit, shift);
                        }
                    }
                }
                case SELECT_ALL_OF_TYPE -> {
                    Seen unit = RtsPicks.seenAt(pickAt(e.x(), e.y()));
                    if (unit != null) {
                        selection.allOfType(onScreen(RtsPicks.seen(mode.view())), unit, shift);
                    }
                }
                case BOX_SELECT -> {
                    if (!mode.placement().drag(pickAt(e.x(), e.y()), pickAt(e.toX(), e.toY()), shift)) {
                        selection.box(RtsPicks.seen(mode.view()), x(e.x()), y(e.y()), x(e.toX()), y(e.toY()), shift);
                    }
                }
                case ORDER_PREVIEW -> mode.preview(true);
                case ORDER_CONTEXT -> {
                    if (mode.placement().armed()) {
                        mode.placement().cancel(); // a right click while placing disarms, as in the classics
                    } else {
                        mode.order(
                                x(e.x()),
                                y(e.y()),
                                shift,
                                Modifiers.ctrl(e.modifiers()),
                                Modifiers.alt(e.modifiers()),
                                keys != null && keys.held(Action.CAPTURE));
                    }
                }
                case BUILD -> mode.placement().cycle();
                case ROTATE -> mode.placement().rotate();
                case CONTROL_GROUP_SET -> mode.groups().set(e.group(), selection);
                case CONTROL_GROUP_ADD -> mode.groups().add(e.group(), selection);
                case CONTROL_GROUP_SELECT -> mode.groups().recall(e.group(), selection);
                case CONTROL_GROUP_CENTRE -> mode.centreOn(mode.groups().members(e.group()));
                case CAMERA_CENTRE_ON_SELECTION -> mode.centreOn(selection.handles());
                case TOGGLE_FIRST_PERSON -> mode.toFirstPerson();
                case STOP -> mode.stop();
                case CARD_1,
                        CARD_2,
                        CARD_3,
                        CARD_4,
                        CARD_5,
                        CARD_6,
                        CARD_7,
                        CARD_8,
                        CARD_9,
                        CARD_10,
                        CARD_11,
                        CARD_12,
                        CARD_13,
                        CARD_14,
                        CARD_15 -> StrategosClient.hud().pressCard(e.action().cardSlot());
                case NEXT_IDLE_WORKER -> mode.hotkeys().nextIdle(UnitRole.WORKER);
                case NEXT_IDLE_SOLDIER -> mode.hotkeys().nextIdle(UnitRole.SOLDIER);
                case SELECT_ALL_SOLDIERS -> mode.hotkeys().selectAll(UnitRole.SOLDIER);
                case SELECT_ALL_WORKERS -> mode.hotkeys().selectAll(UnitRole.WORKER);
                case BACK_TO_WORK -> mode.hotkeys().backToWork();
                case GARRISON -> mode.hotkeys().garrison();
                case DELETE_SELECTED -> mode.hotkeys().delete();
                case SET_BOOKMARK_1, SET_BOOKMARK_2, SET_BOOKMARK_3, SET_BOOKMARK_4 ->
                    mode.hotkeys().setBookmark(e.action().setsBookmark());
                case JUMP_BOOKMARK_1, JUMP_BOOKMARK_2, JUMP_BOOKMARK_3, JUMP_BOOKMARK_4 ->
                    mode.hotkeys().jumpToBookmark(e.action().jumpsToBookmark());
                case JUMP_TO_ALERT -> StrategosClient.hud().jumpToAlert();
                case CONTROLS -> StrategosClient.hud().toggleControls();
                case TECH_TREE -> StrategosClient.hud().openTechTree();
                case DIPLOMACY -> StrategosClient.hud().openDiplomacy();
                case PAUSE_MATCH -> {
                    var join = StrategosClient.match();
                    if (join == null || join.slot().isAdmin()) continue;
                    MatchStateMsg state = StrategosClient.state();
                    boolean paused = state != null && state.lifecycle() == MatchStateMsg.Lifecycle.PAUSED;
                    ClientPayloads.toServer(
                            new MatchControlPayload(paused ? MatchControl.RESUME_NOW : MatchControl.PAUSE_NOW));
                }
                case SLOWER, FASTER -> {
                    var join = StrategosClient.match();
                    if (join == null || join.slot().isAdmin()) continue;
                    float now = Minecraft.getInstance().level == null
                            ? MatchControl.NORMAL
                            : Minecraft.getInstance().level.tickRateManager().tickrate() / 20;
                    float next = e.action() == Action.FASTER
                            ? (now < MatchControl.NORMAL ? MatchControl.NORMAL : MatchControl.FAST)
                            : (now > MatchControl.NORMAL ? MatchControl.NORMAL : MatchControl.SLOW);
                    ClientPayloads.toServer(new MatchControlPayload(new MatchControl(MatchControl.SPEED, next)));
                }
                default -> {}
            }
        }
    }

    private RtsMode.@Nullable Pick pickAt(double guiX, double guiY) {
        return mode.pick(x(guiX), y(guiY));
    }

    /** GUI pixels to window points. */
    private double x(double gui) {
        return Picking.toWindow(gui, width, windowWidth());
    }

    private double y(double gui) {
        return Picking.toWindow(gui, height, windowHeight());
    }

    /** The units whose feet project inside the window. */
    private static List<Seen> onScreen(List<Seen> seen) {
        double w = windowWidth();
        double h = windowHeight();
        return seen.stream()
                .filter(s -> s.feetX() >= 0 && s.feetX() <= w && s.feetY() >= 0 && s.feetY() <= h)
                .toList();
    }

    private static double windowWidth() {
        return Minecraft.getInstance().getWindow().getScreenWidth();
    }

    private static double windowHeight() {
        return Minecraft.getInstance().getWindow().getScreenHeight();
    }

    /** The modifiers held now, as GLFW's bits. */
    private static int modifiers() {
        int mods = 0;
        if (hasShiftDown()) {
            mods |= Modifiers.SHIFT;
        }
        if (hasControlDown()) {
            mods |= Modifiers.CTRL;
        }
        if (hasAltDown()) {
            mods |= Modifiers.ALT;
        }
        return mods;
    }
}
