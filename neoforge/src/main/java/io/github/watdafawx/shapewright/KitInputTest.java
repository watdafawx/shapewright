package io.github.watdafawx.shapewright;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitDisplayMenu;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.menu.RandomizerMenu;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.ModifiersScreen;
import io.github.watdafawx.shapewright.screen.RandomizerScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.function.Supplier;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * The display cog under real input: every press, move, release, scroll and key enters Minecraft's own mouse and keyboard handlers,
 * where GLFW's do, so the mixins that route them to the popovers are part of the check. Also that the choices saved in the config
 * files are the ones used. {@code -Pebonly=kit-input} runs it.
 */
final class KitInputTest {
    private static final Path SCALE_FILE = Path.of("config", "shapewright-screen-scale.properties");

    private KitInputTest() {}

    /** A screen that counts what reaches it. */
    private static final class Probe extends Screen implements KitScaled {
        private static int saved;
        private static final KitScaleBinding SCALE = KitScaleBinding.of(() -> saved, v -> saved = v, (w, h) -> 1, 6);
        private int presses, releases, drags, scrolls;

        Probe() {
            super(Component.literal("Probe"));
        }

        @Override
        public KitScaleBinding scaleBinding() {
            return SCALE;
        }

        @Override
        protected void init() {
            addRenderableWidget(KitUi.display(this, SCALE).trigger(width - 22, 6));
        }

        @Override
        public boolean mouseClicked(double x, double y, int button) {
            presses++;
            return super.mouseClicked(x, y, button);
        }

        @Override
        public boolean mouseReleased(double x, double y, int button) {
            releases++;
            return super.mouseReleased(x, y, button);
        }

        @Override
        public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
            drags++;
            return super.mouseDragged(x, y, button, dx, dy);
        }

        @Override
        public boolean mouseScrolled(double x, double y, double sx, double sy) {
            scrolls++;
            return true;
        }

        String counts() {
            return presses + " presses, " + releases + " releases, " + drags + " drags, " + scrolls + " scrolls";
        }
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("kit-input");
        int[] gameScale = {0};
        GuiKitTheme.Mode[] mode = {null};
        boolean[] glass = {false};
        List<String> found = new ArrayList<>();

        // Before anything is saved by this run: what an older version left in the config folder is what the kit uses
        seq.check("kit-saved-choices", KitInputTest::savedProblems)
                .run(() -> {
                    mode[0] = ShapeKit.PREFS.themeMode();
                    glass[0] = ShapeKit.PREFS.glass();
                    gameScale[0] = mc().options.guiScale().get();
                    mc().getWindow().setWindowed(1920, 1080);
                    mc().options.guiScale().set(3);
                    mc().resizeDisplay();
                    mc().setScreen(new ModifiersScreen());
                }).waitTicks(8)
                .check("kit-saved-scale-applies", () -> scaleIs(ShapeKit.PREFS.scale("modifiers")))
                .run(() -> mc().setScreen(null)).waitTicks(4)
                .check("kit-game-scale-back", () -> scaleIs(0));

