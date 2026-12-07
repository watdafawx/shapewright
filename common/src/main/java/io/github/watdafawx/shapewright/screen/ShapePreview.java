package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.shape.*;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.*;
import java.util.function.Consumer;

/**
 * The Shape Generator's preview: generates the design's cells (cached), draws them as rotatable 3D
 * cubes or as a slice through one plane, and works out which block each cell gets (saved schematic
 * block, middle block, palette, else the held block) for the preview colors, materials and export.
 */
public final class ShapePreview {

    /** How the preview shows the shape: rotatable 3D, or a slice through one plane. */
    public enum View { THREE_D, TOP, FRONT, SIDE }

    private static final int BLOCK_COLOR = 0xE8A33D;

    public View view = View.THREE_D;
    /** Slice index along the view's depth axis (in 3D: build up to this layer), or -1 for all. */
    public int layer = -1;
    public float yaw = 35, pitch = 28, zoom = 1;
    /** Whether to draw the axis gizmo (when the player has it switched on). Small embedded previews turn it off. */
    public boolean gizmo = true;
    /** Part whose blocks are tinted (the one being edited), or none. */
    public int highlight = Integer.MIN_VALUE;
    /** Screen pixels per block in the last drawn 3D view and slice, for dragging parts. */
    public float lastScale = 1;
    public int lastSliceScale = 1;
    /** Cell the gizmo sits at (the edited part's offset), or null for the anchor. */
    public int[] gizmoAt;
    /** Gizmo handle under the mouse and being dragged: 0 x, 1 y, 2 z, 3 the middle (across the ground), -1 none. */
    public int gizmoHover = -1, gizmoActive = -1;
    private float lastCx, lastCy;

    /** Where the modifiers' origin is in cell coordinates, or null (no modifier, parts or a tilt). */
    private double[] origin;

    // ---- cells cache ----
    private ShapeParams cellsParams;
    private List<Cell> cells = List.of();
    private Set<Cell> axle = Set.of();
    private Map<Cell, BlockState> materials = Map.of();
    /** Which shape each cell comes from ({@link ShapeGenerator#MAIN} or a part index). */
    private Map<Cell, Integer> labels = Map.of();

    // ---- 3D faces cache ----
    private ShapeParams facesParams;
    private Object facesPalette;
    private int facesLayer = Integer.MIN_VALUE;
    private int facesHighlight = Integer.MIN_VALUE;
    /** Visible cube faces: x, y, z of four corners, then an ARGB color, per face. */
    private float[][] faces = new float[0][];
    /** Per face: the block texture to draw it with, or null for a flat color. Same order as {@link #faces}. */
    private TextureAtlasSprite[] faceSprites = new TextureAtlasSprite[0];
    private float[] facesCenter = new float[3];
    private float facesRadius = 1;
    /** Size of the shape along x, y and z, for sizing the gizmo. */
    private float[] facesExtent = {1, 1, 1};

    // =========================================================================
    // Cells and their blocks
    // =========================================================================

    /** Bounding box and size text of the cells, worked out once per generated shape instead of every frame. */
    private final int[] statMin = new int[3], statMax = new int[3];
    private String statText;

