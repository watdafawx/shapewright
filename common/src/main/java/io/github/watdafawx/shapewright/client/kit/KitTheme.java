package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;

import java.util.List;

import net.minecraft.client.Minecraft;

/**
 * The one {@link GuiKitTheme} every screen shares. The player picks Light or Dark once (the display cog on any screen) and all
 * screens follow; Frosted Glass is a switch on top of either. Sampling the AE2 surfaces is not free, so the theme is built once
 * and rebuilt only when the mode, the glass switch or the selected resource packs change.
 */
public final class KitTheme {
    private static GuiKitTheme cached;
    private static GuiKitTheme.Mode cachedMode;
    private static boolean cachedGlass;
    private static List<String> cachedPacks;

    private KitTheme() {
    }

    public static GuiKitTheme get() {
        Minecraft mc = Minecraft.getInstance();
        GuiKitTheme.Mode mode = ShapeKit.PREFS.themeMode();
        boolean glass = ShapeKit.PREFS.glass();
        List<String> packs = mc.getResourcePackRepository().getSelectedIds().stream().toList();
        if (cached == null || cachedMode != mode || cachedGlass != glass || !packs.equals(cachedPacks)) {
            cached = ShapeKit.PREFS.loadTheme();
            cachedMode = mode;
            cachedGlass = glass;
            cachedPacks = packs;
        }
        return cached;
    }

    /** Saves the mode; the next {@link #get()} loads the matching theme. */
    public static void setMode(GuiKitTheme.Mode mode) {
        ShapeKit.PREFS.saveThemeMode(mode);
    }

    /** Saves Frosted Glass on or off; the next {@link #get()} loads the matching theme. */
    public static void setGlass(boolean glass) {
        ShapeKit.PREFS.saveGlass(glass);
    }

    public static boolean glass() {
        return get().glass;
    }

    public static boolean dark() {
        return get().dark;
    }
}
