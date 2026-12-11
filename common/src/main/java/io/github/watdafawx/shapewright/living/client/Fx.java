package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Glowing lines, boxes and orbs, drawn straight away in plain colour. Positions are world positions; the camera
 * position and pose given to {@link #begin} turn them into what the shader expects.
 */
final class Fx {

    private final Matrix4f pose;
    private final double cx, cy, cz;
    private final ByteBufferBuilder bytes;
    private final BufferBuilder buf;
    private boolean any, closed;

    /** Batches begun and not ended (an exception in between), freed at the next frame. */
    private static final List<Fx> OPEN = new ArrayList<>();

    private Fx(Matrix4f pose, double cx, double cy, double cz) {
        this.pose = pose;
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        // Own memory, not the shared Tesselator, so several batches can be filled at once
        this.bytes = new ByteBufferBuilder(1 << 14);
        this.buf = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        OPEN.add(this);
    }

    /** Frees batches left open by an earlier frame that failed half way. */
    static void freeStale() {
        for (Fx fx : new ArrayList<>(OPEN)) fx.close();
        OPEN.clear();
    }

    private void close() {
        if (closed) return;
        closed = true;
        bytes.close();
        OPEN.remove(this);
    }

    static Fx begin(Matrix4f pose, double camX, double camY, double camZ) {
        return new Fx(pose, camX, camY, camZ);
    }

    /**
     * Draws what was added. {@code glow} adds light (looks like light, never darkens); {@code xray} shows through
     * blocks. Leaves the render state as it found it.
     */
    void end(boolean glow, boolean xray) {
        if (closed) return;
        try {
            MeshData data = buf.build();
            if (data == null) return;
            if (!any) {
                data.close();
                return;
            }
            draw(data, glow, xray);
        } finally {
            close();
        }
    }

    private static void draw(MeshData data, boolean glow, boolean xray) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        if (glow) {
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        } else {
            RenderSystem.defaultBlendFunc();
        }
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        if (xray) RenderSystem.disableDepthTest();
        else RenderSystem.enableDepthTest();
        try {
            BufferUploader.drawWithShader(data);
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    private void v(double x, double y, double z, int argb) {
        buf.addVertex(pose, (float) (x - cx), (float) (y - cy), (float) (z - cz))
                .setColor((argb >> 16) & 255, (argb >> 8) & 255, argb & 255, (argb >>> 24));
        any = true;
    }

    void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int argb) {
        v(a.x, a.y, a.z, argb);
        v(b.x, b.y, b.z, argb);
        v(c.x, c.y, c.z, argb);
        v(d.x, d.y, d.z, argb);
    }

    /** A flat band through the points that always faces the camera. */
    void ribbon(List<Vec3> points, double halfWidth, int argbStart, int argbEnd) {
        int n = points.size();
        if (n < 2) return;
        Vec3 cam = new Vec3(cx, cy, cz);
        Vec3 prevL = null, prevR = null;
        int prevColor = argbStart;
        for (int i = 0; i < n; i++) {
            Vec3 p = points.get(i);
            Vec3 t = points.get(Math.min(n - 1, i + 1)).subtract(points.get(Math.max(0, i - 1)));
            Vec3 side = t.cross(p.subtract(cam));
            double len = side.length();
            side = len < 1e-6 ? new Vec3(0, halfWidth, 0) : side.scale(halfWidth / len);
            Vec3 l = p.add(side), r = p.subtract(side);
            int color = lerpColor(argbStart, argbEnd, i / (float) (n - 1));
            if (prevL != null) {
                v(prevL.x, prevL.y, prevL.z, prevColor);
                v(prevR.x, prevR.y, prevR.z, prevColor);
                v(r.x, r.y, r.z, color);
                v(l.x, l.y, l.z, color);
            }
            prevL = l;
            prevR = r;
            prevColor = color;
        }
    }

    void line(Vec3 a, Vec3 b, double halfWidth, int argb) {
        ribbon(List.of(a, b), halfWidth, argb, argb);
    }

    /** All six faces of a box, slightly inflated. */
    void box(double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        double e = 0.01;
        x0 -= e; y0 -= e; z0 -= e; x1 += e; y1 += e; z1 += e;
        v(x0, y0, z0, argb); v(x1, y0, z0, argb); v(x1, y0, z1, argb); v(x0, y0, z1, argb);
        v(x0, y1, z0, argb); v(x0, y1, z1, argb); v(x1, y1, z1, argb); v(x1, y1, z0, argb);
        v(x0, y0, z0, argb); v(x0, y1, z0, argb); v(x1, y1, z0, argb); v(x1, y0, z0, argb);
        v(x0, y0, z1, argb); v(x1, y0, z1, argb); v(x1, y1, z1, argb); v(x0, y1, z1, argb);
        v(x0, y0, z0, argb); v(x0, y0, z1, argb); v(x0, y1, z1, argb); v(x0, y1, z0, argb);
        v(x1, y0, z0, argb); v(x1, y1, z0, argb); v(x1, y1, z1, argb); v(x1, y0, z1, argb);
    }

    /** One face of a unit cell. Sides: 0 below, 1 above, 2 north, 3 south, 4 west, 5 east. */
    void face(int x, int y, int z, int side, int argb) {
        double e = 0.012;
        double x0 = x - e, y0 = y - e, z0 = z - e, x1 = x + 1 + e, y1 = y + 1 + e, z1 = z + 1 + e;
        switch (side) {
            case 0 -> { v(x0, y0, z0, argb); v(x1, y0, z0, argb); v(x1, y0, z1, argb); v(x0, y0, z1, argb); }
            case 1 -> { v(x0, y1, z0, argb); v(x0, y1, z1, argb); v(x1, y1, z1, argb); v(x1, y1, z0, argb); }
            case 2 -> { v(x0, y0, z0, argb); v(x0, y1, z0, argb); v(x1, y1, z0, argb); v(x1, y0, z0, argb); }
            case 3 -> { v(x1, y0, z1, argb); v(x1, y1, z1, argb); v(x0, y1, z1, argb); v(x0, y0, z1, argb); }
            case 4 -> { v(x0, y0, z1, argb); v(x0, y1, z1, argb); v(x0, y1, z0, argb); v(x0, y0, z0, argb); }
            default -> { v(x1, y0, z0, argb); v(x1, y1, z0, argb); v(x1, y1, z1, argb); v(x1, y0, z1, argb); }
        }
    }

    /** A spinning eight-sided gem. */
    void gem(Vec3 c, double r, double spin, int argbTop, int argbBottom) {
        Vec3 top = c.add(0, r * 1.4, 0), bottom = c.add(0, -r * 1.4, 0);
        Vec3[] ring = new Vec3[4];
        for (int i = 0; i < 4; i++) {
            double a = spin + i * Math.PI / 2;
            ring[i] = c.add(Math.cos(a) * r, 0, Math.sin(a) * r);
        }
        for (int i = 0; i < 4; i++) {
            Vec3 a = ring[i], b = ring[(i + 1) % 4];
            v(top.x, top.y, top.z, argbTop); v(a.x, a.y, a.z, argbTop); v(b.x, b.y, b.z, argbTop); v(b.x, b.y, b.z, argbTop);
            v(bottom.x, bottom.y, bottom.z, argbBottom); v(b.x, b.y, b.z, argbBottom); v(a.x, a.y, a.z, argbBottom); v(a.x, a.y, a.z, argbBottom);
        }
    }

    /** A flat glowing ring lying on the ground (or at any height). */
    void ring(Vec3 c, double radius, double thickness, int argb) {
        int seg = 24;
        for (int i = 0; i < seg; i++) {
            double a0 = i * Math.PI * 2 / seg, a1 = (i + 1) * Math.PI * 2 / seg;
            double ri = radius - thickness, ro = radius + thickness;
            v(c.x + Math.cos(a0) * ri, c.y, c.z + Math.sin(a0) * ri, argb);
            v(c.x + Math.cos(a0) * ro, c.y, c.z + Math.sin(a0) * ro, argb);
            v(c.x + Math.cos(a1) * ro, c.y, c.z + Math.sin(a1) * ro, argb);
            v(c.x + Math.cos(a1) * ri, c.y, c.z + Math.sin(a1) * ri, argb);
        }
    }

    static int argb(int rgb, float alpha) {
        return (Math.clamp(Math.round(alpha * 255), 0, 255) << 24) | (rgb & 0xFFFFFF);
    }

    static int lerpColor(int a, int b, float t) {
        int aa = a >>> 24, ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = b >>> 24, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }
}
