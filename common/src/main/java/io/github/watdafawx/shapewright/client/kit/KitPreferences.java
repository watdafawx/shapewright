package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;

/** Keep theme and scale choices local to this mod. */
public final class KitPreferences {
    private KitPreferences() {}

    public static KitThemeMode savedMode() {
        return io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.getGuiTheme();
    }

    public static void saveMode(KitThemeMode mode) {
        var cfg = io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE;
        cfg.setGuiTheme(mode);
        cfg.save();
    }

    /** Frosted Glass (translucent surfaces), on top of Light or Dark. */
    public static boolean savedGlass() {
        return io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.getGuiGlass();
    }

    public static void saveGlass(boolean glass) {
        var cfg = io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE;
        cfg.setGuiGlass(glass);
        cfg.save();
    }

    public static GuiKitTheme load() {
        return load(savedMode(), savedGlass());
    }

    public static GuiKitTheme load(KitThemeMode mode) {
        return load(mode, savedGlass());
    }

    public static GuiKitTheme load(KitThemeMode mode, boolean glass) {
        return GuiKitTheme.load(GuiKitTheme.Mode.valueOf(mode.name()), glass);
    }
}
