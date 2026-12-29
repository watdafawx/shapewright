package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.KitScaled;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/**
 * What a gui kit screen does to the game behind it: the HUD (hotbar, crosshair, chat ...) is not drawn while one is open, and under
 * Frosted Glass the world is blurred once per frame before the screen draws. Called from {@code MixinGui} and {@code MixinKitScreen},
 * so NeoForge and Fabric share one path.
 */
public final class KitWorld {
    /** The game renderer, which owns the menu blur shader ({@code MixinGameRenderer}). */
    public interface Blur {
        void shapewright$blurWorld(GuiGraphics g, float partialTick);
    }

    private KitWorld() {
    }

    /**
     * One of this mod's kit screens. {@link KitScaled} alone is not enough: it is Fox UI's, and one copy of Fox UI serves every
     * mod that uses it, so their screens are {@code KitScaled} too and must be left alone.
     */
    private static boolean ours(@Nullable Screen screen) {
        return screen instanceof KitScaled && screen.getClass().getName().startsWith("io.github.watdafawx.shapewright.");
    }

    /** The HUD would only show through or around one of our kit screens. */
    public static boolean hidesHud(@Nullable Screen screen) {
        return ours(screen);
    }

    /** Whether the world behind this screen is blurred: a kit screen that does not work in the world, with Frosted Glass on. */
    public static boolean blurs(Screen screen) {
        return ours(screen) && ((KitScaled) screen).blursWorld() && KitTheme.glass();
    }

    public static void beforeScreen(Screen screen, GuiGraphics g, float partialTick) {
        if (blurs(screen)) ((Blur) Minecraft.getInstance().gameRenderer).shapewright$blurWorld(g, partialTick);
    }
}
