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
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.render.PreviewLevel;
import io.github.watdafawx.shapewright.shape.*;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    /** A missing block where a flat color is drawn (the textured view shows vanilla's missing texture). */
    private static final int MISSING_COLOR = 0xF800F8;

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
    public float lastSliceScale = 1;
    /** Cell the gizmo sits at (the edited part's offset), or null for the anchor. */
    public int[] gizmoAt;
    /** Gizmo handle under the mouse and being dragged: 0 x, 1 y, 2 z, 3 the middle (across the ground), -1 none. */
    public int gizmoHover = -1, gizmoActive = -1;
    private float lastCx, lastCy;
    /**
     * Crop editing: the whole schematic is shown with what the crop cuts away dimmed, and the crop box can be
     * dragged. The box handle under the mouse and being dragged: axis * 2 (low side) or axis * 2 + 1 (high), -1 none.
     */
    public boolean cropEdit;
    public int cropHover = -1, cropActive = -1;
    /**
     * Resize handles: a cube in the middle of the shape's bounding box faces (3D view only) that the screen turns into new
     * lengths when dragged. The list is set every frame; {@code id} is the handle's index in it.
     */
    public record ResizeHandle(int id, int axis, boolean high) {}
    public List<ResizeHandle> resizeHandles = List.of();
    public int resizeHover = -1, resizeActive = -1;
    /** The crop box as {x0, y0, z0, x1, y1, z1} (blocks, inclusive) in the last drawn picture, or null; and the shape's own bounds. */
    /** Boxes (x0, y0, z0, x1, y1, z1 in cells, both ends included) lit up through the shape. */
    public List<int[]> marks = List.of();
    private static final int MARK_COLOR = 0xFF4FD8; // a color hardly any building has
    private int[] box;
    private int[] fullMin = new int[3], fullMax = new int[3];
    private ShapeParams displayIn, displayOut;
    private float lastBoxX, lastBoxY;

    /** Above this many blocks the preview draws bigger cubes, each standing for several blocks. */
    private static final int DETAIL_CELLS = 80_000;

    /**
     * Everything worked out from a design, off the render thread when it reads schematics.
     *
     * @param cells   the blocks that would be built (none when the schematic is too big to build)
     * @param drawn   the blocks to draw: {@code cells}, a whole schematic even past the size limit, or a too-big one's coarse voxels
     * @param unit    blocks along one side of a {@code drawn} cell (1 unless coarse)
     * @param lod     {@code drawn} cells along one side of a drawn cube
     * @param voxels  for each drawn cube (all layers) the cell that gives it its block
     * @param min     lowest block of the shape along x, y and z
     * @param max     highest block of the shape along x, y and z
     * @param origin  where the modifiers' origin is in cell coordinates, or null (no modifier, parts or a tilt)
     * @param tooBig  block count of a schematic too big to build, else 0
     */
    private record Model(ShapeParams params, int maxAxis, List<Cell> cells, List<Cell> drawn, int unit, int lod,
                         Map<Cell, Cell> voxels, Set<Cell> axle, Map<Cell, BlockState> materials,
                         Map<Cell, Integer> labels, int[] min, int[] max, double[] origin, long tooBig) {
        boolean matches(ShapeParams p, int axis) {
            return axis == maxAxis && (p == params || p.equals(params));
        }
    }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Shapewright preview");
        thread.setDaemon(true);
        return thread;
    });
    /** The last schematic shapes worked out, so opening a screen again shows them at once. */
    private record Cached(Model model, List<Long> versions) {}
    /** The last two (the whole schematic and its crop are two models), newest first. */
    private static final Cached[] RECENT = new Cached[2];

    private Model model;
    private CompletableFuture<Model> pending;
    private ShapeParams pendingParams;
    private int pendingAxis;

    // ---- 3D faces cache ----    // ---- 3D faces cache ----
    private Model facesModel;
    private Object facesPalette;
    private int facesLayer = Integer.MIN_VALUE;
    private int facesHighlight = Integer.MIN_VALUE;
    private int facesBoxKey;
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

    private Model modelText;
    private String statText;
    private Model cropStatModel;
    private int cropStatKey;
    private String cropStat = "";

    private static int maxAxis(ShapeParams params) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null ? ServerConfig.INSTANCE.getMaxBlocksPerAxis(mc.player, params) : 1000;
    }

    private static List<Long> versions(ShapeParams params) {
        return SchematicLibrary.namesIn(params).stream().map(SchematicLibrary::version).toList();
    }

    /** The design's model, worked out now if it is not ready. */
    private Model model(ShapeParams params) {
        int axis = maxAxis(params);
        if (model != null && model.matches(params, axis)) return model;
        if (pending != null && axis == pendingAxis && params.equals(pendingParams)) {
            finish();
        } else {
            pending = null; // whatever is being worked out is for an older design
            model = reuse(params, axis);
            if (model == null) model = build(params, axis);
        }
        return model;
    }

    /**
     * What there is to show for the design without waiting: its model, or while a schematic is read
     * in the background the previous one, or null.
     */
    private @Nullable Model shown(ShapeParams params) {
        if (pending != null && pending.isDone()) finish();
        int axis = maxAxis(params);
        if (model != null && model.matches(params, axis)) return model;
        if (SchematicLibrary.namesIn(params).isEmpty()) return model(params);
        if (pending == null) {
            Model ready = reuse(params, axis);
            if (ready != null) return model = ready;
            pendingParams = params;
            pendingAxis = axis;
            pending = CompletableFuture.supplyAsync(() -> build(params, axis), WORKER);
        }
        return model;
    }

    private void finish() {
        try {
            model = pending.join();
        } catch (CompletionException e) {
            Constants.LOG.warn("[Shapewright] Cannot preview the shape", e);
            model = new Model(pendingParams, pendingAxis, List.of(), List.of(), 1, 1, Map.of(), Set.of(), Map.of(), Map.of(),
                    new int[3], new int[3], null, 0);
        }
        pending = null;
    }

    private static synchronized @Nullable Model reuse(ShapeParams params, int axis) {
        for (Cached c : RECENT) {
            if (c != null && c.model().matches(params, axis) && versions(params).equals(c.versions())) return c.model();
        }
        return null;
    }

    private static Model build(ShapeParams params, int maxAxis) {
        List<Long> versions = versions(params);
        SchematicLibrary.Oversize big = params.type() == ShapeType.SCHEMATIC && !params.schematic().isEmpty()
                ? SchematicLibrary.oversize(params.schematic()) : null;
        List<Cell> cells = List.of(), drawn;
        Set<Cell> axle = Set.of();
        Map<Cell, BlockState> materials;
        Map<Cell, Integer> labels = Map.of();
        double[] origin = null;
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        int unit = 1;
        if (big != null) {
            unit = big.step();
            drawn = List.copyOf(big.voxels().keySet());
            materials = ShapeMaterials.usesSavedBlocks(params)
                    ? ShapeMaterials.applySubstitutions(ShapeMaterials.withStandIns(SchematicLibrary.parseStates(big.voxels()),
                            SchematicLibrary.unknownIn(big.voxels()), params.substitutions()), params.substitutions())
                    : Map.of();
            min = new int[]{-(big.width() / 2), 0, -(big.length() / 2)};
            max = new int[]{min[0] + big.width() - 1, big.height() - 1, min[2] + big.length() - 1};
        } else {
            // A schematic is shown whole; only what gets built is held to the player's size limit
            boolean whole = !SchematicLibrary.namesIn(params).isEmpty();
            labels = ShapeGenerator.generateLabeled(params, whole ? Integer.MAX_VALUE : maxAxis, SchematicLibrary::cells);
            List<Cell> generated = new ArrayList<>(labels.keySet());
            if (!params.centerBlock().isEmpty()) axle = new HashSet<>(ShapeGenerator.centerAxis(params.orientation(), generated));
            materials = ShapeMaterials.of(params);
            Set<Cell> all = new LinkedHashSet<>(generated);
            all.addAll(axle);
            drawn = List.copyOf(all);
            cells = whole ? drawn.stream().filter(c -> ShapeGenerator.within(c, maxAxis)).toList() : drawn;
            origin = ShapeGenerator.modifierOrigin(params, SchematicLibrary::cells);
            for (Cell c : drawn) {
                int[] v = {c.x(), c.y(), c.z()};
                for (int a = 0; a < 3; a++) { min[a] = Math.min(min[a], v[a]); max[a] = Math.max(max[a], v[a]); }
            }
        }
        int lod = 1;
        Map<Cell, Cell> voxels = shrink(drawn, lod);
        while (voxels.size() > DETAIL_CELLS) voxels = shrink(drawn, ++lod);
        Model built = new Model(params, maxAxis, cells, drawn, unit, lod, voxels, axle, materials, labels, min, max,
                origin, big == null ? 0 : big.blocks());
        // Not the very big ones: keeping those after the screen closes would hold hundreds of MB
        if (!SchematicLibrary.namesIn(params).isEmpty() && drawn.size() <= 500_000) {
            synchronized (ShapePreview.class) {
                RECENT[1] = RECENT[0];
                RECENT[0] = new Cached(built, versions);
            }
        }
        return built;
    }

    /** Groups cells into cubes of {@code lod} a side; the last (highest) cell of a cube stands for it. */
    private static Map<Cell, Cell> shrink(List<Cell> cells, int lod) {
        Map<Cell, Cell> out = new HashMap<>();
        for (Cell c : cells) {
            out.put(lod == 1 ? c : new Cell(Math.floorDiv(c.x(), lod), Math.floorDiv(c.y(), lod), Math.floorDiv(c.z(), lod)), c);
        }
        return out;
    }

    /** Whether the design is a schematic too big to build (it can only be looked at). */
    public boolean tooBig(ShapeParams params) {
        return model(params).tooBig() > 0;
    }

    /** The blocks that would be built. Empty for a schematic too big to build. */
    public List<Cell> cells(ShapeParams params) {
        return model(params).cells();
    }

    /** The block a cell gets on its own (middle block, saved schematic block, palette), or null for the held block. */
    private @Nullable Item cellItem(Model m, Cell c, int minY, int maxY) {
        ShapeParams params = m.params();
        if (m.axle().contains(c)) {
            ResourceLocation id = ResourceLocation.tryParse(params.centerBlock());
            return id == null ? null : BuiltInRegistries.ITEM.get(id);
        }
        Integer label = m.labels().get(c);
        if (label != null && label >= 0 && label < params.parts().size() && !params.parts().get(label).block().isEmpty()) {
            ResourceLocation id = ResourceLocation.tryParse(params.parts().get(label).block());
            if (id != null) return BuiltInRegistries.ITEM.get(id);
        }
        BlockState saved = m.materials().get(c);
        if (ShapeMaterials.isMissing(saved)) return null;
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

    /**
     * Blocks the build needs, per item: saved schematic blocks, the middle block, palette, else the held block.
     * Saved blocks without an item (water, fire, portals) are not built, so they are not counted.
     */
    public Map<Item, Integer> requiredItems(ShapeParams params) {
        Model m = model(params);
        int[] y = yRange(m.cells());
        Item held = heldBlock();
        Map<Item, Integer> out = new HashMap<>();
        Map<Cell, String> covers = ShapeMaterials.covers(params);
        for (Cell c : m.cells()) {
            BlockState saved = m.materials().get(c);
            if (isAbsent(m, c)) continue;
            if (saved != null && !m.axle().contains(c) && !hasPartBlock(m, c)) {
                if (!(saved.getBlock().asItem() instanceof BlockItem)) continue;
                if (CableCompat.isBus(saved)) {
                    Item cable = CableCompat.item(covers.get(c));
                    if (cable != null) out.merge(cable, 1, Integer::sum);
                    continue;
                }
                Item cover = FramedCompat.isFramed(saved) ? FramedCompat.camoItem(covers.get(c)) : null;
                if (cover != null) out.merge(cover, 1, Integer::sum);
            }
            Item item = cellItem(m, c, y[0], y[1]);
            if (item == null) item = held;
            if (item != null) out.merge(item, 1, Integer::sum);
        }
        return out;
    }

    /** Exactly what would be built, as block states (saved states keep their facing); empty with nothing to build with. */
    public Map<Cell, BlockState> blocksToExport(ShapeParams params) {
        Model m = model(params);
        int[] y = yRange(m.cells());
        Item held = heldBlock();
        Map<Cell, BlockState> blocks = new HashMap<>();
        for (Cell c : m.cells()) {
            BlockState saved = m.materials().get(c);
            if (isAbsent(m, c)) continue;
            if (saved != null && !m.axle().contains(c) && !hasPartBlock(m, c)) { blocks.put(c, saved); continue; }
            Item item = cellItem(m, c, y[0], y[1]);
            if (item == null) item = held;
            if (item instanceof BlockItem blockItem) blocks.put(c, blockItem.getBlock().defaultBlockState());
        }
        return blocks;
    }

    private static boolean hasPartBlock(Model m, Cell c) {
        Integer label = m.labels().get(c);
        List<ShapeParams.Part> parts = m.params().parts();
        return label != null && label >= 0 && label < parts.size() && !parts.get(label).block().isEmpty();
    }

    /** A schematic block this game doesn't have, with nothing picked for it: shown as missing, not built. */
    private static boolean isAbsent(Model m, Cell c) {
        return ShapeMaterials.isMissing(m.materials().get(c)) && !m.axle().contains(c) && !hasPartBlock(m, c);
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

    /** The design as the preview shows it: with a crop being edited, the whole schematic (the crop is only drawn). */
    private ShapeParams display(ShapeParams params) {
        if (!cropEdit || !SchematicCrop.active(params)) return params;
        if (params != displayIn) {
            displayIn = params;
            displayOut = SchematicCrop.cleared(params);
        }
        return displayOut;
    }

    /** Works out the crop box for the picture about to be drawn (null unless a crop is being edited and the whole shape is ready). */
    private void updateBox(ShapeParams params, @Nullable Model m) {
        box = null;
        if (!cropEdit || params.type() != ShapeType.SCHEMATIC || m == null || m.tooBig() > 0 || m.drawn().isEmpty()
                || !m.params().equals(display(params))) return;
        fullMin = m.min();
        fullMax = m.max();
        int[] b = new int[6];
        for (int a = 0; a < 3; a++) {
            b[a] = fullMin[a] + SchematicCrop.trim(params, a, false);
            b[3 + a] = fullMax[a] - SchematicCrop.trim(params, a, true);
        }
        box = b;
    }

    /** Whether the crop box is on show (it can be dragged). */
    public boolean hasCropBox() {
        return box != null;
    }

    /** Blocks the whole shape spans along an axis in the crop box's picture, 0 without one. */
    public int cropSpan(int axis) {
        return box == null ? 0 : fullMax[axis] - fullMin[axis] + 1;
    }

    private boolean inBox(int x, int y, int z) {
        return box == null || (x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2] && z <= box[5]);
    }

    /** Colour factor of what the crop cuts away. */
    private static final float CUT = 0.28f;

    /** Number of layers the layer buttons step through: height in 3D and top view, else the view's depth. */
    public int depth(ShapeParams params) {
        return depth(shown(display(params)));
    }

    private int depth(@Nullable Model m) {
        if (m == null || m.drawn().isEmpty()) return 0;
        int axis = switch (view) { case FRONT -> 2; case SIDE -> 0; default -> 1; };
        return m.max()[axis] - m.min()[axis] + 1;
    }

    public void stepLayer(ShapeParams params, int dir) {
        int depth = depth(params);
        if (depth <= 0) return;
        // -1 (all) → 0 → … → depth-1 → -1; coarse pictures move a whole cube at a time
        int step = model.unit() * model.lod();
        if (layer < 0) layer = dir > 0 ? 0 : depth - 1;
        else layer = layer + dir * step < 0 || layer + dir * step >= depth ? -1 : layer + dir * step;
    }

    /**
     * Shows layers up to the one a fraction of the way along the slice depth (0 the first, 1 the last); coarse pictures snap to a
     * whole cube. For a slider over the preview.
     */
    public void setLayerAt(ShapeParams params, double fraction) {
        int depth = depth(params);
        if (depth <= 0) return;
        int step = Math.max(1, model.unit() * model.lod());
        int index = (int) Math.round(Math.max(0, Math.min(1, fraction)) * (depth - 1));
        layer = Math.min(depth - 1, index / step * step);
    }

    /** Where {@link #layer} sits along the slice depth, 0 to 1 (1 while every layer shows). */
    public double layerFraction(ShapeParams params) {
        int depth = depth(params);
        if (depth <= 1 || layer < 0) return 1;
        return Math.min(1, (double) layer / (depth - 1));
    }

    public void nextView() {
        View[] views = View.values();
        view = views[(view.ordinal() + 1) % views.length];
        layer = -1;
    }

    public String layerText(ShapeParams params) {
        int depth = depth(params);
        if (depth > 0 && layer >= depth) layer = -1;
        return layer < 0 ? I18n.get("shapewright.screen.all_layers")
                : I18n.get(view == View.THREE_D ? "shapewright.screen.up_to_layer" : "shapewright.screen.layer", layer + 1, depth);
    }

    /** "N blocks · W × H × D", or that the schematic is still loading. */
    public String sizeText(ShapeParams params) {
        Model m = shown(display(params));
        if (pending != null && m != null) return I18n.get("shapewright.screen.loading"); // without a shape the middle says so
        if (m == null || m.drawn().isEmpty()) return I18n.get("shapewright.screen.nothing_to_build");
        int[] b = box;
        if (b != null && m.params().equals(display(params))) {
            // While cropping: what the box keeps
            int key = Arrays.hashCode(b);
            if (cropStatModel != m || cropStatKey != key) {
                long kept = 0;
                for (Cell c : m.drawn()) if (inBox(c.x(), c.y(), c.z())) kept++;
                cropStat = I18n.get("shapewright.screen.block_count", kept) + "  ·  " + (b[3] - b[0] + 1) + " × " + (b[4] - b[1] + 1)
                        + " × " + (b[5] - b[2] + 1) + " " + I18n.get("shapewright.screen.dimensions") + "  ·  " + I18n.get("shapewright.screen.crop_kept");
                cropStatModel = m;
                cropStatKey = key;
            }
            return cropStat;
        }
        if (modelText != m) {
            int[] min = m.min(), max = m.max();
            statText = I18n.get("shapewright.screen.block_count", m.tooBig() > 0 ? m.tooBig() : m.drawn().size()) + "  ·  "
                    + (max[0] - min[0] + 1) + " × " + (max[1] - min[1] + 1) + " × " + (max[2] - min[2] + 1)
                    + " " + I18n.get("shapewright.screen.dimensions")
                    + (m.tooBig() > 0 ? "  ·  " + I18n.get("shapewright.screen.too_big_to_build")
                    : m.cells().size() < m.drawn().size()
                    ? "  ·  " + I18n.get("shapewright.screen.over_axis_limit", m.cells().size(), m.maxAxis()) : "");
            long absent = m.tooBig() > 0 ? 0 : m.drawn().stream().filter(c -> isAbsent(m, c)).count();
            if (absent > 0) statText += "  ·  " + I18n.get("shapewright.screen.missing_blocks", absent);
            modelText = m;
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

    /** Draws the preview filling the given box; its sunken frame is drawn one pixel outside the box. */
    public void render(GuiGraphics g, Font font, int x, int y, int w, int h, ShapeParams params) {
        Model m = shown(display(params));
        updateBox(params, m);
        lastBoxX = x;
        lastBoxY = y;
        KitUi.cutout(g, x, y, w, h);
        if (m == null || m.drawn().isEmpty()) {
            String note = I18n.get(pending != null ? "shapewright.screen.loading" : "shapewright.screen.nothing_to_build");
            g.drawString(font, note, x + (w - font.width(note)) / 2, y + h / 2 - 4, WellParts.CUTOUT_MUTED, false);
            return;
        }
        int depth = depth(m);
        if (layer >= depth) layer = -1;
        if (view == View.THREE_D) render3D(g, x, y, w, h, m);
        else renderSlice(g, x, y, w, h, m, depth);
    }

    /** Solid cubes with a light per face direction, depth-tested, rotatable by dragging. */
    private void render3D(GuiGraphics g, int x, int y, int w, int h, Model m) {
        updateFaces(m);
        int fitHeight = resizeHandles.isEmpty() ? h : Math.max(h / 2, h - 64);
        float scale = zoom * 0.46f * Math.min(w, fitHeight) / facesRadius;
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
        boolean showGizmo = gizmo && io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.shouldShowGizmo();
        boolean showHandles = !resizeHandles.isEmpty() && m.tooBig() == 0;
        if (showGizmo || box != null || showHandles || !marks.isEmpty()) {
            // Always on top, like Blender's gizmo: clear depth so the shape cannot hide it
            RenderSystem.clear(256, Minecraft.ON_OSX);
            VertexConsumer overlay = g.bufferSource().getBuffer(RenderType.debugQuads());
            if (showGizmo) drawGizmo(overlay, matrix);
            if (box != null) drawCropBox(overlay, matrix);
            if (!marks.isEmpty()) drawMarks(overlay, matrix, m);
            if (showHandles) drawResizeHandles(overlay, matrix, m);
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
    static @Nullable VertexBuffer upload(@Nullable VertexBuffer old, RenderType type, Consumer<VertexConsumer> fill) {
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

    static void draw(@Nullable VertexBuffer buffer, RenderType type, Matrix4f modelView) {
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
        double[] origin = model == null ? null : model.origin();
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

    /** The marked boxes, grown a little in a big shape so a single block can still be seen. Those on lifted-off floors are left out. */
    private void drawMarks(VertexConsumer b, Matrix4f m, Model model) {
        float grow = facesRadius * 0.007f;
        for (int[] k : marks) {
            if (layer >= 0 && k[1] - model.min()[1] > layer) continue;
            box(b, m, new float[]{k[0] - grow, k[1] - grow, k[2] - grow}, new float[]{k[3] + 1 + grow, k[4] + 1 + grow, k[5] + 1 + grow}, withAlpha(MARK_COLOR, 0xF0));
        }
    }

    private static final int CROP_COLOR = 0xFFD23F;

    /** The crop box: amber edges, and a handle in the middle of each face to drag. */
    private void drawCropBox(VertexConsumer b, Matrix4f m) {
        float[] lo = {box[0], box[1], box[2]}, hi = {box[3] + 1, box[4] + 1, box[5] + 1};
        float t = Math.max(0.08f, facesRadius * 0.004f);
        int edge = withAlpha(CROP_COLOR, 0xD0);
        for (int a = 0; a < 3; a++) {
            int u = (a + 1) % 3, v = (a + 2) % 3;
            for (int i = 0; i < 2; i++) {
                for (int j = 0; j < 2; j++) {
                    float[] l = new float[3], h = new float[3];
                    l[a] = lo[a] - t;
                    h[a] = hi[a] + t;
                    l[u] = (i == 0 ? lo[u] : hi[u]) - t;
                    h[u] = l[u] + 2 * t;
                    l[v] = (j == 0 ? lo[v] : hi[v]) - t;
                    h[v] = l[v] + 2 * t;
                    box(b, m, l, h, edge);
                }
            }
        }
        int[] colors = {X_COLOR, Y_COLOR, Z_COLOR};
        float s = Math.max(0.7f, facesRadius * 0.025f);
        for (int handle = 0; handle < 6; handle++) {
            boolean lit = cropHover == handle || cropActive == handle;
            float k = lit ? 1.5f : 1f;
            float[] c = faceCenter(handle / 2, handle % 2 == 1);
            int color = withAlpha(lit ? brighten(colors[handle / 2]) : colors[handle / 2], lit ? 0xF0 : 0xD0);
            box(b, m, new float[]{c[0] - s * k, c[1] - s * k, c[2] - s * k}, new float[]{c[0] + s * k, c[1] + s * k, c[2] + s * k}, color);
        }
    }

    /** The middle of a face of the shape's bounding box, in cell coordinates. */
    private static float[] boundsFace(int[] lo, int[] hi, int axis, boolean high) {
        float[] c = new float[3];
        for (int a = 0; a < 3; a++) c[a] = (lo[a] + hi[a] + 1) / 2f;
        c[axis] = high ? hi[axis] + 1 : lo[axis];
        return c;
    }

    /**
     * The resize handles: the shape's bounding box as thin pale edges, and on the middle of each handle's face a cube in the axis
     * colour with a smaller one beyond it, pointing outwards. The one under the mouse (or being dragged) is bigger and brighter.
     */
    private void drawResizeHandles(VertexConsumer b, Matrix4f m, Model model) {
        int[] lo = model.min(), hi = model.max();
        float[] bl = {lo[0], lo[1], lo[2]}, bh = {hi[0] + 1, hi[1] + 1, hi[2] + 1};
        float t = Math.max(0.05f, facesRadius * 0.003f);
        int edge = withAlpha(0xFFFFFF, 0x60);
        for (int a = 0; a < 3; a++) {
            int u = (a + 1) % 3, v = (a + 2) % 3;
            for (int i = 0; i < 2; i++) {
                for (int j = 0; j < 2; j++) {
                    float[] l = new float[3], h = new float[3];
                    l[a] = bl[a] - t;
                    h[a] = bh[a] + t;
                    l[u] = (i == 0 ? bl[u] : bh[u]) - t;
                    h[u] = l[u] + 2 * t;
                    l[v] = (j == 0 ? bl[v] : bh[v]) - t;
                    h[v] = l[v] + 2 * t;
                    box(b, m, l, h, edge);
                }
            }
        }
        int[] colors = {X_COLOR, Y_COLOR, Z_COLOR};
        float s = Math.max(0.6f, facesRadius * 0.022f);
        for (ResizeHandle handle : resizeHandles) {
            boolean lit = resizeHover == handle.id() || resizeActive == handle.id();
            float k = lit ? 1.5f : 1f;
            float[] c = boundsFace(lo, hi, handle.axis(), handle.high());
            int color = withAlpha(lit ? brighten(colors[handle.axis()]) : colors[handle.axis()], lit ? 0xF0 : 0xD8);
            box(b, m, new float[]{c[0] - s * k, c[1] - s * k, c[2] - s * k}, new float[]{c[0] + s * k, c[1] + s * k, c[2] + s * k}, color);
            // A smaller cube further out, so the handle reads as something to pull
            float[] tip = c.clone();
            tip[handle.axis()] += (handle.high() ? 1 : -1) * s * (k + 1.1f);
            float ts = s * 0.55f * k;
            box(b, m, new float[]{tip[0] - ts, tip[1] - ts, tip[2] - ts}, new float[]{tip[0] + ts, tip[1] + ts, tip[2] + ts}, color);
        }
    }

    /** Which resize handle the mouse is over (screen position): its id, or -1. Only in 3D. */
    public int pickResize(double mx, double my) {
        if (view != View.THREE_D || resizeHandles.isEmpty() || facesModel == null || facesModel.tooBig() > 0) return -1;
        int[] lo = facesModel.min(), hi = facesModel.max();
        int best = -1;
        double bestDist = 11; // pixels
        for (ResizeHandle handle : resizeHandles) {
            float[] c = boundsFace(lo, hi, handle.axis(), handle.high());
            float[] at = project(c[0], c[1], c[2]);
            double d = Math.hypot(mx - at[0], my - at[1]);
            if (d < bestDist) {
                bestDist = d;
                best = handle.id();
            }
        }
        return best;
    }

    /** The middle of one face of the crop box, in cell coordinates. */
    private float[] faceCenter(int axis, boolean high) {
        float[] c = new float[3];
        for (int a = 0; a < 3; a++) c[a] = (box[a] + box[3 + a] + 1) / 2f;
        c[axis] = high ? box[3 + axis] + 1 : box[axis];
        return c;
    }

    /**
     * Which crop box handle the mouse is over (screen position): in 3D the dot in the middle of a face, in a slice
     * view an edge of the box. {@code axis * 2} is a low side, {@code axis * 2 + 1} a high side; -1 for none.
     */
    public int pickCrop(double mx, double my) {
        if (box == null) return -1;
        int best = -1;
        if (view == View.THREE_D) {
            double bestDist = 10; // pixels
            for (int handle = 0; handle < 6; handle++) {
                float[] c = faceCenter(handle / 2, handle % 2 == 1);
                float[] at = project(c[0], c[1], c[2]);
                double d = Math.hypot(mx - at[0], my - at[1]);
                if (d < bestDist) { bestDist = d; best = handle; }
            }
            return best;
        }
        float[] r = sliceRect();
        if (r == null) return -1;
        int a0 = sliceAxes[0], a1 = sliceAxes[1];
        boolean upIsHigh = sliceFlip; // y grows up on screen in the front and side views
        double bestDist = 5;
        double[][] edges = {
                {a0 * 2, r[0], r[1], r[0], r[3]}, {a0 * 2 + 1, r[2], r[1], r[2], r[3]},
                {a1 * 2 + (upIsHigh ? 1 : 0), r[0], r[1], r[2], r[1]}, {a1 * 2 + (upIsHigh ? 0 : 1), r[0], r[3], r[2], r[3]}};
        for (double[] e : edges) {
            double d = segmentDistance(mx, my, e[1], e[2], e[3], e[4]);
            if (d < bestDist) { bestDist = d; best = (int) e[0]; }
        }
        return best;
    }

    /** Blocks a screen drag of (dx, dy) pixels moves a crop box face along its axis (not rounded); 0 when the view cannot move it. */
    public double cropDragBlocks(int handle, double dx, double dy) {
        int axis = handle / 2;
        if (view == View.THREE_D) return dragAlongAxis(axis, dx, dy);
        if (axis == sliceAxes[0]) return dx / lastSliceScale;
        if (axis == sliceAxes[1]) return (sliceFlip ? -dy : dy) / lastSliceScale;
        return 0;
    }

    /** The crop box in the slice view as screen x0, y0, x1, y1 (the box's two in-plane sides), or null. */
    private float[] sliceRect() {
        if (box == null || slicePps <= 0) return null;
        int a0 = sliceAxes[0], a1 = sliceAxes[1];
        float x0 = lastBoxX + sliceOx + (box[a0] - sliceMin[a0]) * slicePps;
        float x1 = lastBoxX + sliceOx + (box[3 + a0] + 1 - sliceMin[a0]) * slicePps;
        float y0, y1;
        if (sliceFlip) {
            y0 = lastBoxY + sliceOy + (sliceExtentV - (box[3 + a1] + 1 - sliceMin[a1])) * slicePps;
            y1 = lastBoxY + sliceOy + (sliceExtentV - (box[a1] - sliceMin[a1])) * slicePps;
        } else {
            y0 = lastBoxY + sliceOy + (box[a1] - sliceMin[a1]) * slicePps;
            y1 = lastBoxY + sliceOy + (box[3 + a1] + 1 - sliceMin[a1]) * slicePps;
        }
        return new float[]{x0, y0, x1, y1};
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

    /** What the colors depend on besides the shape. Resolving the palette scans the inventory: look again a few times a second, not every frame. */
    private Object paletteKey() {
        long now = System.currentTimeMillis();
        if (cachedPaletteKey == null || now - paletteKeyTime > 250 || overridePalette != null) {
            cachedPaletteKey = List.of(paletteBlocks(), overridePalette != null ? overridePalette : PaletteClientState.getPalette(),
                    BlockColorCache.colors().size());
            paletteKeyTime = now;
        }
        return cachedPaletteKey;
    }

    /** Rebuilds the visible-face list when the shape or the shown layers change. */
    private void updateFaces(Model m) {
        Object paletteKey = paletteKey();
        int boxKey = Arrays.hashCode(box);
        if (m == facesModel && layer == facesLayer && highlight == facesHighlight && boxKey == facesBoxKey && paletteKey.equals(facesPalette)) return;
        facesBoxKey = boxKey;
        facesModel = m;
        facesLayer = layer;
        facesHighlight = highlight;
        facesPalette = paletteKey;
        int minY = m.min()[1], maxY = m.max()[1];
        int size = m.unit() * m.lod(); // blocks along one side of a cube

        Map<Cell, Cell> shown = m.voxels();
        if (layer >= 0) {
            List<Cell> below = new ArrayList<>();
            for (Cell c : m.drawn()) if (c.y() * m.unit() - minY <= layer) below.add(c);
            shown = shrink(below, m.lod());
        }

        float[] lo = {m.min()[0], m.min()[1], m.min()[2]};
        float[] hi = {m.max()[0] + 1, m.max()[1] + 1, m.max()[2] + 1};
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
        // The cells as blocks, for textures that join up with their neighbours; a cube that stands for several blocks has none
        Map<Cell, Cell> cells = shown;
        Map<Cell, BlockState> states = new HashMap<>();
        PreviewLevel around = size > 1 ? null : new PreviewLevel(Minecraft.getInstance().level, p -> {
            Cell cell = cells.get(new Cell(p.getX(), p.getY(), p.getZ()));
            return cell == null ? null : states.computeIfAbsent(cell, k -> cellState(m, k, minY, maxY));
        });
        for (var entry : shown.entrySet()) {
            Cell at = entry.getKey(), c = entry.getValue(); // where the cube is, and the block it takes after
            BlockState state = cellState(m, c, minY, maxY);
            BlockFaces.FaceTex[] tex = state != null ? blockFaces.of(state) : null;
            boolean topLayer = layer >= 0 && c.y() * m.unit() - minY > layer - size;
            float cut = inBox(at.x() * size + size / 2, at.y() * size + size / 2, at.z() * size + size / 2) ? 1f : CUT; // what a crop removes
            float checker = ((at.x() + at.y() + at.z()) & 1) == 1 ? 0.88f : 1f; // alternating shades make blocks countable
            for (int d = 0; d < 6; d++) {
                if (shown.containsKey(new Cell(at.x() + dirs[d][0], at.y() + dirs[d][1], at.z() + dirs[d][2]))) continue;
                float dim = (layer >= 0 && !topLayer ? 0.6f : 1f) * cut; // layers below the chosen one are dimmed
                Integer label = m.labels().get(c);
                boolean lit = label != null && label == highlight;
                List<BlockFaces.Joined> joined = around == null || state == null ? List.of()
                        : blockFaces.joined(state, new BlockPos(at.x(), at.y(), at.z()), around, d);
                for (BlockFaces.Joined j : joined) {
                    j.face()[12] = shade(lit ? mix(j.tex().tint(), 0x3FA9FF, 0.55f) : j.tex().tint(), light[d] * dim);
                    out.add(j.face());
                    sprites.add(j.tex().sprite());
                }
                if (!joined.isEmpty()) continue;
                float[] f = new float[21];
                for (int v = 0; v < 4; v++) {
                    f[v * 3] = (at.x() + corners[d][v][0]) * size;
                    f[v * 3 + 1] = (at.y() + corners[d][v][1]) * size;
                    f[v * 3 + 2] = (at.z() + corners[d][v][2]) * size;
                    float[] k = corners[d][v];
                    f[13 + v * 2] = d < 2 || d >= 4 ? k[0] : k[2];
                    f[14 + v * 2] = d < 2 ? k[2] : 1 - k[1];
                }
                BlockFaces.FaceTex ft = tex != null ? tex[d] : null;
                if (ft != null && ft.sprite() != null) {
                    // Real texture: tint (grass, leaves) and the edited-part highlight multiply it, no checker shading
                    int base = ft.tint();
                    if (lit) base = mix(base, 0x3FA9FF, 0.55f);
                    f[12] = shade(base, light[d] * dim);
                    sprites.add(ft.sprite());
                } else {
                    f[12] = shade(cellColor(m, c, minY, maxY), light[d] * checker * dim);
                    sprites.add(null);
                }
                out.add(f);
            }
        }
        faces = out.toArray(new float[0][]);
        faceSprites = sprites.toArray(new TextureAtlasSprite[0]);
    }

    /** The slice's rectangles (x, y, width, height from the box corner, then color), worked out only when it changes. */
    private int[] slice = new int[0];
    private Object sliceKey;

    /** Slice (or projection when all layers) through the chosen plane. */
    private void renderSlice(GuiGraphics g, int x, int y, int w, int h, Model m, int depth) {
        Object key = Arrays.asList(System.identityHashCode(m), view, layer, highlight, paletteKey(), w, h, Arrays.hashCode(box));
        if (!key.equals(sliceKey)) {
            slice = slice(w, h, m, depth);
            sliceKey = key;
        }
        g.drawManaged(() -> {
            for (int i = 0; i < slice.length; i += 5) {
                g.fill(x + slice[i], y + slice[i + 1], x + slice[i] + slice[i + 2], y + slice[i + 1] + slice[i + 3], slice[i + 4]);
            }
        });
        drawSliceBox(g);
    }

    /** The crop box over a slice view: an amber rectangle, thicker where the mouse is over an edge or one is dragged. */
    private void drawSliceBox(GuiGraphics g) {
        float[] r = sliceRect();
        if (r == null) return;
        int x0 = Math.round(r[0]), y0 = Math.round(r[1]), x1 = Math.round(r[2]), y1 = Math.round(r[3]);
        int color = 0xFF000000 | CROP_COLOR;
        g.fill(x0 - 1, y0 - 1, x1 + 1, y0, color);
        g.fill(x0 - 1, y1, x1 + 1, y1 + 1, color);
        g.fill(x0 - 1, y0, x0, y1, color);
        g.fill(x1, y0, x1 + 1, y1, color);
        int a0 = sliceAxes[0], a1 = sliceAxes[1];
        int lit = cropActive >= 0 ? cropActive : cropHover;
        int hot = 0xFFFFFFFF;
        if (lit == a0 * 2) g.fill(x0 - 2, y0 - 1, x0 + 1, y1 + 1, hot);
        else if (lit == a0 * 2 + 1) g.fill(x1 - 1, y0 - 1, x1 + 2, y1 + 1, hot);
        else if (lit == a1 * 2 + (sliceFlip ? 1 : 0)) g.fill(x0 - 1, y0 - 2, x1 + 1, y0 + 1, hot);
        else if (lit == a1 * 2 + (sliceFlip ? 0 : 1)) g.fill(x0 - 1, y1 - 1, x1 + 1, y1 + 2, hot);
    }

    /** Where the last slice drew the shape (pixels from the preview's corner, pixels per block), for the crop box. */
    private int sliceOx, sliceOy;
    private float slicePps;
    private int sliceExtentV;
    private int[] sliceAxes = {0, 1, 2}, sliceMin = new int[3];
    private boolean sliceFlip;

    private int[] slice(int w, int h, Model m, int depth) {
        // Axes of the view: (horizontal, vertical-on-screen, depth)
        int[] axes = switch (view) {
            case FRONT -> new int[]{0, 1, 2};
            case SIDE -> new int[]{2, 1, 0};
            default -> new int[]{0, 2, 1};
        };
        boolean flipVertical = view != View.TOP; // y up on screen
        int[] min = m.min(), max = m.max();
        int blocksU = max[axes[0]] - min[axes[0]] + 1, blocksV = max[axes[1]] - min[axes[1]] + 1;
        // Blocks per grid square: more than one for coarse pictures and builds wider than the box in pixels
        int square = Math.max(m.unit(), Math.max(up(blocksU, Math.max(1, w - 4)), up(blocksV, Math.max(1, h - 4))));
        int spanU = up(blocksU, square), spanV = up(blocksV, square);
        int scale = Math.max(1, Math.min((w - 4) / spanU, (h - 4) / spanV));
        lastSliceScale = (float) scale / square;
        int ox = (w - spanU * scale) / 2, oy = (h - spanV * scale) / 2;
        sliceOx = ox;
        sliceOy = oy;
        slicePps = lastSliceScale;
        sliceExtentV = spanV * square;
        sliceAxes = axes;
        sliceMin = min;
        sliceFlip = flipVertical;

        // Nearest-to-viewer depth per column (projection), or the chosen slice
        int[] top = new int[spanU * spanV];
        Cell[] topCell = new Cell[spanU * spanV];
        Arrays.fill(top, Integer.MIN_VALUE);
        for (Cell c : m.drawn()) {
            int[] v = {c.x() * m.unit(), c.y() * m.unit(), c.z() * m.unit()};
            int d = v[axes[2]] - min[axes[2]];
            int u = Math.floorDiv(v[axes[0]] - min[axes[0]], square), wv = Math.floorDiv(v[axes[1]] - min[axes[1]], square);
            int i = Math.max(0, Math.min(spanU - 1, u)) * spanV + Math.max(0, Math.min(spanV - 1, wv));
            if (layer >= 0) {
                if (d <= layer && d > layer - m.unit()) { top[i] = d; topCell[i] = c; }
                else if (d <= layer - m.unit() && d > layer - 2 * m.unit() && topCell[i] == null) top[i] = -2; // ghost of the layer below
            } else if (d > top[i]) {
                top[i] = d;
                topCell[i] = c;
            }
        }
        boolean fine = scale > 3; // big enough for gaps and checker shading; otherwise equal neighbours join up
        List<int[]> rects = new ArrayList<>();
        for (int u = 0; u < spanU; u++) {
            int[] run = null;
            for (int row = 0; row < spanV; row++) {
                int wv = flipVertical ? spanV - 1 - row : row;
                int i = u * spanV + wv;
                int d = top[i];
                if (d == Integer.MIN_VALUE) { run = null; continue; }
                int color;
                if (topCell[i] == null) {
                    color = 0xFF3A3A3A;
                } else {
                    float light = layer >= 0 ? 1f : 0.55f + 0.45f * Math.min(1f, (d + 1f) / depth);
                    if (fine && ((u + wv + d) & 1) == 1) light *= 0.85f; // alternating shades make blocks countable
                    if (!inBox(topCell[i].x() * m.unit(), topCell[i].y() * m.unit(), topCell[i].z() * m.unit())) light *= CUT; // cut away by the crop
                    color = shade(cellColor(m, topCell[i], min[1], max[1]), light);
                }
                if (!fine && run != null && run[4] == color) {
                    run[3] += scale;
                    continue;
                }
                run = new int[]{ox + u * scale, oy + row * scale, scale - (fine ? 1 : 0), scale - (fine ? 1 : 0), color};
                rects.add(run);
            }
        }
        int[] out = new int[rects.size() * 5];
        for (int i = 0; i < rects.size(); i++) System.arraycopy(rects.get(i), 0, out, i * 5, 5);
        return out;
    }

    private static int up(int size, int per) {
        return Math.max(1, (size + per - 1) / per);
    }

    private final BlockFaces blockFaces = new BlockFaces();

    /** The block each cell would become: its own block, else the held block; null when nothing is chosen (flat color). */
    private @Nullable BlockState cellState(Model m, Cell c, int minY, int maxY) {
        BlockState saved = m.materials().get(c);
        if (saved != null && !m.axle().contains(c) && !hasPartBlock(m, c)) return saved;
        Item item = cellItem(m, c, minY, maxY);
        if (item == null) item = heldBlock();
        return item instanceof BlockItem b ? b.getBlock().defaultBlockState() : null;
    }

    /** The block color a cell gets: from its own block when it has one, else the plain preview color. */
    private int cellColor(Model m, Cell c, int minY, int maxY) {
        if (isAbsent(m, c)) return MISSING_COLOR;
        Item item = cellItem(m, c, minY, maxY);
        int color = item != null ? BlockColorCache.colorOf(item) : BLOCK_COLOR;
        Integer label = m.labels().get(c);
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
