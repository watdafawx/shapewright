package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.foxui.KitTrackSlider;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * One cog button that opens a {@link KitPopover} with the "how does this screen look" settings: the theme (Auto / Light /
 * Dark), Frosted Glass on top of it, and the screen's GUI scale (Game, Auto, 1x ... Nx). Replaces a theme icon and a scale button
 * side by side.
 *
 * <p>Host screen: build it in {@code init()} and add the trigger where the old theme icon was; the popover itself is drawn
 * and fed input by {@link KitPopovers}, so nothing else is needed. The screen supplies {@code onTheme} (save the mode, reload its
 * theme, restyle) and a {@link KitScaleBinding}; a screen without a scale of its own of its kind also implements {@link KitScaled}.
 * <pre>{@code
 * display = new KitDisplayMenu(this, this::currentTheme, this::setThemeMode, binding);
 * addRenderableWidget(display.trigger(x, y));
 * }</pre>
 * Plain click opens the popover, Ctrl+click flips light/dark at once, Shift+click steps to the next GUI scale; the hover tooltip says so.
 * The scale is applied when the slider is released, not while it moves: a new scale re-lays the screen out, which would drop the
 * drag. The screen is rebuilt by that, so the popover is reopened on the new layout.
 */
public final class KitDisplayMenu {
    private static final int CONTENT_W = 150;
    private static boolean reopen;
    /** Counts built triggers, to tell whether a scale change rebuilt the screen. */
    private static int built;

    private static final java.util.Map<Screen, KitDisplayMenu> BY_SCREEN = new java.util.WeakHashMap<>();

    /** The newest cog menu built for a screen (dev checks use it to find the cog). */
    public static @org.jetbrains.annotations.Nullable KitDisplayMenu of(@org.jetbrains.annotations.Nullable Screen screen) {
        return screen == null ? null : BY_SCREEN.get(screen);
    }

    public final KitPopover popover;
    private final Screen screen;
    private final Supplier<GuiKitTheme> theme;
    private final Consumer<KitThemeMode> onTheme;
    private final KitScaleBinding binding;
    private final List<KitButton> themeButtons = new ArrayList<>();
    private final KitTrackSlider scale;
    /** Set after the popover's content renderer, which reads it; null only during construction. */
    private KitSwitch glass;
    private int extraY = 86;
    private KitIconButton trigger;
    private boolean reopenOnDraw;

    /**
     * @param onTheme called with the look the player picked (Light or Dark); the screen saves it, reloads its theme and restyles
     * @param binding where this screen keeps its GUI scale
     */
    public KitDisplayMenu(Screen screen, Supplier<GuiKitTheme> theme, Consumer<KitThemeMode> onTheme, KitScaleBinding binding) {
        this(screen, theme, onTheme, KitTheme::setGlass, binding);
    }