        // The popover's own clicks, drags and scrolls stay away from the screen
        seq.run(() -> {
            Probe.saved = 0;
            mc().setScreen(new Probe());
        }).waitTicks(6);
        act(seq, "kit-cog-click", found, () -> {
            click(menu().devTrigger());
            Probe p = (Probe) screen();
            want(found, menu().popover.isOpen(), "a click on the cog did not open its popover");
            want(found, p.presses == 1, "the click on the cog: " + p.counts());
        });
        act(seq, "kit-slider-drag", found, () -> {
            Probe p = (Probe) screen();
            KitDisplayMenu before = menu();
            KitTrackSlider slider = before.devScaleSlider();
            double y = slider.getY() + slider.getHeight() / 2.0, left = slider.getX(), w = slider.getWidth();
            String counts = p.counts();
            button(left + w - 2, y, 0, 1);
            int pressed = slider.value();
            move(left + w * 0.6, y);
            int half = slider.value();
            move(left + w * 0.3, y);
            int dragged = slider.value();
            want(found, half < pressed && dragged < half, "the slider did not follow the drag: " + pressed + ", " + half + ", " + dragged);
            want(found, Probe.saved == 0, "the scale was saved while the slider was still held: " + Probe.saved);
            button(left + w * 0.3, y, 0, 0);
            want(found, KitDisplayMenu.stepOf(Probe.saved) == dragged, "released on step " + dragged + " but saved " + Probe.saved);
            want(found, p.counts().equals(counts), "the drag in the popover reached the screen: " + counts + " -> " + p.counts());
            want(found, menu() != before, "the screen was not rebuilt at the new scale");
            want(found, menu().popover.isOpen(), "the popover did not reopen after the scale change");
            found.addAll(scaleIs(Probe.saved));
        });
        act(seq, "kit-theme-and-glass-click", found, () -> {
            for (int which : new int[]{0, 1}) {
                click(menu().devThemeButtons().get(which));
                want(found, KitTheme.dark() == (which == 1), "the click on " + (which == 1 ? "Dark" : "Light") + " did not switch the theme");
            }
            GuiKitTheme.Mode themed = ShapeKit.PREFS.themeMode();
            for (int i = 0; i < 2; i++) {
                boolean was = KitTheme.glass();
                click(menu().devGlass());
                want(found, KitTheme.glass() != was, "the click on Frosted Glass did not switch it");
                want(found, ShapeKit.PREFS.themeMode() == themed, "switching glass changed the theme to " + ShapeKit.PREFS.themeMode());
            }
            want(found, menu().popover.isOpen(), "the popover closed on a click inside it");
        });
        act(seq, "kit-closing-click", found, () -> {
            Probe p = (Probe) screen();
            String counts = p.counts();
            scroll(20, 100, 1);
            want(found, p.counts().equals(counts), "a scroll under the open popover reached the screen");
            button(20, 100, 0, 1);
            want(found, !menu().popover.isOpen(), "a click outside did not close the popover");
            move(60, 120);
            button(60, 120, 0, 0);
            want(found, p.counts().equals(counts), "the click that closed the popover reached the screen: " + counts + " -> " + p.counts());
            // and nothing is left behind: the next click, drag and scroll are the screen's
            int presses = p.presses, releases = p.releases, drags = p.drags, scrolls = p.scrolls;
            button(20, 100, 0, 1);
            move(60, 120);
            button(60, 120, 0, 0);
            scroll(20, 100, 1);
            want(found, p.presses == presses + 1 && p.releases == releases + 1 && p.drags == drags + 1 && p.scrolls == scrolls + 1,
                    "after it, the screen did not get its own click, drag and scroll: " + p.counts());
        });
        act(seq, "kit-esc", found, () -> {
            Screen s = screen();
            click(menu().devTrigger());
            want(found, menu().popover.isOpen(), "the cog did not open again");
            key(GLFW.GLFW_KEY_ESCAPE);
            want(found, screen() == s && !menu().popover.isOpen(), "Esc must close the popover and leave the screen");
            key(GLFW.GLFW_KEY_ESCAPE);
            want(found, screen() == null, "the second Esc did not close the screen");
        });

