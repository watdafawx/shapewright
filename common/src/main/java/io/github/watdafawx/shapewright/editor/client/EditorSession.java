package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
import io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorRegenC2SPacket;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import net.minecraft.core.BlockPos;
import java.io.IOException;
import java.nio.file.Path;
import io.github.watdafawx.shapewright.network.EditorPathC2SPacket;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.editor.Noise;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.PaletteFill;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket;
import io.github.watdafawx.shapewright.network.EditorMoveC2SPacket;
import io.github.watdafawx.shapewright.editor.Wand;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.EditorMath;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.hud.BuildHud;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.network.EditorEditC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The editor while it is open: camera, selection and chosen blocks. It outlives the screen, so opening the
 * block picker or the history keeps the view.
 */
public final class EditorSession {

    private static final EditorCamera CAMERA = new EditorCamera();
    /** The selection of each dimension, until the world is left. */
    private static final Map<ResourceKey<Level>, Region> SELECTIONS = new HashMap<>();
    /** Ids of the selections sent to the server: none is used twice, and none is 0. */
    private static int uploads = (int) System.nanoTime();

    /** What the mouse does while no brush is in hand. */
    enum Pick { BOX, WAND, LASSO, MOVE, PATH, PASTE }

    static Pick pick = Pick.BOX;
    /** How the next pick joins the selection. */
    static Region.Combine combine = Region.Combine.REPLACE;
    static Picker.Match match = Picker.Match.BLOCK;
    static Wand.Reach reach = Wand.Reach.FACES;
    static boolean surfaceOnly;
    static int lassoDepth = 1;
    static boolean moveCopy, moveAir, pasteAir;
    /** Moves and pastes take frames, paintings and armour stands along. */
    static boolean entities = true;
    /** The Regenerate section: unfolded, and what it is set to. */
    static boolean regenOpen, regenChunks, regenNewSeed, regenGaps;
    /** The section of buttons that change the selection itself. */
    static boolean adjustOpen;
    /** The lasso paints over blocks instead of drawing a loop. */
    static boolean lassoBrush;
    static int selectRadius = 3;
    /** Where else edits are made, and the height to show it at. */
    static Symmetry symmetry = Symmetry.NONE;
    static int symmetryY;
    /** Whether a line has been placed, in this dimension. */
    private static boolean symmetryPlaced;
    /** What was last copied, and the low corner it came from; kept until the world is left. */
    static @Nullable EditorClip clip;
    static BlockPos clipCorner = BlockPos.ZERO;
    /** The library schematic being placed, null when the paste is of what was copied. */
    static @Nullable SchematicPaste schematic;

    static BlockState fillWith = Blocks.STONE.defaultBlockState();
    static @Nullable Block replaceFrom;
    static BlockState replaceTo = Blocks.COBBLESTONE.defaultBlockState();
    /** A building palette in place of {@link #fillWith} (slot 0) or {@link #replaceTo} (slot 2), by slot. */
    static final @Nullable BlockPalette[] patterns = new BlockPalette[3];
    static boolean airOnly;
    static boolean keepShape = true;
    /** Camera flying speed, as a factor of the usual. */
    static double speed = 1;

    /** What the Paint brush puts down: blocks, a biome, or copies of the copy. */
    enum PaintMode { BLOCKS, BIOME, SCATTER }

    static PaintMode paintMode = PaintMode.BLOCKS;
    /** The biome brush: what it paints, how far up and down, or the whole height. */
    static @Nullable ResourceLocation brushBiome;
    static int biomeHeight = 16;
    static boolean biomeColumn;
    /** The scatter brush: empty blocks between copies, and whether each is turned or mirrored by chance. */
    static int spacing = 4;
    static boolean randomTurns = true, randomMirror = true;
    private static @Nullable EditorClip measured;
    private static Scatter.@Nullable Shape shape;

