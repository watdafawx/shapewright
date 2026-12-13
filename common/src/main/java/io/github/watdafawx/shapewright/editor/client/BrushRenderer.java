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
import org.joml.Matrix4f;

/**
 * Draws the brush preview in the world: a height grid over the ground for column brushes, or a sphere
 * outline for 3D brushes.
 */
final class BrushRenderer {

    private static final int RING_SEGMENTS = 48;

    private BrushRenderer() {}

    static void render(Matrix4f pose, Brush.Preview preview, double camX, double camY, double camZ) {
        if (preview.sphere != null) {
            RenderSystem.disableDepthTest();
            sphere(pose, preview.sphere, camX, camY, camZ, 0x45);
            RenderSystem.enableDepthTest();
            sphere(pose, preview.sphere, camX, camY, camZ, 0xFF);
            return;
        }
        if (preview.next.isEmpty()) return;
        // Through the ground first, faintly, then what is in the open over it
        RenderSystem.disableDepthTest();
        lines(pose, preview, camX, camY, camZ, 0x45);
        RenderSystem.enableDepthTest();
        lines(pose, preview, camX, camY, camZ, 0xFF);
        if (preview.cubes != null) {
            RenderSystem.disableDepthTest();
            edges(pose, preview.cubes, camX, camY, camZ, 0x45);
            RenderSystem.enableDepthTest();
            edges(pose, preview.cubes, camX, camY, camZ, 0xFF);
        }
    }

    /** Around the cubes a biome brush reaches: the rim at the top and bottom, and posts between them. */
    private static void edges(Matrix4f pose, Brush.Cubes cubes, double camX, double camY, double camZ, int alpha) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        float low = (float) (cubes.low() - camY), high = (float) (cubes.high() + 1 - camY);
        for (long key : cubes.columns()) {
            int cx = Stroke.x(key), cz = Stroke.z(key);
            float x0 = (float) (cx * 4 - camX), z0 = (float) (cz * 4 - camZ), x1 = x0 + 4, z1 = z0 + 4;
            // A side is on the rim where no other reached cube lies across it
            if (!cubes.columns().contains(Stroke.column(cx - 1, cz))) side(buffer, pose, x0, z0, x0, z1, low, high, alpha);
            if (!cubes.columns().contains(Stroke.column(cx + 1, cz))) side(buffer, pose, x1, z0, x1, z1, low, high, alpha);
            if (!cubes.columns().contains(Stroke.column(cx, cz - 1))) side(buffer, pose, x0, z0, x1, z0, low, high, alpha);
            if (!cubes.columns().contains(Stroke.column(cx, cz + 1))) side(buffer, pose, x0, z1, x1, z1, low, high, alpha);
        }
        MeshData mesh = buffer.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    private static void side(BufferBuilder buffer, Matrix4f pose, float x0, float z0, float x1, float z1,
                             float low, float high, int alpha) {
        segment(buffer, pose, x0, low, z0, x1, low, z1, 0xC0, 0x80, 0xFF, alpha);
        segment(buffer, pose, x0, high, z0, x1, high, z1, 0xC0, 0x80, 0xFF, alpha);
        segment(buffer, pose, x0, low, z0, x0, high, z0, 0xC0, 0x80, 0xFF, alpha);
        segment(buffer, pose, x1, low, z1, x1, high, z1, 0xC0, 0x80, 0xFF, alpha);
    }

    private static void sphere(Matrix4f pose, Brush.Sphere sphere, double camX, double camY, double camZ, int alpha) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        float cx = (float) (sphere.x() + 0.5 - camX);
        float cy = (float) (sphere.y() + 0.5 - camY);
        float cz = (float) (sphere.z() + 0.5 - camZ);
        float r = sphere.radius() + 0.5f;
        int red = sphere.colour() >> 16 & 0xFF;
        int green = sphere.colour() >> 8 & 0xFF;
        int blue = sphere.colour() & 0xFF;

        // Three orthogonal great circles and two 45-degree latitude rings so the sphere reads from any angle
        ring(buffer, pose, cx, cy, cz, r, 0, red, green, blue, alpha);
        ring(buffer, pose, cx, cy, cz, r, 1, red, green, blue, alpha);
        ring(buffer, pose, cx, cy, cz, r, 2, red, green, blue, alpha);
        float lat = r * 0.70710678f;
        ring(buffer, pose, cx, cy + lat, cz, lat, 1, red, green, blue, alpha);
        ring(buffer, pose, cx, cy - lat, cz, lat, 1, red, green, blue, alpha);

        // Small cross at the centre block
        float mark = Math.min(0.35f, r * 0.2f);
        segment(buffer, pose, cx - mark, cy, cz, cx + mark, cy, cz, red, green, blue, alpha);
        segment(buffer, pose, cx, cy - mark, cz, cx, cy + mark, cz, red, green, blue, alpha);
        segment(buffer, pose, cx, cy, cz - mark, cx, cy, cz + mark, red, green, blue, alpha);

        MeshData mesh = buffer.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    /** A circle in the plane perpendicular to {@code axis} (0=X, 1=Y, 2=Z). */
    private static void ring(BufferBuilder buffer, Matrix4f pose, float cx, float cy, float cz, float r, int axis,
                             int red, int green, int blue, int alpha) {
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a0 = 2 * Math.PI * i / RING_SEGMENTS;
            double a1 = 2 * Math.PI * (i + 1) / RING_SEGMENTS;
            float u0 = (float) (Math.cos(a0) * r), v0 = (float) (Math.sin(a0) * r);
            float u1 = (float) (Math.cos(a1) * r), v1 = (float) (Math.sin(a1) * r);
            if (axis == 0) segment(buffer, pose, cx, cy + u0, cz + v0, cx, cy + u1, cz + v1, red, green, blue, alpha);
            else if (axis == 1) segment(buffer, pose, cx + u0, cy, cz + v0, cx + u1, cy, cz + v1, red, green, blue, alpha);
            else segment(buffer, pose, cx + u0, cy + v0, cz, cx + u1, cy + v1, cz, red, green, blue, alpha);
        }
    }

    private static void segment(BufferBuilder buffer, Matrix4f pose, float x0, float y0, float z0,
                                float x1, float y1, float z1, int r, int g, int b, int a) {
        buffer.addVertex(pose, x0, y0, z0).setColor(r, g, b, a);
        buffer.addVertex(pose, x1, y1, z1).setColor(r, g, b, a);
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
        float top = preview.topY.get(column);
        double y = Float.isNaN(top) ? next + 1.05 : top;
        buffer.addVertex(pose, (float) (x + 0.5 - camX), (float) (y - camY), (float) (z + 0.5 - camZ))
                .setColor(colour >> 16 & 0xFF, colour >> 8 & 0xFF, colour & 0xFF, alpha);
    }
}
