package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitPopovers;
import io.github.watdafawx.foxui.KitPreferences;
import io.github.watdafawx.foxui.KitScalePrefs;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.shapewright.config.ClientConfig;

import java.nio.file.Path;

/**
 * This mod's side of Fox UI: where the GUI choices are stored, and the instance its popovers (the display cog) run through.
 * {@code MixinKitScreen}, {@code MixinMouseHandler}, {@code MixinKeyboardHandler} and {@code MixinMinecraft} feed it, so NeoForge
 * and Fabric share one path.
 */
public final class ShapeKit {
    public static final KitPopovers POPOVERS = new KitPopovers();

    private static final KitScalePrefs SCALES = new KitScalePrefs(Path.of("config", "shapewright-screen-scale.properties"),
            "Shapewright: GUI scale per screen (0 = game, -1 = auto, n = fixed) and window sizes (window.<screen>)");

    /** Theme and glass live in the client config. It is also loaded on a server, so it keeps {@link KitThemeMode}, not Fox UI's type. */
    public static final KitPreferences PREFS = new KitPreferences() {
        @Override
        public GuiKitTheme.Mode themeMode() {
            return GuiKitTheme.Mode.valueOf(ClientConfig.INSTANCE.getGuiTheme().name());
        }

        @Override
        public void saveThemeMode(GuiKitTheme.Mode mode) {
            ClientConfig.INSTANCE.setGuiTheme(KitThemeMode.valueOf(mode.name()));
            ClientConfig.INSTANCE.save();
        }

        @Override
        public boolean glass() {
            return ClientConfig.INSTANCE.getGuiGlass();
        }

        @Override
        public void saveGlass(boolean glass) {
            ClientConfig.INSTANCE.setGuiGlass(glass);
            ClientConfig.INSTANCE.save();
        }

        @Override
        public int scale(String key) {
            return SCALES.get(key);
        }

        @Override
        public void saveScale(String key, int saved) {
            SCALES.set(key, saved);
        }
    };

    /** Where a screen's resizable window keeps its size. */
    public static ResizableBox.Memory windowSize(String key) {
        return ResizableBox.Memory.of(SCALES, key);
    }

    private ShapeKit() {
    }
}