    /** The copy as the scatter brush would put it down, without its air; null when nothing is copied. */
    static Scatter.@Nullable Shape copyShape() {
        if (clip != measured) {
            measured = clip;
            shape = clip == null ? null
                    : Scatter.shape(clip, id -> !Block.stateById(id).isAir(), Clip.Transform.NONE);
        }
        return shape;
    }

    /** The brush in hand, or null while selecting. */
    static @Nullable BrushTool tool;
    static int radius = 6, flat = 100, smooth = 50, natural = 40, strength = 50, depth = 1, band = 3;
    /** FLATTEN levels to this instead of to where the stroke starts. */
    static @Nullable Integer lockedHeight;
    /** FLATTEN runs a ramp from {@link #slopeFrom} to where the stroke starts. */
    static boolean slope;
    /** The block of ground the ramp leads from. */
    static @Nullable BlockPos slopeFrom;
    /** FLATTEN slope finishes the ramp with slabs and stairs of {@link #stepMaterial}. */
    static boolean slopeSteps;
    static Block stepMaterial = Blocks.STONE_BRICKS;
    /** RAISE and LOWER sculpt 3D surfaces instead of columns of ground. */
    static boolean sculpt3d;
    /** SMOOTH evens ground out, roughens a 3D surface, or melts what sticks out. */
    static BrushSettings.Mode smoothMode = BrushSettings.Mode.GROUND;
    /** The mix Paint and paths use, and Fill and Replace when asked: blocks, each with its share. */
    static final @Nullable BlockState[] paint = {Blocks.GRAVEL.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState(), null, null};
    static final int[] shares = {60, 40, 30, 20};
    static Noise noise = Noise.PATCHES;
    static int scale = 3;
    /** Fill and Replace put down the mix instead of one block. */
    static boolean useMix;

    /** The mask: the blocks it names (or leaves alone), the heights and slopes it keeps to. */
    static final @Nullable BlockState[] maskBlocks = new BlockState[4];
    static boolean maskExcept, maskSurface, maskOpen;
    static @Nullable Integer maskMinY, maskMaxY;
    static int maskMinSlope, maskMaxSlope = 90;

    static PathSettings.Mode pathMode = PathSettings.Mode.ROAD;
    static int pathWidth = 3, pathBlend = 3, pathOffset, pathSag;
    static boolean pathLevel = true, pathReplace, pathSteps;
    static boolean naturalOnly = true, clearPlants = true, inSelection;

    /** The palette a slot fills from, with the blocks the player holds now; null when it names one block. */
    static @Nullable PaletteFill patternFill(int slot) {
        Player player = Minecraft.getInstance().player;
        if (useMix || patterns[slot] == null || player == null) return null;
        PaletteFill fill = PaletteFill.of(patterns[slot], player);
        return fill.isEmpty() ? null : fill;
    }

    static Mix mix() {
        List<Integer> states = new ArrayList<>(), portions = new ArrayList<>();
        for (int i = 0; i < paint.length; i++) {
            if (paint[i] == null) continue;
            states.add(Block.getId(paint[i]));
            portions.add(shares[i]);
        }
        return new Mix(states, portions, noise, scale);
    }

    static Mask mask() {
        List<Integer> blocks = new ArrayList<>();
        for (BlockState state : maskBlocks) {
            if (state != null) blocks.add(Block.getId(state));
        }
        return new Mask(blocks, maskExcept, maskMinY == null ? Mask.NO_MIN : maskMinY,
                maskMaxY == null ? Mask.NO_MAX : maskMaxY, maskMinSlope, maskMaxSlope, maskSurface);
    }

    static void clearMask() {
        Arrays.fill(maskBlocks, null);
        maskExcept = maskSurface = false;
        maskMinY = maskMaxY = null;
        maskMinSlope = 0;
        maskMaxSlope = 90;
    }

    static PathSettings pathSettings() {
        return new PathSettings(pathMode, pathWidth, pathLevel, pathBlend, pathOffset, pathSag, pathReplace,
                clearPlants, naturalOnly, pathSteps);
    }