    /** @param onGlass called with Frosted Glass on or off; the screen saves it (the shared theme then reloads) */
    public KitDisplayMenu(Screen screen, Supplier<GuiKitTheme> theme, Consumer<KitThemeMode> onTheme, Consumer<Boolean> onGlass,
            KitScaleBinding binding) {
        this.screen = screen;
        BY_SCREEN.put(screen, this);
        this.theme = theme;
        this.onTheme = onTheme;
        this.binding = binding;

        popover = new KitPopover(theme, CONTENT_W, 0).title(Component.translatable("shapewright.display.title")).attach(screen);
        popover.content((gg, t, font, x, y, w, h, mx, my) -> {
            // Refreshed on every draw, so the buttons follow the theme however it changed.
            // Auto is not a choice here: while the mode is Auto the button for the look it currently follows is the lit one.
            boolean dark = theme.get().dark;
            themeButtons.get(0).setSelected(!dark);
            themeButtons.get(1).setSelected(dark);
            if (this.glass != null) this.glass.setOn(theme.get().glass);

            gg.drawString(font, Component.translatable("shapewright.display.theme"), x, y + 1, KitText.secondary(), false);
            gg.drawString(font, Component.translatable("shapewright.display.scale"), x, y + 52, KitText.secondary(), false);
        });

        int gap = 3;
        int bw = (CONTENT_W - gap) / 2;
        themeButtons.add(popover.add(new ThemeChoice(theme, bw, Component.translatable("shapewright.display.theme.light"), KitSprites.Icon.SUN,
                b -> onTheme.accept(KitThemeMode.LIGHT)), 0, 12));
        themeButtons.add(popover.add(new ThemeChoice(theme, CONTENT_W - bw - gap, Component.translatable("shapewright.display.theme.dark"), KitSprites.Icon.MOON,
                b -> onTheme.accept(KitThemeMode.DARK)), bw + gap, 12));

        // Frosted Glass sits right under Light / Dark: it is a look on top of either.
        glass = popover.add(new KitSwitch(theme, 0, 0, Component.translatable("shapewright.display.glass"), theme.get().glass, onGlass), 0, 35);
        glass.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("shapewright.display.glass.tip")));

        int steps = 1 + Math.min(binding.maxScale(), KitScale.windowMax());
        scale = popover.add(new KitTrackSlider(theme, 0, 0, CONTENT_W, 14, Component.empty(), 0, 0, steps, indexOf(binding.get(), steps - 1),
                "", v -> {
                }).formatter(KitDisplayMenu::stepLabel).onCommit(this::commitScale), 0, 64);
    }

    /**
     * An extra full-width button under the scale slider for a setting only this screen has (the Workbench's "Look"). It does not
     * close the popover; call {@link #keepOpenOnRebuild()} first if pressing it rebuilds the screen.
     */
    public KitButton addButton(Component label, Runnable action) {
        KitButton b = popover.add(new KitButton(theme, 0, 0, CONTENT_W, 18, label, x -> action.run()), 0, extraY);
        extraY += 22;
        return b;
    }

    /** The next screen built reopens this popover (for a button that rebuilds the screen, like a scale change does). */
    public static void keepOpenOnRebuild() {
        reopen = true;
    }

    /** The cog button; add it where the theme icon used to be. Reopens the popover if a scale change just rebuilt the screen. */
    public KitIconButton trigger(int x, int y) {
        return trigger(x, y, 16);
    }

    public KitIconButton trigger(int x, int y, int size) {
        // The glyph is 9 to 10 px in a 16 px cell; under 15 px it would crowd the button edge (always keep padding around an icon).
        size = Math.max(size, 15);
        built++;
        // The popover is (re)registered and, after a rebuild, reopened when the cog is first drawn: by then an owo screen has laid it
        // out (it is built at 0,0), and a screen that kept its widgets across a sub-screen has lost its registration.
        trigger = new KitIconButton(theme, x, y, size, KitSprites.Icon.SETTINGS, Component.translatable("shapewright.display.tip"),
                b -> press(Screen.hasControlDown(), Screen.hasShiftDown())) {
            @Override
            protected void renderWidget(net.minecraft.client.gui.GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
                KitPopovers.register(screen, popover);
                if (reopenOnDraw) {
                    reopenOnDraw = false;
                    popover.open(this, KitPopover.Side.BELOW, screen.width, screen.height);
                }
                super.renderWidget(gg, mouseX, mouseY, partialTick);
            }
        };
        // The shortcuts go in the hover tooltip; the button's own message stays the short title (narration, screen readers).
        trigger.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("shapewright.display.tip")
                .append("\n").append(Component.translatable("shapewright.display.tip.ctrl"))
                .append("\n").append(Component.translatable("shapewright.display.tip.shift"))));
        if (reopen) {
            reopen = false;
            reopenOnDraw = true;
        }
        return trigger;
    }

    /** A theme choice: the sun or moon from the theme icon sheet, then the word. */
    private static final class ThemeChoice extends KitButton {
        private final KitSprites.Icon icon;

        ThemeChoice(Supplier<GuiKitTheme> theme, int w, Component label, KitSprites.Icon icon, OnPress onPress) {
            super(theme, 0, 0, w, 18, label, false, onPress);
            this.icon = icon;
        }

        @Override
        protected void renderLabel(net.minecraft.client.gui.GuiGraphics gg, int color, int yOff) {
            GuiKitTheme t = theme();
            net.minecraft.client.gui.Font font = net.minecraft.client.Minecraft.getInstance().font;
            Component msg = getMessage();
            int iconW = 16;
            int gap = 2;
            int startX = getX() + Math.max(3, (width - iconW - gap - font.width(msg)) / 2);
            int textY = getY() + (height - 7) / 2 + yOff;
            KitSprites.drawIcon(gg, t, icon, startX, getY() + (height - 16) / 2 + yOff, color);
            GuiKitTheme.drawClippedText(gg, font, msg, startX + iconW + gap, getX() + width - 3, textY, color, t.btnShadow);
        }
    }

    /** Plain press opens the popover; Ctrl flips light/dark at once; Shift steps to the next GUI scale. */
    public void press(boolean ctrl, boolean shift) {
        if (ctrl) {
            onTheme.accept(theme.get().dark ? KitThemeMode.LIGHT : KitThemeMode.DARK);
        } else if (shift) {
            int steps = 1 + Math.min(binding.maxScale(), KitScale.windowMax());
            int next = indexOf(binding.get(), steps - 1) >= steps ? 0 : indexOf(binding.get(), steps - 1) + 1;
            scale.setValue(next);
            commitScale(next);
        } else {
            popover.toggle(trigger, KitPopover.Side.BELOW, screen.width, screen.height);
        }
    }

    // ---- scale steps: 0 = Game (saved 0), 1 = Auto (saved -1), n >= 2 = fixed (n - 1)x ----

    private static int indexOf(int saved, int maxScale) {
        if (saved == 0)
            return 0;
        if (saved == KitScale.AUTO)
            return 1;
        return Math.min(saved, maxScale) + 1;
    }

    private static int savedOf(int index) {
        return index == 0 ? 0 : index == 1 ? KitScale.AUTO : index - 1;
    }

    private static String stepLabel(int index) {
        return switch (index) {
            case 0 -> Component.translatable("shapewright.display.scale.game").getString();
            case 1 -> Component.translatable("shapewright.display.scale.auto").getString();
            default -> (index - 1) + "x";
        };
    }

    private void commitScale(int index) {
        binding.set(savedOf(index));
        int before = built;
        reopen = popover.isOpen();
        KitScale.apply();
        // apply() only rebuilds the screen when the scale really changed; otherwise nothing will consume the flag.
        if (built == before)
            reopen = false;
    }

    /** The slider step for a saved scale (0 Game, -1 Auto, n fixed). */
    public static int stepOf(int saved) {
        return indexOf(saved, MAX_STEPS);
    }

    private static final int MAX_STEPS = 8;

    // ---- hooks for dev checks ----

    /** A press of the cog with the given modifiers held, through the same handler a click reaches. */
    public void devPress(boolean ctrl, boolean shift) {
        press(ctrl, shift);
    }

    public String devScaleLabel() {
        return stepLabel(scale.value());
    }

    /** Whether the slider offers this saved scale on this window. */
    public boolean devOffers(int saved) {
        return stepOf(saved) <= 1 + Math.min(binding.maxScale(), KitScale.windowMax());
    }

    public KitIconButton devTrigger() {
        return trigger;
    }

    public List<KitButton> devThemeButtons() {
        return List.copyOf(themeButtons);
    }

    public KitTrackSlider devScaleSlider() {
        return scale;
    }

    public KitSwitch devGlassSwitch() {
        return glass;
    }

    /** Moves the scale slider to a step and runs the same commit a mouse release does. */
    public void devSetScaleStep(int index) {
        scale.setValue(index);
        commitScale(index);
    }
}
