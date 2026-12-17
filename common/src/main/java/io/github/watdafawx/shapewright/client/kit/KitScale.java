package io.github.watdafawx.shapewright.client.kit;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * A GUI scale per screen that is separate from the game's. Minecraft keeps one scale on the window, so this swaps it while a
 * {@link KitScaled} screen is open: {@link #onOpening} runs before the new screen lays itself out (so it starts at the right size)
 * and puts the game's scale back on the way out; {@link #onTick} covers a window resize or an options change, which reset the
 * scale underneath the screen. Both are called from {@code MixinMinecraft}, so the same code runs on every loader.
 *
 * <p>Saved values: {@code 0} follows the game, {@link #AUTO} picks the largest scale that leaves the screen its
 * {@link KitScaleBinding#autoScale fit size}, {@code n} is a fixed scale (the window still caps it, like the vanilla option).
 */
public final class KitScale {
    public static final int AUTO = -1;

    private KitScale() {
    }

    /** What the window's scale should be for the given screen. */
    private static double target(Minecraft mc, Screen s) {
        Window w = mc.getWindow();
        if (s instanceof KitScaled ks) {
            KitScaleBinding binding = ks.scaleBinding();
            int pref = binding.get();
            if (pref == AUTO)
                return binding.autoScale(w.getWidth(), w.getHeight());
            if (pref > 0)
                return w.calculateScale(pref, mc.isEnforceUnicode());
        }
        return w.calculateScale(mc.options.guiScale().get(), mc.isEnforceUnicode());
    }

    /** Called before a screen is opened (or closed, with {@code null}). */
    public static void onOpening(Screen next) {
        Minecraft mc = Minecraft.getInstance();
        Window w = mc.getWindow();
        double want = target(mc, next);
        if (w.getGuiScale() != want)
            w.setGuiScale(want);
    }

    /** Called every client tick. */
    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        Window w = mc.getWindow();
        if (s == null) {
            // Closing to the world fires no resize, so the HUD would keep the screen's scale until the window changed.
            if (w.getGuiScale() != target(mc, null))
                mc.resizeDisplay();
            return;
        }
        if (!(s instanceof KitScaled))
            return;

        double want = target(mc, s);
        if (w.getGuiScale() != want) {
            w.setGuiScale(want);
            s.resize(mc, w.getGuiScaledWidth(), w.getGuiScaledHeight());
        }
    }

    /** Applies the open screen's scale at once (after the player changed it). */
    public static void apply() {
        Minecraft mc = Minecraft.getInstance();
        Screen s = mc.screen;
        if (s == null)
            return;

        Window w = mc.getWindow();
        double want = target(mc, s);
        if (w.getGuiScale() != want) {
            w.setGuiScale(want);
            s.resize(mc, w.getGuiScaledWidth(), w.getGuiScaledHeight());
        }
    }

    /** Largest whole scale with at least {@code fitW} x {@code fitH} GUI pixels; never below 1. */
    public static int autoScale(int framebufferW, int framebufferH, int fitW, int fitH) {
        int s = 1;
        while (s < 8 && framebufferW / (s + 1) >= fitW && framebufferH / (s + 1) >= fitH)
            s++;
        return s;
    }

    /** The largest scale the window allows (what the vanilla option calls Auto). */
    public static int windowMax() {
        Minecraft mc = Minecraft.getInstance();
        return mc.getWindow().calculateScale(0, mc.isEnforceUnicode());
    }

    /** The scale Auto would pick for this window and fit size. */
    public static int autoFor(int fitW, int fitH) {
        Window w = Minecraft.getInstance().getWindow();
        return autoScale(w.getWidth(), w.getHeight(), fitW, fitH);
    }
}
