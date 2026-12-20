package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.watdafawx.shapewright.palette.GenRole;
import io.github.watdafawx.shapewright.palette.PaletteScene;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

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
        if (w < 8 || h < 8) return;
        // The scene turned 35 degrees and tilted 25 spans about 8.6 blocks across and 7.9 up; leave a margin
        float scale = Math.min(w / 8.6f, h / 7.9f) * 0.92f;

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
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        for (PaletteScene.Cell c : PaletteScene.cells()) {
            BlockState state = byRole[c.role().ordinal()];
            if (state != null) blocks.put(new BlockPos(c.x(), c.y(), c.z()), state);
        }
        RoomModels.draw(g, blocks);
        pose.popPose();
        g.disableScissor();
        // Menus and tooltips drawn later must not hide behind the blocks
        RenderSystem.clear(256, Minecraft.ON_OSX);
    }
}
