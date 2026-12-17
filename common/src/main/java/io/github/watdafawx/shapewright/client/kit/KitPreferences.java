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

    public static GuiKitTheme load() {
        return load(savedMode());
    }

    public static GuiKitTheme load(KitThemeMode mode) {
        return GuiKitTheme.load(GuiKitTheme.Mode.valueOf(mode.name()));
    }
}
