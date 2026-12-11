package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.item.WrightHammerItem;
import io.github.watdafawx.shapewright.living.net.LivingCrumbleS2C;
import io.github.watdafawx.shapewright.living.net.LivingStatusS2C;
import io.github.watdafawx.shapewright.living.net.LivingStockS2C;
import io.github.watdafawx.shapewright.living.net.LivingSyncS2C;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;

/**
 * Client side of the Wright's Hammer. The common mixins, render hooks and packet handlers call only the
 * static methods here; everything behind them lives in this package.
 */
public final class LivingClient {

    private LivingClient() {}

    public static boolean isHoldingHammer() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && !mc.player.isSpectator()
                && mc.player.getMainHandItem().getItem() instanceof WrightHammerItem;
    }

    // ---- input (only called while isHoldingHammer()) ----------------------------------------------

    /** Use key went down (called once per press). */
    public static void onUse() {}

    /** Attack key went down (called once per press). */
    public static void onAttack() {}

    /** Mouse wheel. Return true to keep vanilla from switching hotbar slots. */
    public static boolean onScroll(double amount) {
        return false;
    }

    /** Ctrl+Z / Ctrl+Y bindings. Return true if the hammer handled undo. */
    public static boolean onUndo() {
        return false;
    }

    // ---- every client tick / frame -----------------------------------------------------------------

    /** Every client tick while in a world, whether or not the hammer is held. */
    public static void tick() {}

    public static void renderHud(GuiGraphics graphics) {}

    public static void renderWorld(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                   double camX, double camY, double camZ) {}

    // ---- from the server ---------------------------------------------------------------------------

    public static void onSync(LivingSyncS2C packet) {}

    public static void onStatus(LivingStatusS2C packet) {}

    public static void onStock(LivingStockS2C packet) {}

    public static void onCrumble(LivingCrumbleS2C packet) {}
}