    /** Active mode for the current brush tool. */
    static BrushSettings.Mode brushMode() {
        if (tool == null) return BrushSettings.Mode.GROUND;
        return switch (tool) {
            case RAISE, LOWER -> sculpt3d ? BrushSettings.Mode.SCULPT : BrushSettings.Mode.GROUND;
            case SMOOTH -> smoothMode;
            case FLATTEN, PAINT -> BrushSettings.Mode.GROUND;
        };
    }

    /** What a stroke started now would go by. */
    static BrushSettings settings(int targetY, @Nullable BrushSettings.Slope ramp) {
        boolean stepped = tool == BrushTool.FLATTEN && ramp != null && slopeSteps;
        ResourceLocation material = stepped ? BuiltInRegistries.BLOCK.getKey(stepMaterial) : null;
        return new BrushSettings(tool, radius, flat, smooth, natural, strength, targetY, depth, mix(), naturalOnly,
                clearPlants, inSelection ? selection() : null, mask(), ramp, brushMode(), stepped, material);
    }

    /** Sends the path to be built, and clears its points for the next. */
    static void buildPath() {
        if (running()) return;
        PathSettings settings = pathSettings();
        if (PathTool.points.size() < 2) {
            say(Component.translatable("shapewright.editor.too_few_points"), HudModel.Tone.BAD);
            return;
        }
        Services.NETWORK.sendPayloadToServer(new EditorPathC2SPacket(PathTool.through(settings.mode()), settings,
                mix(), mask()));
        PathTool.clear();
    }

    private static @Nullable EditorScreen screen;
    private static @Nullable ResourceKey<Level> dimension;
    /** Another screen of ours is up (picker, history): the session waits for it. */
    private static boolean away;
    private static boolean hidGui, cullBefore;

    private static @Nullable Component status;
    private static HudModel.Tone statusTone = HudModel.Tone.PLAIN;
    private static long statusAt;
    private static long done, total;
    /** Counts up when an edit ends, so the block counts are taken again. */
    private static int finishedEdits;

    /** The view's half height at distance 1 and its width over height, as last drawn. */
    private static double tanHalfY = Math.tan(Math.toRadians(35)), aspect = 16 / 9.0;

    private EditorSession() {}

    /** The block Replace changes, null when none is set. */
    public static @Nullable Block replaceFrom() {
        return replaceFrom;
    }

    public static boolean isOpen() {
        return screen != null;
    }

    /**
     * Ahead of every other listener for a key press: with the editor up, undo and redo keys end here.
     *
     * @return true when the press was taken
     */
    public static boolean takeUndoKey(int key, int scanCode) {
        return screen != null && Minecraft.getInstance().screen == screen && screen.undoKey(key, scanCode);
    }

    public static EditorCamera camera() {
        return CAMERA;
    }

    static double tanHalfY() {
        return tanHalfY;
    }

    static double aspect() {
        return aspect;
    }

    static void setView(double newTanHalfY, double newAspect) {
        tanHalfY = newTanHalfY;
        aspect = newAspect;
    }

    /** Where a point of the world shows in the editor's view, -1 to 1 across and up, or null behind the camera. */
    public static double @Nullable [] project(Vec3 point) {
        return EditorMath.project(CAMERA.position(), CAMERA.yaw(), CAMERA.pitch(), tanHalfY, aspect, point);
    }

    public static @Nullable Region region() {
        Level level = Minecraft.getInstance().level;
        return level == null ? null : SELECTIONS.get(level.dimension());
    }

    /** The box around the selection. */
    public static @Nullable BlockBox selection() {
        Region region = region();
        return region == null ? null : region.box();
    }

    public static void select(@Nullable BlockBox box) {
        selectRegion(box == null ? null : Region.of(box));
    }

    public static void selectRegion(@Nullable Region region) {
        Level level = Minecraft.getInstance().level;
        if (level == null) return;
        if (region == null) SELECTIONS.remove(level.dimension());
        else SELECTIONS.put(level.dimension(), region);
    }

