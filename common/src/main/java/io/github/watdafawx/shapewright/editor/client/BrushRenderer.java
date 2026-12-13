package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/**
 * The grid the brush lays over the ground, at the height each column would have: green where it would rise,
 * orange where it would be cut, blue where it stays.
 */
final class BrushRenderer {

    private BrushRenderer() {}

    static void render(Matrix4f pose, Brush.Preview preview, double camX, double camY, double camZ) {
        if (preview.next.isEmpty()) return;
        // Through the ground first, faintly, then what is in the open over it
        RenderSystem.disableDepthTest();
        lines(pose, preview, camX, camY, camZ, 0x45);
        RenderSystem.enableDepthTest();
        lines(pose, preview, camX, camY, camZ, 0xFF);
    }

    private static void lines(Matrix4f pose, Brush.Preview preview, double camX, double camY, double camZ, int alpha) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        for (Long2IntMap.Entry entry : preview.next.long2IntEntrySet()) {
            int x = Stroke.x(entry.getLongKey()), z = Stroke.z(entry.getLongKey());
            line(buffer, pose, preview, x, z, x + 1, z, camX, camY, camZ, alpha);
            line(buffer, pose, preview, x, z, x, z + 1, camX, camY, camZ, alpha);
        }
        MeshData mesh = buffer.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    private static void line(BufferBuilder buffer, Matrix4f pose, Brush.Preview preview, int x, int z, int toX, int toZ,
                             double camX, double camY, double camZ, int alpha) {
        long from = Stroke.column(x, z), to = Stroke.column(toX, toZ);
        if (!preview.next.containsKey(to)) return;
        point(buffer, pose, preview, from, x, z, camX, camY, camZ, alpha);
        point(buffer, pose, preview, to, toX, toZ, camX, camY, camZ, alpha);
    }

    private static void point(BufferBuilder buffer, Matrix4f pose, Brush.Preview preview, long column, int x, int z,
                              double camX, double camY, double camZ, int alpha) {
        int now = preview.now.get(column), next = preview.next.get(column);
        int colour = next > now ? 0x55FF77 : next < now ? 0xFF9933 : 0x66CCFF;
        buffer.addVertex(pose, (float) (x + 0.5 - camX), (float) (next + 1.05 - camY), (float) (z + 0.5 - camZ))
                .setColor(colour >> 16 & 0xFF, colour >> 8 & 0xFF, colour & 0xFF, alpha);
    }
}