        // owo keeps its widgets when a screen is shown again, others are rebuilt: the cog must work after a sub-screen in both
        for (Supplier<Screen> make : List.<Supplier<Screen>>of(ShapeGeneratorScreen::new, UndoHistoryScreen::new, ModifiersScreen::new)) {
            Screen[] first = {null};
            String[] name = {""};
            seq.run(() -> {
                first[0] = make.get();
                name[0] = first[0].getClass().getSimpleName();
                mc().setScreen(first[0]);
            }).waitTicks(8).run(() -> {
                click(menu().devTrigger());
                mc().setScreen(new BlockPickerScreen(first[0], Component.literal("Pick"), i -> {}));
            }).waitTicks(8).run(() -> {
                want(found, ShapeKit.POPOVERS.menu(first[0]) == null, name[0] + " is still held after another screen opened over it");
                mc().setScreen(first[0]);
            }).waitTicks(8);
            seq.run(() -> {
                if (menu() == null) {
                    found.add(name[0] + " has no cog when it is shown again");
                    return;
                }
                if (menu().popover.isOpen()) key(GLFW.GLFW_KEY_ESCAPE);
                click(menu().devTrigger());
                want(found, menu().popover.isOpen(), name[0] + ": the cog does not open when the screen is shown again");
            }).waitTicks(4).run(() -> {
                var cog = menu().devTrigger();
                var pop = menu().popover;
                want(found, Math.abs(pop.getY() - (cog.getY() + cog.getHeight())) < 12, name[0] + ": the popover is not at the cog");
            });
        }
        seq.check("kit-cog-after-sub-screen", () -> take(found));

        // Saved to the same file and key as before
        act(seq, "kit-scale-saved", found, () -> {
            menu().devSetScaleStep(KitDisplayMenu.stepOf(2));
            want(found, "2".equals(scaleFile().getProperty("modifiers")), "modifiers is " + scaleFile().getProperty("modifiers") + " in " + SCALE_FILE);
            found.addAll(scaleIs(2));
            menu().devSetScaleStep(0);
        });

