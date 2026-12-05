package dev.strategos.devtools;

import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.mod.client.menu.SkirmishScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.TitleScreen;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * M11's goldens (T19, AI-15.3): the skirmish setup screen once per computer level, each with its disclosure list beside
 * the selector (the open penalties, and the top level's bonus). The screen is opened over the flat world with the GUI
 * hidden and the cursor in a corner, no widget focused (a focused field blinks its caret); the level is chosen by
 * pressing the level selector as a player would, so the screen's own state, not a copy, drives the list. Each level is
 * shot twice, ten ticks apart, the second as {@code <name>_2}. Frames: {@code setup_very_easy}, {@code setup_easy},
 * {@code setup_normal}, {@code setup_hard}, {@code setup_very_hard}.
 */
final class M11GoldensScenario implements Scenario {
    private static final int SETTLE = 20;
    private static final int BETWEEN = 10;
    private static final int LIMIT = 600;

    private final StringBuilder failures = new StringBuilder();
    private int at = -1;
    private int wait;
    private boolean second;

    @Override
    public String name() {
        return "m11_goldens";
    }

    @Override
    public boolean tick(Minecraft mc, ScenarioContext ctx, int tick) {
        GLFW.glfwSetCursorPos(mc.getWindow().getWindow(), 4.0, 4.0);
        if (ctx.captureName != null) {
            return false;
        }
        if (tick > LIMIT * 4) {
            return fail(ctx, "stuck at level " + at);
        }
        if (at < 0) {
            if (tick >= 40 && mc.level != null && mc.levelRenderer.hasRenderedAllSections()) {
                mc.options.hideGui = true;
                mc.setScreen(new SkirmishScreen(new TitleScreen()));
                at = 0;
                wait = SETTLE;
            }
            return false;
        }
        if (wait-- > 0) {
            return false;
        }
        SkirmishSetup.Level[] levels = SkirmishSetup.Level.values();
        if (at >= levels.length) {
            mc.setScreen(null);
            mc.options.hideGui = false;
            ctx.result.addProperty("levels", levels.length);
            return done(ctx);
        }
        String name = "setup_" + levels[at].name().toLowerCase(java.util.Locale.ROOT);
        if (second) {
            ctx.capture(name + "_2");
            second = false;
            at++;
            wait = 0;
            return false;
        }
        CycleButton<?> selector = levelSelector(mc);
        if (selector == null) {
            return fail(ctx, "no level selector on the setup screen");
        }
        int presses = 0;
        while (selector.getValue() != levels[at] && presses++ <= levels.length) {
            selector.onPress();
        }
        if (selector.getValue() != levels[at]) {
            return fail(ctx, "the selector never reached " + levels[at]);
        }
        mc.screen.setFocused(null);
        ctx.capture(name);
        second = true;
        wait = BETWEEN;
        return false;
    }

    private static @Nullable CycleButton<?> levelSelector(Minecraft mc) {
        if (mc.screen == null) {
            return null;
        }
        for (var child : mc.screen.children()) {
            if (child instanceof CycleButton<?> b && b.getValue() instanceof SkirmishSetup.Level) {
                return b;
            }
        }
        return null;
    }

    private boolean fail(ScenarioContext ctx, String why) {
        failures.append(why);
        return done(ctx);
    }

    private boolean done(ScenarioContext ctx) {
        String f = failures.toString();
        if (!f.isEmpty()) {
            ctx.result.addProperty("failures", f);
        }
        ctx.result.addProperty("ok", f.isEmpty());
        return true;
    }
}