    /** Joins {@code picked} to the selection, or says that the two are too big to join. */
    static void join(@Nullable Region picked, Region.Combine how) {
        Region current = region();
        long most = ServerConfig.INSTANCE.editorMaxBlocks;
        // Joining goes block by block, which a box of billions cannot take
        if (how != Region.Combine.REPLACE && (current != null && current.size() > most
                || picked != null && picked.size() > most)) {
            say(Component.translatable("shapewright.editor.too_big_to_join"), HudModel.Tone.BAD);
            return;
        }
        selectRegion(Region.combine(current, picked, how));
    }

    // -------------------------------------------------------------------------
    // Opening and closing
    // -------------------------------------------------------------------------

    public static void open() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || isOpen()) return;
        if (!EditorServer.allowed(mc.player)) {
            BuildHud.toast(Component.translatable("shapewright.editor.not_allowed"), HudModel.Tone.BAD);
            return;
        }
        var view = mc.gameRenderer.getMainCamera();
        CAMERA.place(view.isInitialized() ? view.getPosition() : mc.player.getEyePosition(),
                mc.player.getYRot(), mc.player.getXRot());
        MoveTool.close();
        if (mc.level.dimension() != dimension) {
            symmetry = Symmetry.NONE;
            symmetryPlaced = false;
            slopeFrom = null;
        }
        setSymmetry(symmetry);
        hidGui = mc.options.hideGui;
        cullBefore = mc.smartCull;
        mc.options.hideGui = true;
        dimension = mc.level.dimension();
        status = null;
        total = 0;
        away = false;
        screen = new EditorScreen();
        mc.setScreen(screen);
        ViewAids.relight();
    }

    public static void close() {
        if (screen == null) return;
        Minecraft mc = Minecraft.getInstance();
        EditorScreen closing = screen;
        screen = null;
        mc.options.hideGui = hidGui;
        mc.smartCull = cullBefore;
        closing.letGo();
        ViewAids.close();
        MoveTool.close();
        schematic = null;
        SelectionMask.close();
        PathTool.drop();
        if (mc.screen == closing) mc.setScreen(null);
    }

    /** Shows one of the mod's screens over the editor; closing it comes back here. */
    /** For the kit-screens self-test: one of the list windows over the open editor ("analyze", "biome" or "operations"). */
    public static @Nullable Screen listForTest(String which) {
        Region region = region();
        if (screen == null || region == null) return null;
        away = true;
        return switch (which) {
            case "analyze" -> new AnalyzeScreen(screen, region);
            case "biome" -> new BiomeScreen(screen, region);
            case "operations" -> new OperationsScreen(screen);
            default -> null;
        };
    }

    static void visit(Screen other) {
        away = true;
        Minecraft.getInstance().setScreen(other);
    }

    /** Every client tick. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            SELECTIONS.clear();
            clip = null;
            schematic = null;
            slopeFrom = null;
            dimension = null;
            ViewAids.forget();
        }
        if (screen == null) return;
        if (mc.player == null || mc.level == null || mc.level.dimension() != dimension
                || mc.player.isDeadOrDying() || !EditorServer.allowed(mc.player)) {
            close();
            return;
        }
        // The player may have been made anew, or real night vision run out
        ViewAids.relight();
        if (mc.screen == screen) away = false;
        else if (!away) close(); // something else took over
        else if (mc.screen == null) mc.setScreen(screen);
    }

    // -------------------------------------------------------------------------
    // Edits
    // -------------------------------------------------------------------------

    static void edit(EditOp op) {
        Region region = region();
        if (region == null) return;
        BlockBox box = region.box();
        EditRequest request = switch (op) {
            case FILL -> EditRequest.fill(box, fillWith, airOnly);
            case DELETE -> EditRequest.delete(box);
            case DRAIN -> EditRequest.drain(box);
            case REPLACE -> replaceFrom == null ? null : EditRequest.replace(box,
                    BuiltInRegistries.BLOCK.getKey(replaceFrom), replaceTo, keepShape);
            default -> EditRequest.operation(box, op, fillWith);
        };
        if (request == null) {
            say(Component.translatable("shapewright.editor.no_source"), HudModel.Tone.BAD);
            return;
        }
        if (useMix && (op == EditOp.FILL || op == EditOp.REPLACE)) {
            if (mix().isEmpty()) {
                say(Component.translatable("shapewright.editor.no_paint"), HudModel.Tone.BAD);
                return;
            }
            request = request.withMix(mix());
        }
        int slot = op == EditOp.FILL ? 0 : op == EditOp.REPLACE ? 2 : -1;
        if (!useMix && slot >= 0 && patterns[slot] != null) {
            if (patternFill(slot) == null) {
                say(Component.translatable("shapewright.editor.empty_palette"), HudModel.Tone.BAD);
                return;
            }
            request = request.withPattern(patterns[slot]);
        }
        edit(request);
    }

    static void edit(EditRequest request) {
        Region region = region();
        if (region == null) return;
        int id = upload(region);
        if (id >= 0) {
            Services.NETWORK.sendPayloadToServer(new EditorEditC2SPacket(request.withMask(mask()).withSelection(id)));
        }
    }

    /**
     * Sends a selection that is not a box ahead of the request that works on it.
     *
     * @return what the request names it by: 0 for a box, -1 when it cannot be sent
     */
    private static int upload(Region region) {
        if (region.isBox()) return 0;
        long[] cubes = region.voxels().cubeKeys();
        int size = EditorSelectionC2SPacket.CUBES;
        int parts = (cubes.length + size - 1) / size;
        if (region.size() > ServerConfig.INSTANCE.editorMaxBlocks || parts > EditorSelectionC2SPacket.MAX_PARTS) {
            say(Component.translatable("shapewright.editor.too_big", ServerConfig.INSTANCE.editorMaxBlocks), HudModel.Tone.BAD);
            return -1;
        }
        if (++uploads <= 0) uploads = 1;
        for (int part = 0; part < parts; part++) {
            long[] some = Arrays.copyOfRange(cubes, part * size, Math.min(cubes.length, (part + 1) * size));
            long[][] words = new long[some.length][];
            for (int i = 0; i < some.length; i++) words[i] = region.voxels().cubeWords(some[i]);
            Services.NETWORK.sendPayloadToServer(new EditorSelectionC2SPacket(uploads, part, parts, some, words));
        }
        return uploads;
    }

    static void setSymmetry(Symmetry next) {
        symmetry = next;
        Services.NETWORK.sendPayloadToServer(new EditorSymmetryC2SPacket(next));
    }

    /** Puts the line through the middle of the selection, or else through {@code at}. */
    static void centreSymmetry(Symmetry.Mode mode, BlockPos at) {
        BlockBox box = selection();
        int x2 = box != null ? box.min().getX() + box.max().getX() + 1 : 2 * at.getX() + 1;
        int z2 = box != null ? box.min().getZ() + box.max().getZ() + 1 : 2 * at.getZ() + 1;
        symmetryY = box != null ? box.min().getY() : at.getY();
        symmetryPlaced = true;
        setSymmetry(new Symmetry(mode, x2, z2));
    }

    /** On to the next kind, about the same line; the first time it is placed. */
    static void cycleSymmetry(BlockPos at) {
        Symmetry.Mode[] all = Symmetry.Mode.values();
        Symmetry.Mode next = all[(symmetry.mode().ordinal() + 1) % all.length];
        if (symmetryPlaced) setSymmetry(new Symmetry(next, symmetry.x2(), symmetry.z2()));
        else centreSymmetry(next, at);
    }

    /** Grows, shrinks or thins the selection. */
    static void reshape(UnaryOperator<Region> change) {
        Region region = region();
        if (region == null) return;
        // All but a box's growing and shrinking goes block by block
        if (region.size() > ServerConfig.INSTANCE.editorMaxBlocks) {
            say(Component.translatable("shapewright.editor.too_big", ServerConfig.INSTANCE.editorMaxBlocks), HudModel.Tone.BAD);
            return;
        }
        Region changed = change.apply(region);
        if (changed == null) {
            say(Component.translatable("shapewright.editor.nothing_left"), HudModel.Tone.BAD);
            return;
        }
        selectRegion(changed);
        say(Component.translatable("shapewright.editor.picked.replace", String.format(Locale.ROOT, "%,d", changed.size())),
                HudModel.Tone.GOOD);
    }

    /** Sends the Move tool's work, and takes the selection along. */
    static void move() {
        Region region = region();
        Level level = Minecraft.getInstance().level;
        MoveTool.follow(region);
        if (region == null || level == null || !MoveTool.pending() || running()) return;
        // With several in a row, the first is nearest: if that fits, the job skips whatever does not
        BlockBox lands = MoveTool.destination();
        if (lands.max().getY() < level.getMinBuildHeight() || lands.min().getY() >= level.getMaxBuildHeight()) {
            say(Component.translatable("shapewright.editor.outside_world"), HudModel.Tone.BAD);
            return;
        }
        int id = upload(region);
        if (id < 0) return;
        MoveRequest request = MoveTool.request(id, moveCopy, moveAir, entities);
        Services.NETWORK.sendPayloadToServer(new EditorMoveC2SPacket(request));
        selectRegion(request.moved(region));
        MoveTool.follow(region());
    }

    /**
     * Keeps a copy of the selection: the server its own, with what the chests hold, and this side one to show.
     *
     * @return whether there is now a copy of the selection
     */
    static boolean copy() {
        Region region = region();
        Level level = Minecraft.getInstance().level;
        if (region == null || level == null || !readable(level, region)) return false;
        int id = upload(region);
        if (id < 0) return false;
        Services.NETWORK.sendPayloadToServer(new EditorCopyC2SPacket(region.box(), id));
        EditorClip.Taken taken = EditorClip.take(level, region);
        clip = taken.clip();
        clipCorner = taken.corner();
        return true;
    }

    /** Whether the selection is small enough to copy or save, saying so when not. */
    private static boolean readable(Level level, Region region) {
        int most = Math.min(EditorServer.MOST_COPIED, ServerConfig.INSTANCE.editorMaxBlocks);
        BlockBox box = region.box();
        // A schematic file holds every place in the box around, however few are selected
        if (region.size() > most || box.volume() > 16L * most) {
            say(Component.translatable("shapewright.editor.too_big", most), HudModel.Tone.BAD);
            return false;
        }
        if (!level.hasChunksAt(box.min(), box.max())) {
            say(Component.translatable("shapewright.editor.not_loaded"), HudModel.Tone.BAD);
            return false;
        }
        return true;
    }

    /** Copies the selection and takes it out of the world, mask or no mask. */
    static void cut() {
        Region region = region();
        if (region == null || running() || !copy()) return;
        int id = upload(region);
        if (id >= 0) {
            Services.NETWORK.sendPayloadToServer(new EditorEditC2SPacket(EditRequest.delete(region.box()).withSelection(id)));
        }
    }

    /** What a paste would put down: the schematic taken up, or else what was copied. */
    static @Nullable EditorClip carried() {
        return schematic != null ? schematic.clip() : clip;
    }

    /** Sends the copy down where the Move tool's ghost is, and selects it. */
    static boolean paste() {
        Level level = Minecraft.getInstance().level;
        BlockBox lands = MoveTool.destination();
        EditorClip carried = carried();
        if (carried == null || level == null || lands == null || running()) return false;
        if (lands.max().getY() < level.getMinBuildHeight() || lands.min().getY() >= level.getMaxBuildHeight()) {
            say(Component.translatable("shapewright.editor.outside_world"), HudModel.Tone.BAD);
            return false;
        }
        long sent = 0;
        // With its air a schematic clears the whole of its box, which the server holds to the limit too
        boolean wholeBox = schematic != null && pasteAir;
        if (wholeBox && carried.volume() > ServerConfig.INSTANCE.editorMaxBlocks) {
            say(Component.translatable("shapewright.editor.too_big", ServerConfig.INSTANCE.editorMaxBlocks), HudModel.Tone.BAD);
            return false;
        }
        if (schematic != null) sent = schematic.send();
        Services.NETWORK.sendPayloadToServer(new EditorPasteC2SPacket(lands.min(), MoveTool.transform, pasteAir, entities, sent));
        selectRegion(wholeBox ? Region.of(lands) : carried.placedAt(MoveTool.transform, lands.min()));
        return true;
    }

    /** Writes the selection's blocks into the schematics folder; what is in chests is not part of it. */
    static void save(String name, String extension) {
        Region region = region();
        Level level = Minecraft.getInstance().level;
        if (region == null || level == null || !readable(level, region)) return;
        EditorClip.Taken taken = EditorClip.take(level, region);
        Map<ShapeGenerator.Cell, BlockState> blocks = new HashMap<>();
        for (int i = 0; i < taken.clip().positions().size(); i++) {
            BlockState state = Block.stateById(taken.clip().states().getInt(i));
            if (state.isAir()) continue;
            BlockPos at = BlockPos.of(taken.clip().positions().getLong(i));
            blocks.put(new ShapeGenerator.Cell(at.getX(), at.getY(), at.getZ()), state);
        }
        if (blocks.isEmpty()) {
            say(Component.translatable("shapewright.editor.empty"), HudModel.Tone.BAD);
            return;
        }
        try {
            Path file = SchematicWriter.writeNew(SchematicLibrary.EXPORT_FOLDER,
                    SchematicWriter.safeName(name.isBlank() ? "selection" : name), extension, blocks);
            say(Component.translatable("shapewright.message.exported", file.toString()), HudModel.Tone.GOOD);
        } catch (IOException e) {
            say(Component.translatable("shapewright.message.export_failed", e.getMessage()), HudModel.Tone.BAD);
        }
    }

    /** Has world gen make the selection, or its chunks, again. */
    static void regenerate() {
        Region region = region();
        if (region == null || running()) return;
        int id = regenChunks ? 0 : upload(region);
        if (id < 0) return;
        Services.NETWORK.sendPayloadToServer(new EditorRegenC2SPacket(region.box(), id, regenChunks, regenNewSeed,
                regenGaps, mask()));
    }

    static void setBiome(Region region, ResourceLocation biome) {
        if (running()) return;
        int id = upload(region);
        if (id < 0) return;
        Services.NETWORK.sendPayloadToServer(new EditorBiomeC2SPacket(region.box(), id, biome));
    }

    static void say(Component message, HudModel.Tone tone) {
        status = message;
        statusTone = tone;
        statusAt = System.currentTimeMillis();
    }

    public static void onStatus(EditorStatusS2CPacket packet) {
        HudModel.Tone tone = switch (packet.tone()) {
            case GOOD -> HudModel.Tone.GOOD;
            case BAD -> HudModel.Tone.BAD;
            case QUIET -> HudModel.Tone.QUIET;
            case PLAIN -> HudModel.Tone.PLAIN;
        };
        if (total > 0 && packet.total() == 0) finishedEdits++;
        done = packet.done();
        total = packet.total();
        say(packet.message(), tone);
        // Closed while it ran: the game's HUD says how it ended
        if (!isOpen() && packet.total() == 0) BuildHud.toast(packet.message(), tone);
    }

    /** A line from the server that came the usual way (undo and redo results). */
    public static void onServerMessage(Component message, HudModel.Tone tone) {
        if (!isOpen()) return;
        finishedEdits++;
        say(message, tone);
    }

    public static @Nullable Component status() {
        // What a running edit says stays; anything else fades after a while
        return status != null && (total > 0 || System.currentTimeMillis() - statusAt < 8000) ? status : null;
    }

    static HudModel.Tone statusTone() {
        return statusTone;
    }

    static boolean running() {
        return total > 0;
    }

    static float progress() {
        return total <= 0 ? 0 : Math.min(1f, (float) done / total);
    }

    static int finishedEdits() {
        return finishedEdits;
    }
}
