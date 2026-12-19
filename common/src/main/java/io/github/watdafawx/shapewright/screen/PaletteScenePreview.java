package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import io.github.watdafawx.shapewright.palette.GenRole;
import io.github.watdafawx.shapewright.palette.PaletteScene;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Draws {@link PaletteScene} (a corner of a room: floor, back wall, side wall) from real block models, lit like items,
 * inside a rectangle of the screen. One call per palette card; the same drawing the Block Palette's own preview uses.
 */
final class PaletteScenePreview {

    private PaletteScenePreview() {}

    /**
     * @param byRole the block state each {@link GenRole} is drawn with (null: that role's cells are left out)
     * @param yaw    degrees around the vertical axis
     * @param pitch  degrees of tilt
     */
    static void render(OwoUIDrawContext g, @Nullable BlockState[] byRole, int x, int y, int w, int h, float yaw, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (w < 8 || h < 8) return;
        // The scene turned 35 degrees and tilted 25 spans about 8.6 blocks across and 7.9 up; leave a margin
        float scale = Math.min(w / 8.6f, h / 7.9f) * 0.92f;
        float[][] tints = new float[GenRole.COUNT][];
        for (GenRole r : GenRole.values()) if (byRole[r.ordinal()] != null) tints[r.ordinal()] = tint(mc, byRole[r.ordinal()]);

        g.enableScissor(x, y, x + w, y + h);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + w / 2f, y + h / 2f, 120);
        // Like vanilla item rendering: y flipped for the GUI. Depth squashed to stay above the background.
        pose.scale(scale, -scale, Math.min(scale, 12f));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(-PaletteScene.WIDTH / 2f, -PaletteScene.HEIGHT / 2f, -PaletteScene.DEPTH / 2f);
        Lighting.setupFor3DItems();
        var dispatcher = mc.getBlockRenderer();
        VertexConsumer buffer = g.bufferSource().getBuffer(Sheets.cutoutBlockSheet());
        for (PaletteScene.Cell c : PaletteScene.cells()) {
            BlockState state = byRole[c.role().ordinal()];
            if (state == null) continue;
            float[] tint = tints[c.role().ordinal()];
            pose.pushPose();
            pose.translate(c.x(), c.y(), c.z());
            dispatcher.getModelRenderer().renderModel(pose.last(), buffer, state, dispatcher.getBlockModel(state),
                    tint[0], tint[1], tint[2], LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        g.flush();
        pose.popPose();
        g.disableScissor();
        // Menus and tooltips drawn later must not hide behind the blocks
        RenderSystem.clear(256, Minecraft.ON_OSX);
    }

    /** Grass, leaves and similar blocks are grey until tinted; use their default tint. */
    private static float[] tint(Minecraft mc, BlockState state) {
        int color = -1;
        try {
            color = mc.getBlockColors().getColor(state, null, null, 0);
        } catch (RuntimeException ignored) {
            // Tint needs a level
        }
        if (color == -1) return new float[]{1, 1, 1};
        return new float[]{((color >> 16) & 0xFF) / 255f, ((color >> 8) & 0xFF) / 255f, (color & 0xFF) / 255f};
    }
}
