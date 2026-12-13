package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.BlockBox;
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
import io.github.watdafawx.shapewright.palette.PalettePattern;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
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
import java.util.Map;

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
    enum Pick { BOX, WAND, LASSO, MOVE }

    static Pick pick = Pick.BOX;
    /** How the next pick joins the selection. */
    static Region.Combine combine = Region.Combine.REPLACE;
    static Picker.Match match = Picker.Match.BLOCK;
    static Wand.Reach reach = Wand.Reach.FACES;
    static boolean surfaceOnly;
    static int lassoDepth = 1;
    static boolean moveCopy, moveAir;

    static BlockState fillWith = Blocks.STONE.defaultBlockState();
    static @Nullable Block replaceFrom;
    static BlockState replaceTo = Blocks.COBBLESTONE.defaultBlockState();
    static boolean airOnly;
    static boolean keepShape = true;
    /** Camera flying speed, as a factor of the usual. */
    static double speed = 1;

    /** The brush in hand, or null while selecting. */
    static @Nullable BrushTool tool;
    static int radius = 6, flat = 100, smooth = 50, natural = 40, strength = 50, depth = 1, band = 3;
    /** FLATTEN levels to this instead of to where the stroke starts. */
    static @Nullable Integer lockedHeight;
    static final @Nullable BlockState[] paint = {Blocks.GRAVEL.defaultBlockState(), Blocks.COARSE_DIRT.defaultBlockState(), null};
    static PalettePattern pattern = PalettePattern.NOISE;
    static boolean naturalOnly = true, clearPlants = true, inSelection;

    /** What a stroke started now would go by. */
    static BrushSettings settings(int targetY) {
        List<Integer> blocks = new ArrayList<>();
        for (BlockState state : paint) {
            if (state != null) blocks.add(Block.getId(state));
        }
        return new BrushSettings(tool, radius, flat, smooth, natural, strength, targetY, depth, blocks, pattern, band,
                naturalOnly, clearPlants, inSelection ? selection() : null);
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

    public static boolean isOpen() {
        return screen != null;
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
        hidGui = mc.options.hideGui;
        cullBefore = mc.smartCull;
        mc.options.hideGui = true;
        dimension = mc.level.dimension();
        status = null;
        total = 0;
        away = false;
        screen = new EditorScreen();
        mc.setScreen(screen);
    }

    public static void close() {
        if (screen == null) return;
        Minecraft mc = Minecraft.getInstance();
        EditorScreen closing = screen;
        screen = null;
        mc.options.hideGui = hidGui;
        mc.smartCull = cullBefore;
        closing.letGo();
        MoveTool.close();
        SelectionMask.close();
        if (mc.screen == closing) mc.setScreen(null);
    }

    /** Shows one of the mod's screens over the editor; closing it comes back here. */
    static void visit(Screen other) {
        away = true;
        Minecraft.getInstance().setScreen(other);
    }

    /** Every client tick. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) SELECTIONS.clear();
        if (screen == null) return;
        if (mc.player == null || mc.level == null || mc.level.dimension() != dimension
                || mc.player.isDeadOrDying() || !EditorServer.allowed(mc.player)) {
            close();
            return;
        }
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
            case REPLACE -> replaceFrom == null ? null : EditRequest.replace(box,
                    BuiltInRegistries.BLOCK.getKey(replaceFrom), replaceTo, keepShape);
        };
        if (request == null) {
            say(Component.translatable("shapewright.editor.no_source"), HudModel.Tone.BAD);
            return;
        }
        int id = upload(region);
        if (id >= 0) Services.NETWORK.sendPayloadToServer(new EditorEditC2SPacket(request.withSelection(id)));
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

    /** Sends the Move tool's work, and takes the selection along. */
    static void move() {
        Region region = region();
        Level level = Minecraft.getInstance().level;
        MoveTool.follow(region);
        if (region == null || level == null || !MoveTool.pending() || running()) return;
        BlockBox lands = MoveTool.destination();
        if (lands.max().getY() < level.getMinBuildHeight() || lands.min().getY() >= level.getMaxBuildHeight()) {
            say(Component.translatable("shapewright.editor.outside_world"), HudModel.Tone.BAD);
            return;
        }
        int id = upload(region);
        if (id < 0) return;
        MoveRequest request = MoveTool.request(id, moveCopy, moveAir);
        Services.NETWORK.sendPayloadToServer(new EditorMoveC2SPacket(request));
        selectRegion(request.moved(region));
        MoveTool.follow(region());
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

    static @Nullable Component status() {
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