        // A container with a stack on the cursor: closing the popover beside it must not throw the stack
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.openMenu(new SimpleMenuProvider((id, inv, who) -> new RandomizerMenu(id, inv), Component.literal("Randomizer")));
            p.containerMenu.setCarried(new ItemStack(Items.DIAMOND, 7));
            p.containerMenu.broadcastFullState();
        }).waitUntil(() -> screen() instanceof RandomizerScreen s && s.getMenu().getCarried().getCount() == 7, 100, "the container did not open with the stack")
                .waitTicks(4);
        act(seq, "kit-carried-stack", found, () -> {
            click(menu().devTrigger());
            want(found, menu().popover.isOpen(), "the cog did not open over the container");
        });
        seq.run(() -> {
            button(8, 200, 0, 1);
            button(8, 200, 0, 0);
            want(found, !menu().popover.isOpen(), "a click outside did not close the popover");
        }).waitTicks(10).check("kit-carried-stack-kept", () -> {
            List<String> f = new ArrayList<>(found);
            if (!(screen() instanceof RandomizerScreen s)) return List.of("the container closed");
            int client = s.getMenu().getCarried().getCount(), server = SelfTest.onServer(p -> p.containerMenu.getCarried().getCount());
            if (client != 7 || server != 7) f.add("the held stack is " + client + " (client), " + server + " (server), not 7");
            return f;
        });

        seq.run(() -> {
            found.clear();
            mc().player.closeContainer();
            KitTheme.setGlass(glass[0]);
            KitTheme.setMode(mode[0]);
            mc().options.guiScale().set(gameScale[0]);
            mc().resizeDisplay();
        }).onServerRun(SelfTest::clearPlayer).waitTicks(4);
        return seq;
    }

    /** One step that acts at once (nothing else can move the mouse in between), then its result. */
    private static void act(SelfTest.Seq seq, String name, List<String> found, Runnable action) {
        List<String> result = new ArrayList<>();
        seq.run(() -> {
            action.run();
            result.addAll(take(found));
        }).waitTicks(4).check(name, () -> List.copyOf(result));
    }

    private static List<String> take(List<String> found) {
        List<String> out = List.copyOf(found);
        found.clear();
        return out;
    }

    private static void want(List<String> found, boolean ok, String otherwise) {
        if (!ok) found.add(otherwise);
    }

    private static KitDisplayMenu menu() {
        return ShapeKit.POPOVERS.menu(screen());
    }

    // ---- saved choices ----

    private static Properties scaleFile() {
        Properties props = new Properties();
        if (Files.isRegularFile(SCALE_FILE)) try (Reader r = Files.newBufferedReader(SCALE_FILE)) {
            props.load(r);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return props;
    }

    private static List<String> savedProblems() {
        List<String> f = new ArrayList<>();
        Properties scales = scaleFile();
        for (String key : scales.stringPropertyNames()) {
            if (ShapeKit.PREFS.scale(key) != Integer.parseInt(scales.getProperty(key)))
                f.add(key + " is saved as " + scales.getProperty(key) + " but read as " + ShapeKit.PREFS.scale(key));
        }
        JsonObject client;
        try (Reader r = Files.newBufferedReader(Path.of("config", "shapewright-client.json"))) {
            client = JsonParser.parseReader(r).getAsJsonObject();
        } catch (IOException e) {
            return List.of("cannot read the client config: " + e);
        }
        String theme = client.has("guiTheme") ? client.get("guiTheme").getAsString() : "auto";
        boolean glass = client.has("guiGlass") && client.get("guiGlass").getAsBoolean();
        if (!ShapeKit.PREFS.themeMode().name().equalsIgnoreCase(theme)) f.add("the theme is saved as " + theme + " but read as " + ShapeKit.PREFS.themeMode());
        if (KitTheme.glass() != glass) f.add("glass is saved as " + glass + " but the theme has " + KitTheme.glass());
        if (!theme.equals("auto") && KitTheme.dark() != theme.equals("dark")) f.add("the saved theme " + theme + " is not the one shown");
        SelfTest.log("    saved: theme " + theme + ", glass " + glass + ", scales " + scales);
        return f;
    }

    /** The window has the scale that belongs to a saved value (0 is the game's). */
    private static List<String> scaleIs(int saved) {
        var w = mc().getWindow();
        double want = saved < 0 ? 1 : w.calculateScale(saved == 0 ? mc().options.guiScale().get() : saved, mc().isEnforceUnicode());
        return w.getGuiScale() == want ? List.of() : List.of("the window GUI scale is " + w.getGuiScale() + ", not " + want);
    }

    // ---- input, in GUI pixels, as GLFW would deliver it ----

    private static void click(AbstractWidget w) {
        double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
        button(x, y, 0, 1);
        button(x, y, 0, 0);
    }

    private static void button(double x, double y, int button, int action) {
        place(x, y);
        call("onPress", new Class<?>[]{long.class, int.class, int.class, int.class}, mc().getWindow().getWindow(), button, action, 0);
    }

    private static void scroll(double x, double y, double amount) {
        place(x, y);
        call("onScroll", new Class<?>[]{long.class, double.class, double.class}, mc().getWindow().getWindow(), 0.0, amount);
    }

    /** Moves the cursor with whatever button is down, and lets the game deliver it as the next frame would. */
    private static void move(double x, double y) {
        var w = mc().getWindow();
        mc().setWindowActive(true); // an unattended window rarely has the focus, and vanilla ignores moves without it
        call("onMove", new Class<?>[]{long.class, double.class, double.class}, w.getWindow(),
                x * w.getScreenWidth() / w.getGuiScaledWidth(), y * w.getScreenHeight() / w.getGuiScaledHeight());
        mc().mouseHandler.handleAccumulatedMovement();
    }

    /** Puts the cursor somewhere without a move event. */
    private static void place(double x, double y) {
        var w = mc().getWindow();
        set("xpos", x * w.getScreenWidth() / w.getGuiScaledWidth());
        set("ypos", y * w.getScreenHeight() / w.getGuiScaledHeight());
        set("ignoreFirstMove", false);
    }

    private static void key(int key) {
        long window = mc().getWindow().getWindow();
        mc().keyboardHandler.keyPress(window, key, 0, 1, 0);
        mc().keyboardHandler.keyPress(window, key, 0, 0, 0);
    }

    private static void set(String field, Object value) {
        try {
            var f = MouseHandler.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(mc().mouseHandler, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void call(String name, Class<?>[] types, Object... args) {
        try {
            var m = MouseHandler.class.getDeclaredMethod(name, types);
            m.setAccessible(true);
            m.invoke(mc().mouseHandler, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }
}