    private void computeStats() {
        Arrays.fill(statMin, Integer.MAX_VALUE);
        Arrays.fill(statMax, Integer.MIN_VALUE);
        for (Cell c : cells) {
            int[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { statMin[a] = Math.min(statMin[a], v[a]); statMax[a] = Math.max(statMax[a], v[a]); }
        }
        statText = null;
    }

    public List<Cell> cells(ShapeParams params) {
        if (params != cellsParams && !params.equals(cellsParams)) {
            Minecraft mc = Minecraft.getInstance();
            int maxAxis = mc.player != null ? ServerConfig.INSTANCE.getMaxBlocksPerAxis(mc.player) : 1000;
            labels = ShapeGenerator.generateLabeled(params, maxAxis, SchematicLibrary::cells);
            List<Cell> generated = new ArrayList<>(labels.keySet());
            axle = params.centerBlock().isEmpty() ? Set.of()
                    : new HashSet<>(ShapeGenerator.centerAxis(params.orientation(), generated));
            materials = ShapeMaterials.of(params);
            Set<Cell> all = new LinkedHashSet<>(generated);
            all.addAll(axle);
            cells = List.copyOf(all);
            cellsParams = params;
            origin = ShapeGenerator.modifierOrigin(params, SchematicLibrary::cells);
            computeStats();
        }
        return cells;
    }

    /** The block a cell gets on its own (middle block, saved schematic block, palette), or null for the held block. */
    public @Nullable Item cellItem(ShapeParams params, Cell c, int minY, int maxY) {
        cells(params);
        if (axle.contains(c)) {
            ResourceLocation id = ResourceLocation.tryParse(params.centerBlock());
            return id == null ? null : BuiltInRegistries.ITEM.get(id);
        }
        Integer label = labels.get(c);
        if (label != null && label >= 0 && label < params.parts().size() && !params.parts().get(label).block().isEmpty()) {
            ResourceLocation id = ResourceLocation.tryParse(params.parts().get(label).block());
            if (id != null) return BuiltInRegistries.ITEM.get(id);
        }
        BlockState saved = materials.get(c);
        if (saved != null) {
            Item item = saved.getBlock().asItem();
            return item == Items.AIR ? null : item;
        }
        List<Item> blocks = paletteBlocks();
        if (blocks.isEmpty()) return null;
        BlockPalette palette = overridePalette != null ? overridePalette : PaletteClientState.getPalette();
        int index = palette.pattern().index(blocks.size(), palette.band(), c.x(), c.y(), c.z(), minY, maxY,
                BlockPos.asLong(c.x(), c.y(), c.z()));
        return blocks.get(index);
    }

    /** Blocks the build needs, per item: saved schematic blocks, the middle block, palette, else the held block. */
    public Map<Item, Integer> requiredItems(ShapeParams params) {
        List<Cell> all = cells(params);
        int[] y = yRange(all);
        Item held = heldBlock();
        Map<Item, Integer> out = new HashMap<>();
        for (Cell c : all) {
            Item item = cellItem(params, c, y[0], y[1]);
            if (item == null) item = held;
            if (item != null) out.merge(item, 1, Integer::sum);
        }
        return out;
    }

    /** Exactly what would be built, as block states (saved states keep their facing); empty with nothing to build with. */
    public Map<Cell, BlockState> blocksToExport(ShapeParams params) {
        List<Cell> all = cells(params);
        int[] y = yRange(all);
        Item held = heldBlock();
        Map<Cell, BlockState> blocks = new HashMap<>();
        for (Cell c : all) {
            BlockState saved = materials.get(c);
            Integer label = labels.get(c);
            boolean partBlock = label != null && label >= 0 && label < params.parts().size() && !params.parts().get(label).block().isEmpty();
            if (saved != null && !axle.contains(c) && !partBlock) { blocks.put(c, saved); continue; }
            Item item = cellItem(params, c, y[0], y[1]);
            if (item == null) item = held;
            if (item instanceof BlockItem blockItem) blocks.put(c, blockItem.getBlock().defaultBlockState());
        }
        return blocks;
    }

    private static @Nullable Item heldBlock() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getMainHandItem().getItem() instanceof BlockItem b ? b : null;
    }

    /**
     * Shows this palette (and its blocks) instead of the active one, even when the palette is switched off.
     * The Block Palette screen uses it so its preview follows what is being edited. Pass nulls to stop.
     */
    public void useOverride(@Nullable BlockPalette palette, @Nullable List<Item> blocks) {
        overridePalette = palette;
        overrideBlocks = blocks;
    }

    private BlockPalette overridePalette;
    private List<Item> overrideBlocks;

    private List<Item> paletteBlocks() {
        if (overrideBlocks != null) return overrideBlocks;
        BlockPalette palette = PaletteClientState.getActive();
        Minecraft mc = Minecraft.getInstance();
        if (palette == null || mc.player == null) return List.of();
        return palette.resolve(mc.player);
    }

