package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;

import java.util.List;

import net.minecraft.client.Minecraft;

/**
 * The one {@link GuiKitTheme} every screen shares. The player picks Light or Dark once (the display cog on any screen) and all
 * screens follow. Sampling the AE2 surfaces is not free, so the theme is built once and rebuilt only when the mode or the
 * selected resource packs change.
 */
public final class KitTheme {
    private static GuiKitTheme cached;
    private static KitThemeMode cachedMode;
    private static List<String> cachedPacks;

    private KitTheme() {
    }

    public static GuiKitTheme get() {
        Minecraft mc = Minecraft.getInstance();
        KitThemeMode mode = KitPreferences.savedMode();
        List<String> packs = mc.getResourcePackRepository().getSelectedIds().stream().toList();
        if (cached == null || cachedMode != mode || !packs.equals(cachedPacks)) {
            cached = KitPreferences.load(mode);
            cachedMode = mode;
            cachedPacks = packs;
        }
        return cached;
    }

    /** Saves the mode; the next {@link #get()} loads the matching theme. */
    public static void setMode(KitThemeMode mode) {
        KitPreferences.saveMode(mode);
    }

    public static boolean dark() {
        return get().dark;
    }
}
