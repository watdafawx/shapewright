package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The hologram outline kept on the GPU. Each {@link Hologram.Wireframe} is uploaded once, in pieces of
 * {@link #LINES_PER_PIECE} lines (a few pieces per frame, so even a million-line outline never causes a hitch), and then
 * drawn every frame from those buffers. The old way re-sent every line through a vertex builder each frame, which
 * capped the outline at 250K lines and still cost a lot of frame time on big builds.
 * <p>
 * Render thread only. Buffers of an outline nobody has drawn for a few seconds are freed.
 */
public final class HologramMesh {

    private HologramMesh() {}

    private static final int LINES_PER_PIECE = 1 << 16;
    /** Pieces uploaded per frame, over all holograms (~256K lines). */
    private static final int UPLOADS_PER_FRAME = 4;
    private static final long FREE_AFTER_NANOS = 5_000_000_000L;

    private static final class Mesh {
        final List<VertexBuffer> pieces = new ArrayList<>();
        int nextLine = 0;
        int color;
        long lastUsed;
        boolean failed;
    }

    private static final Map<Hologram.Wireframe, Mesh> MESHES = new IdentityHashMap<>();
    private static int uploadsThisFrame = 0;

    /**
     * Draws a wireframe's outline. Pieces not uploaded yet are uploaded first (a few per frame), so a huge outline
     * appears over a few frames instead of stalling one.
     *
     * @return false if it can't be drawn this way (the caller draws it the old way)
     */
    public static boolean draw(Hologram.Wireframe wireframe, PoseStack poseStack, RenderType type, int color) {
        Mesh mesh = MESHES.computeIfAbsent(wireframe, w -> new Mesh());
        if (mesh.failed) return false;
        mesh.lastUsed = System.nanoTime();
        if (mesh.color != color && !mesh.pieces.isEmpty()) { // colour is baked into the vertices
            free(mesh);
            mesh.nextLine = 0;
        }
        mesh.color = color;

        float[] edges = wireframe.edges();
        int totalLines = edges.length / 6;
        try {
            while (mesh.nextLine < totalLines && uploadsThisFrame < UPLOADS_PER_FRAME) {
                int count = Math.min(LINES_PER_PIECE, totalLines - mesh.nextLine);
                VertexBuffer vbo = upload(edges, mesh.nextLine, count, color);
                if (vbo != null) mesh.pieces.add(vbo);
                mesh.nextLine += count;
                uploadsThisFrame++;
            }
        } catch (RuntimeException e) {
            mesh.failed = true;
            free(mesh);
            return false;
        }
        if (mesh.pieces.isEmpty()) return true;

        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose());
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        type.setupRenderState();
        try {
            ShaderInstance shader = RenderSystem.getShader();
            if (shader != null) {
                for (VertexBuffer vbo : mesh.pieces) {
                    vbo.bind();
                    vbo.drawWithShader(modelView, projection, shader);
                }
                VertexBuffer.unbind();
            }
        } finally {
            type.clearRenderState();
        }
        return true;
    }

    private static VertexBuffer upload(float[] edges, int firstLine, int count, int color) {
        int vertexSize = DefaultVertexFormat.POSITION_COLOR_NORMAL.getVertexSize();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(count * 2 * vertexSize)) {
            BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
            for (int line = firstLine; line < firstLine + count; line++) {
                int i = line * 6;
                float x1 = edges[i], y1 = edges[i + 1], z1 = edges[i + 2], x2 = edges[i + 3], y2 = edges[i + 4], z2 = edges[i + 5];
                float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1;
                float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (len > 0f) { nx /= len; ny /= len; nz /= len; }
                builder.addVertex(x1, y1, z1).setColor(color).setNormal(nx, ny, nz);
                builder.addVertex(x2, y2, z2).setColor(color).setNormal(nx, ny, nz);
            }
            MeshData data = builder.build();
            if (data == null) return null;
            VertexBuffer vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
            vbo.bind();
            vbo.upload(data);
            VertexBuffer.unbind();
            return vbo;
        }
    }

    private static void free(Mesh mesh) {
        for (VertexBuffer vbo : mesh.pieces) vbo.close();
        mesh.pieces.clear();
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        uploadsThisFrame = 0;
    }

    /** Frees outlines that weren't drawn lately (the station went out of view, the hologram changed or was hidden). */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (MESHES.isEmpty()) return;
        long now = System.nanoTime();
        Iterator<Mesh> it = MESHES.values().iterator();
        while (it.hasNext()) {
            Mesh mesh = it.next();
            if (now - mesh.lastUsed > FREE_AFTER_NANOS) {
                free(mesh);
                it.remove();
            }
        }
    }

    /** Leaving a world: free everything. */
    public static void clear() {
        for (Mesh mesh : MESHES.values()) free(mesh);
        MESHES.clear();
    }
}