    private static int[] yRange(List<Cell> cells) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (Cell c : cells) { minY = Math.min(minY, c.y()); maxY = Math.max(maxY, c.y()); }
        return new int[]{minY, maxY};
    }

    // =========================================================================
    // Layers and info
    // =========================================================================

    /** Number of layers the layer buttons step through: height in 3D and top view, else the view's depth. */
    public int depth(ShapeParams params) {
        List<Cell> all = cells(params);
        if (all.isEmpty()) return 0;
        int axis = switch (view) { case FRONT -> 2; case SIDE -> 0; default -> 1; };
        return statMax[axis] - statMin[axis] + 1;
    }

    public void stepLayer(ShapeParams params, int dir) {
        int depth = depth(params);
        if (depth <= 0) return;
        // -1 (all) → 0 → … → depth-1 → -1
        layer = layer + dir < -1 ? depth - 1 : layer + dir >= depth ? -1 : layer + dir;
    }

    public void nextView() {
        View[] views = View.values();
        view = views[(view.ordinal() + 1) % views.length];
        layer = -1;
    }

    public String layerText(ShapeParams params) {
        int depth = depth(params);
        if (layer >= depth) layer = -1;
        return layer < 0 ? I18n.get("shapewright.screen.all_layers")
                : I18n.get(view == View.THREE_D ? "shapewright.screen.up_to_layer" : "shapewright.screen.layer", layer + 1, depth);
    }

    /** "N blocks · W × H × D". */
    public String sizeText(ShapeParams params) {
        List<Cell> all = cells(params);
        if (all.isEmpty()) return I18n.get("shapewright.screen.nothing_to_build");
        if (statText == null) {
            statText = I18n.get("shapewright.screen.block_count", all.size()) + "  ·  "
                    + (statMax[0] - statMin[0] + 1) + " × " + (statMax[1] - statMin[1] + 1) + " × " + (statMax[2] - statMin[2] + 1)
                    + " " + I18n.get("shapewright.screen.dimensions");
        }
        return statText;
    }

    // =========================================================================
    // Input
    // =========================================================================

    public void drag(double dx, double dy) {
        yaw += (float) dx * 0.9f;
        pitch = Math.max(-89, Math.min(89, pitch + (float) dy * 0.9f));
    }

    public void scroll(ShapeParams params, double amount) {
        if (view == View.THREE_D) zoom = Math.max(0.3f, Math.min(6f, zoom * (amount > 0 ? 1.15f : 1 / 1.15f)));
        else stepLayer(params, amount > 0 ? 1 : -1);
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Draws the preview filling the given box. */
    public void render(GuiGraphics g, Font font, int x, int y, int w, int h, ShapeParams params) {
        List<Cell> all = cells(params);
        g.fill(x, y, x + w, y + h, 0xFF1A1A1A);
        if (all.isEmpty()) {
            g.drawCenteredString(font, I18n.get("shapewright.screen.nothing_to_build"), x + w / 2, y + h / 2 - 4, 0x888888);
            return;
        }
        int[] min = statMin, max = statMax;
        int depth = depth(params);
        if (layer >= depth) layer = -1;
        if (view == View.THREE_D) render3D(g, x, y, w, h, params, all, min[1]);
        else renderSlice(g, x, y, w, h, params, all, min, max, depth);
    }

    /** Solid cubes with a light per face direction, depth-tested, rotatable by dragging. */
    private void render3D(GuiGraphics g, int x, int y, int w, int h, ShapeParams params, List<Cell> all, int minY) {
        updateFaces(params, all, minY);
        float scale = zoom * 0.46f * Math.min(w, h) / facesRadius;
        lastScale = scale;
        lastCx = x + w / 2f;
        lastCy = y + h / 2f;

        g.enableScissor(x, y, x + w, y + h);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + w / 2f, y + h / 2f, 100);
        // World y up = screen up. Depth is squashed (order kept) so the cubes stay below tooltips.
        pose.scale(scale, -scale, Math.min(scale, 60f / facesRadius));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(-facesCenter[0], -facesCenter[1], -facesCenter[2]);
        Matrix4f matrix = pose.last().pose();
        g.flush();
        if (meshFaces != faces) uploadMeshes(faces, faceSprites);
        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(matrix);
        draw(flatMesh, RenderType.debugQuads(), modelView);
        draw(texturedMesh, RenderType.text(TextureAtlas.LOCATION_BLOCKS), modelView);
        if (gizmo && io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.shouldShowGizmo()) {
            // Always on top, like Blender's gizmo: clear depth so the shape cannot hide it
            RenderSystem.clear(256, Minecraft.ON_OSX);
            drawGizmo(g.bufferSource().getBuffer(RenderType.debugQuads()), matrix);
            g.flush();
        }
        pose.popPose();
        g.disableScissor();
        // Menus and tooltips drawn later must not hide behind the cubes
        RenderSystem.clear(256, Minecraft.ON_OSX);
    }

    // The faces are uploaded to the GPU once and redrawn from there: sending tens of thousands of quads
    // again every frame made big schematics stutter. One pair is shared by all previews, so none leak.
    private static @Nullable VertexBuffer flatMesh, texturedMesh;
    /** The face list the buffers were uploaded from (compared by identity: a rebuild makes a new one). */
    private static float[][] meshFaces;

    private static void uploadMeshes(float[][] faces, TextureAtlasSprite[] sprites) {
        flatMesh = upload(flatMesh, RenderType.debugQuads(), buffer -> {
            for (int i = 0; i < faces.length; i++) {
                if (sprites[i] != null) continue;
                float[] f = faces[i];
                int color = (int) f[12];
                for (int v = 0; v < 4; v++) buffer.addVertex(f[v * 3], f[v * 3 + 1], f[v * 3 + 2]).setColor(color);
            }
        });
        texturedMesh = upload(texturedMesh, RenderType.text(TextureAtlas.LOCATION_BLOCKS), buffer -> {
            for (int i = 0; i < faces.length; i++) {
                TextureAtlasSprite sprite = sprites[i];
                if (sprite == null) continue;
                float[] f = faces[i];
                int color = (int) f[12];
                // The block's own texture. Drawn from both sides so the winding under the flipped screen axes cannot hide it.
                for (int pass = 0; pass < 2; pass++) {
                    for (int k = 0; k < 4; k++) {
                        int v = pass == 0 ? k : 3 - k;
                        float u = sprite.getU0() + (sprite.getU1() - sprite.getU0()) * f[13 + v * 2];
                        float t = sprite.getV0() + (sprite.getV1() - sprite.getV0()) * f[14 + v * 2];
                        buffer.addVertex(f[v * 3], f[v * 3 + 1], f[v * 3 + 2]).setColor(color).setUv(u, t)
                                .setLight(net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
                    }
                }
            }
        });
        meshFaces = faces;
    }

    /** Replaces {@code old} with a buffer holding what {@code fill} adds, or null when it adds nothing. */
    private static @Nullable VertexBuffer upload(@Nullable VertexBuffer old, RenderType type, Consumer<VertexConsumer> fill) {
        if (old != null) old.close();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 16)) {
            BufferBuilder builder = new BufferBuilder(bytes, type.mode(), type.format());
            fill.accept(builder);
            MeshData mesh = builder.build();
            if (mesh == null) return null;
            VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(mesh);
            VertexBuffer.unbind();
            return buffer;
        }
    }

    private static void draw(@Nullable VertexBuffer buffer, RenderType type, Matrix4f modelView) {
        if (buffer == null) return;
        type.setupRenderState();
        buffer.bind();
        buffer.drawWithShader(modelView, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        type.clearRenderState();
    }

    private static final int X_COLOR = 0xFFE5484D, Y_COLOR = 0xFF46C256, Z_COLOR = 0xFF4A86F0, ORIGIN_COLOR = 0xFFFFD23F;
    /** Gizmo parts are see-through so the shape stays visible under them. */
    private static final int GIZMO_ALPHA = 0xA0000000;

    /** Length of a gizmo arm: a small fraction of the shape, so it never hides what is under it. */
    private float gizmoLength() {
        float biggest = Math.max(facesExtent[0], Math.max(facesExtent[1], facesExtent[2]));
        return Math.max(2.5f, Math.min(7f, biggest * 0.15f));
    }

    private float[] gizmoCenter() {
        int[] at = gizmoAt != null ? gizmoAt : new int[]{0, 0, 0};
        return new float[]{at[0] + 0.5f, at[1] + 0.5f, at[2] + 0.5f};
    }

    /**
     * The 3D gizmo: red x, green y, blue z arrows with a white middle, at the part being edited (else the anchor).
     * The arrows move the part along an axis, the middle across the ground. When a modifier is on, a yellow cross
     * marks its origin.
     */
    private void drawGizmo(VertexConsumer buffer, Matrix4f m) {
        float len = gizmoLength(), t = Math.max(0.05f, len * 0.02f);
        float[] c = gizmoCenter();
        int[] colors = {X_COLOR, Y_COLOR, Z_COLOR};
        for (int a = 0; a < 3; a++) {
            boolean lit = gizmoHover == a || gizmoActive == a;
            int color = withAlpha(lit ? brighten(colors[a]) : colors[a], lit ? 0xEE : 0xA0);
            float k = lit ? 1.6f : 1f;
            float[] lo = {c[0] - t * k, c[1] - t * k, c[2] - t * k}, hi = {c[0] + t * k, c[1] + t * k, c[2] + t * k};
            float[] l = lo.clone(), h = hi.clone();
            h[a] = c[a] + len;
            box(buffer, m, l, h, color);
            float[] tipLo = {c[0] - t * 2.5f, c[1] - t * 2.5f, c[2] - t * 2.5f}, tipHi = {c[0] + t * 2.5f, c[1] + t * 2.5f, c[2] + t * 2.5f};
            tipLo[a] = c[a] + len - t * 2.5f;
            tipHi[a] = c[a] + len + t * 2.5f;
            box(buffer, m, tipLo, tipHi, color);
        }
        boolean mid = gizmoHover == 3 || gizmoActive == 3;
        float r = t * (mid ? 4f : 3f);
        box(buffer, m, new float[]{c[0] - r, c[1] - r, c[2] - r}, new float[]{c[0] + r, c[1] + r, c[2] + r}, withAlpha(0xFFFFFF, mid ? 0xEE : 0xB0));
        if (origin != null) {
            float ox = (float) origin[0] + 0.5f, oy = (float) origin[1] + 0.5f, oz = (float) origin[2] + 0.5f;
            float arm = Math.max(1.2f, len * 0.4f);
            int oc = withAlpha(ORIGIN_COLOR, 0xB0);
            box(buffer, m, new float[]{ox - arm, oy - t, oz - t}, new float[]{ox + arm, oy + t, oz + t}, oc);
            box(buffer, m, new float[]{ox - t, oy - arm, oz - t}, new float[]{ox + t, oy + arm, oz + t}, oc);
            box(buffer, m, new float[]{ox - t, oy - t, oz - arm}, new float[]{ox + t, oy + t, oz + arm}, oc);
            float s = t * 3;
            box(buffer, m, new float[]{ox - s, oy - s, oz - s}, new float[]{ox + s, oy + s, oz + s}, oc);
        }
    }

    private static int withAlpha(int rgb, int alpha) { return alpha << 24 | (rgb & 0xFFFFFF); }

    private static int brighten(int argb) { return mix(argb & 0xFFFFFF, 0xFFFFFF, 0.45f); }

    /** Where a cell-space point lands on screen in the last drawn 3D view (same turns as the drawing). */
    private float[] project(float px, float py, float pz) {
        org.joml.Matrix3f turn = new org.joml.Matrix3f().rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw));
        org.joml.Vector3f v = turn.transform(new org.joml.Vector3f(px - facesCenter[0], py - facesCenter[1], pz - facesCenter[2]));
        return new float[]{lastCx + v.x * lastScale, lastCy - v.y * lastScale};
    }

    /** Which gizmo handle the mouse is over: 0 x, 1 y, 2 z arrow, 3 the middle, or -1. Only in 3D with the gizmo on. */
    public int pickGizmo(double mx, double my) {
        if (view != View.THREE_D || !gizmo || faces.length == 0
                || !io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.shouldShowGizmo()) return -1;
        float len = gizmoLength();
        float[] c = gizmoCenter();
        float[] mid = project(c[0], c[1], c[2]);
        if (Math.hypot(mx - mid[0], my - mid[1]) <= 7) return 3;
        int best = -1;
        double bestDist = 8; // pixels
        for (int a = 0; a < 3; a++) {
            float[] tip = {c[0], c[1], c[2]};
            tip[a] += len;
            float[] end = project(tip[0], tip[1], tip[2]);
            double d = segmentDistance(mx, my, mid[0], mid[1], end[0], end[1]);
            if (d < bestDist) { bestDist = d; best = a; }
        }
        return best;
    }

    private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, lenSq = dx * dx + dy * dy;
        double t = lenSq < 1e-6 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lenSq));
        return Math.hypot(px - (ax + dx * t), py - (ay + dy * t));
    }

    /** Blocks along one world axis that a screen drag of (dx, dy) pixels covers (not rounded), for dragging a gizmo arrow. */
    public double dragAlongAxis(int axis, double dx, double dy) {
        org.joml.Matrix3f turn = new org.joml.Matrix3f().rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw));
        org.joml.Vector3f v = turn.transform(new org.joml.Vector3f(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0));
        double sx = v.x * lastScale, sy = -v.y * lastScale; // one block along the axis, in screen pixels
        double lenSq = sx * sx + sy * sy;
        // An axis pointing almost at the camera barely moves on screen: ignore it rather than fling the part
        if (lenSq < 0.04 * lastScale * lastScale) return 0;
        return (dx * sx + dy * sy) / lenSq;
    }

    private static int dim(int argb) {
        return 0xFF000000 | (((argb >> 16) & 0xFF) / 2) << 16 | (((argb >> 8) & 0xFF) / 2) << 8 | ((argb & 0xFF) / 2);
    }

    /** A solid box, each side shaded a little differently so it reads as 3D. */
    private static void box(VertexConsumer b, Matrix4f m, float[] lo, float[] hi, int color) {
        float x0 = lo[0], y0 = lo[1], z0 = lo[2], x1 = hi[0], y1 = hi[1], z1 = hi[2];
        quad(b, m, shadeA(color, 1f), x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0);
        quad(b, m, shadeA(color, 0.5f), x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        quad(b, m, shadeA(color, 0.8f), x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
        quad(b, m, shadeA(color, 0.8f), x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        quad(b, m, shadeA(color, 0.65f), x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
        quad(b, m, shadeA(color, 0.65f), x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
    }

    private static void quad(VertexConsumer b, Matrix4f m, int color, float... p) {
        for (int v = 0; v < 4; v++) b.addVertex(m, p[v * 3], p[v * 3 + 1], p[v * 3 + 2]).setColor(color);
    }

    private Object cachedPaletteKey;
    private long paletteKeyTime;

    /** Rebuilds the visible-face list when the shape or the shown layers change. */
    private void updateFaces(ShapeParams params, List<Cell> all, int minY) {
        // Resolving the palette scans the inventory: look again a few times a second, not every frame
        long now = System.currentTimeMillis();
        if (cachedPaletteKey == null || now - paletteKeyTime > 250 || overridePalette != null) {
            cachedPaletteKey = List.of(paletteBlocks(), overridePalette != null ? overridePalette : PaletteClientState.getPalette(),
                    BlockColorCache.colors().size());
            paletteKeyTime = now;
        }
        Object paletteKey = cachedPaletteKey;
        if ((params == facesParams || params.equals(facesParams)) && layer == facesLayer && highlight == facesHighlight && paletteKey.equals(facesPalette)) return;
        facesParams = params;
        facesLayer = layer;
        facesHighlight = highlight;
        facesPalette = paletteKey;
        int maxY = Integer.MIN_VALUE;
        for (Cell c : all) maxY = Math.max(maxY, c.y());

        Set<Cell> shown = new HashSet<>();
        for (Cell c : all) if (layer < 0 || c.y() - minY <= layer) shown.add(c);

        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (Cell c : all) {
            float[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a] + 1); }
        }
        facesCenter = new float[]{(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2};
        facesExtent = new float[]{hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]};
        facesRadius = Math.max(1, (float) Math.sqrt(sq(hi[0] - lo[0]) + sq(hi[1] - lo[1]) + sq(hi[2] - lo[2])) / 2);

        // Neighbor offset, brightness, and the four corners of that face on a unit cube
        int[][] dirs = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        float[] light = {1f, 0.5f, 0.8f, 0.8f, 0.65f, 0.65f};
        float[][][] corners = {
                {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}},
                {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}},
                {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}},
                {{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}},
                {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}},
                {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}}};
        // Local texture coordinates (0 or 1) of each face corner: top/bottom use x,z; sides use the horizontal axis and 1 - y
        List<float[]> out = new ArrayList<>();
        List<TextureAtlasSprite> sprites = new ArrayList<>();
        for (Cell c : shown) {
            BlockState state = cellState(params, c, minY, maxY);
            FaceTex[] tex = state != null ? texturesFor(state) : null;
            boolean topLayer = layer >= 0 && c.y() - minY == layer;
            float checker = ((c.x() + c.y() + c.z()) & 1) == 1 ? 0.88f : 1f; // alternating shades make blocks countable
            for (int d = 0; d < 6; d++) {
                if (shown.contains(new Cell(c.x() + dirs[d][0], c.y() + dirs[d][1], c.z() + dirs[d][2]))) continue;
                float[] f = new float[21];
                for (int v = 0; v < 4; v++) {
                    f[v * 3] = c.x() + corners[d][v][0];
                    f[v * 3 + 1] = c.y() + corners[d][v][1];
                    f[v * 3 + 2] = c.z() + corners[d][v][2];
                    float[] k = corners[d][v];
                    f[13 + v * 2] = d < 2 || d >= 4 ? k[0] : k[2];
                    f[14 + v * 2] = d < 2 ? k[2] : 1 - k[1];
                }
                float dim = layer >= 0 && !topLayer ? 0.6f : 1f; // layers below the chosen one are dimmed
                FaceTex ft = tex != null ? tex[d] : null;
                if (ft != null && ft.sprite() != null) {
                    // Real texture: tint (grass, leaves) and the edited-part highlight multiply it, no checker shading
                    int base = ft.tint();
                    Integer label = labels.get(c);
                    if (label != null && label == highlight) base = mix(base, 0x3FA9FF, 0.55f);
                    f[12] = shade(base, light[d] * dim);
                    sprites.add(ft.sprite());
                } else {
                    f[12] = shade(cellColor(params, c, minY, maxY), light[d] * checker * dim);
                    sprites.add(null);
                }
                out.add(f);
            }
        }
        faces = out.toArray(new float[0][]);
        faceSprites = sprites.toArray(new TextureAtlasSprite[0]);
    }

    /** Slice (or projection when all layers) through the chosen plane. */
    private void renderSlice(GuiGraphics g, int x, int y, int w, int h, ShapeParams params, List<Cell> all,
                             int[] min, int[] max, int depth) {
        // Axes of the view: (horizontal, vertical-on-screen, depth)
        int[] axes = switch (view) {
            case FRONT -> new int[]{0, 1, 2};
            case SIDE -> new int[]{2, 1, 0};
            default -> new int[]{0, 2, 1};
        };
        boolean flipVertical = view != View.TOP; // y up on screen
        int spanU = max[axes[0]] - min[axes[0]] + 1, spanV = max[axes[1]] - min[axes[1]] + 1;
        int scale = Math.max(1, Math.min((w - 4) / spanU, (h - 4) / spanV));
        lastSliceScale = scale;
        int ox = x + (w - spanU * scale) / 2, oy = y + (h - spanV * scale) / 2;

        // Nearest-to-viewer depth per column (projection), or the chosen slice
        int[][] top = new int[spanU][spanV];
        Cell[][] topCell = new Cell[spanU][spanV];
        for (int[] col : top) Arrays.fill(col, Integer.MIN_VALUE);
        for (Cell c : all) {
            int[] v = {c.x(), c.y(), c.z()};
            int d = v[axes[2]] - min[axes[2]];
            int u = v[axes[0]] - min[axes[0]], wv = v[axes[1]] - min[axes[1]];
            if (layer >= 0) {
                if (d == layer) { top[u][wv] = d; topCell[u][wv] = c; }
                else if (d == layer - 1 && top[u][wv] == Integer.MIN_VALUE) top[u][wv] = -2; // ghost of the layer below
            } else if (d > top[u][wv]) {
                top[u][wv] = d;
                topCell[u][wv] = c;
            }
        }
        for (int u = 0; u < spanU; u++) {
            for (int wv = 0; wv < spanV; wv++) {
                int d = top[u][wv];
                if (d == Integer.MIN_VALUE) continue;
                int sy = flipVertical ? spanV - 1 - wv : wv;
                int color;
                if (d == -2) {
                    color = 0xFF3A3A3A;
                } else {
                    float light = layer >= 0 ? 1f : 0.55f + 0.45f * (d + 1) / depth;
                    if (((u + wv + d) & 1) == 1) light *= 0.85f; // alternating shades make blocks countable
                    color = shade(cellColor(params, topCell[u][wv], min[1], max[1]), light);
                }
                g.fill(ox + u * scale, oy + sy * scale, ox + (u + 1) * scale - (scale > 3 ? 1 : 0),
                        oy + (sy + 1) * scale - (scale > 3 ? 1 : 0), color);
            }
        }
    }

    /** A block face texture and the tint colour (white when untinted) to draw it with. */
    private record FaceTex(@Nullable TextureAtlasSprite sprite, int tint) {}

    private final Map<BlockState, FaceTex[]> textureCache = new HashMap<>();

    /** The block each cell would become: its own block, else the held block; null when nothing is chosen (flat color). */
    private @Nullable BlockState cellState(ShapeParams params, Cell c, int minY, int maxY) {
        BlockState saved = materials.get(c);
        Integer label = labels.get(c);
        boolean partBlock = label != null && label >= 0 && label < params.parts().size() && !params.parts().get(label).block().isEmpty();
        if (saved != null && !axle.contains(c) && !partBlock) return saved;
        Item item = cellItem(params, c, minY, maxY);
        if (item == null) item = heldBlock();
        return item instanceof BlockItem b ? b.getBlock().defaultBlockState() : null;
    }

    /** The six face textures (up, down, east, west, south, north) of a block's model; its particle texture where the model has none. */
    private FaceTex[] texturesFor(BlockState state) {
        return textureCache.computeIfAbsent(state, st -> {
            FaceTex[] out = new FaceTex[6];
            Direction[] order = {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};
            try {
                Minecraft mc = Minecraft.getInstance();
                var model = mc.getBlockRenderer().getBlockModel(st);
                for (int d = 0; d < 6; d++) {
                    final Direction dir = order[d];
                    var quads = model.getQuads(st, dir, RandomSource.create(42));
                    if (quads.isEmpty()) quads = model.getQuads(st, null, RandomSource.create(42)).stream()
                            .filter(q -> q.getDirection() == dir).toList();
                    if (quads.isEmpty()) { out[d] = new FaceTex(model.getParticleIcon(), 0xFFFFFF); continue; }
                    var quad = quads.get(0);
                    int tint = 0xFFFFFF;
                    if (quad.isTinted()) {
                        try {
                            int color = mc.getBlockColors().getColor(st, null, null, quad.getTintIndex());
                            if (color != -1) tint = color & 0xFFFFFF;
                        } catch (RuntimeException ignored) { /* a colour provider that needs a level: keep it untinted */ }
                    }
                    out[d] = new FaceTex(quad.getSprite(), tint);
                }
            } catch (RuntimeException e) {
                Arrays.fill(out, new FaceTex(null, 0xFFFFFF));
            }
            return out;
        });
    }

    /** The block color a cell gets: from its own block when it has one, else the plain preview color. */
    private int cellColor(ShapeParams params, Cell c, int minY, int maxY) {
        Item item = cellItem(params, c, minY, maxY);
        int color = item != null ? BlockColorCache.colorOf(item) : BLOCK_COLOR;
        Integer label = labels.get(c);
        if (label != null && label == highlight) color = mix(color, 0x3FA9FF, 0.55f); // the part being edited
        return color;
    }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) (((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) ((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return r << 16 | g << 8 | bl;
    }

    /**
     * Where a screen drag of (dx, dy) pixels moves a part, in blocks along x, y and z (not rounded).
     * Slice views move in their plane. In 3D the drag moves across the ground, or up and down when
     * {@code vertical}; the camera angle decides which world directions screen right and up are.
     */
    public double[] dragToBlocks(double dx, double dy, boolean vertical) {
        double[] out = new double[3];
        switch (view) {
            case TOP -> { out[0] = dx / lastSliceScale; out[2] = dy / lastSliceScale; }
            case FRONT -> { out[0] = dx / lastSliceScale; out[1] = -dy / lastSliceScale; }
            case SIDE -> { out[2] = dx / lastSliceScale; out[1] = -dy / lastSliceScale; }
            case THREE_D -> {
                // How one block along each world axis shows on screen (same turns as the drawing)
                org.joml.Matrix3f turn = new org.joml.Matrix3f().rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw));
                org.joml.Vector3f ax = turn.transform(new org.joml.Vector3f(1, 0, 0));
                org.joml.Vector3f ay = turn.transform(new org.joml.Vector3f(0, 1, 0));
                org.joml.Vector3f az = turn.transform(new org.joml.Vector3f(0, 0, 1));
                float s = lastScale;
                if (vertical) {
                    double perBlock = -ay.y * s; // screen y grows downward
                    if (Math.abs(perBlock) > 1e-3) out[1] = dy / perBlock;
                } else {
                    // Solve dx = x*ax.x*s + z*az.x*s, dy = -(x*ax.y + z*az.y)*s for the ground move (x, z)
                    double a = ax.x * s, b = az.x * s, c = -ax.y * s, d = -az.y * s;
                    double det = a * d - b * c;
                    if (Math.abs(det) > 1e-3) {
                        out[0] = (dx * d - b * dy) / det;
                        out[2] = (a * dy - c * dx) / det;
                    } else if (Math.abs(a) > 1e-3) {
                        out[0] = dx / a;
                    }
                }
            }
        }
        return out;
    }

    private static float sq(float v) { return v * v; }

    /** Like {@link #shade} but keeps the colour's own alpha. */
    private static int shadeA(int argb, float f) {
        return (argb & 0xFF000000) | (shade(argb, f) & 0xFFFFFF);
    }

    private static int shade(int rgb, float f) {
        int r = Math.min(255, (int) (((rgb >> 16) & 0xFF) * f));
        int gr = Math.min(255, (int) (((rgb >> 8) & 0xFF) * f));
        int b = Math.min(255, (int) ((rgb & 0xFF) * f));
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }
}
