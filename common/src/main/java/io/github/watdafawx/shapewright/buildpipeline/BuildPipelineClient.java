package io.github.watdafawx.shapewright.buildpipeline;

import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.hud.BuildHud;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.ModeOptions;
import io.github.watdafawx.shapewright.buildmode.ThreeClicksBuildMode;
import io.github.watdafawx.shapewright.buildmode.buildmodes.ShapeMode;
import io.github.watdafawx.shapewright.clipboard.ClipboardClient;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.palette.PaletteSystem;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.network.BreakBuildModePacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.PlaceBuildModePacket;
import io.github.watdafawx.shapewright.render.RoomGuides;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import io.github.watdafawx.shapewright.utilities.BlockStatus;
import io.github.watdafawx.shapewright.utilities.BreakDisplayTracker;
import io.github.watdafawx.shapewright.utilities.ItemUsageTracker;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import org.jetbrains.annotations.Nullable;

import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.material.Fluids;
import io.github.watdafawx.shapewright.mixin.BucketItemAccessor;
import io.github.watdafawx.shapewright.item.RandomizerToolItem;
import io.github.watdafawx.shapewright.render.BigGhost;
import io.github.watdafawx.shapewright.render.PreviewMotion;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import java.util.Objects;

/**
 * Client-side controller for the unified build pipeline.
 *
 * <p>Manages the multi-click sequence state, preview computation, and packet
 * dispatch for all build modes. When mode is DISABLED but modifiers are active,
 * the pipeline still runs (producing mirrored/arrayed copies of the single block).
 *
 * <p>Every method here touches {@link Minecraft} or other client-only types, keeping
 * them out of the server-side {@link BuildPipeline} to prevent Fabric's dedicated-server
 * classloader from pulling in {@code net.minecraft.client.*}.
 */
public class BuildPipelineClient {

    /**
     * Client-side pipeline with all stages pre-registered.
     * Pipeline order: ModifierSystem.CLIENT → ConstraintSystem
     */
    public static final BuildPipeline CLIENT = createClientPipeline();

    private static BuildPipeline createClientPipeline() {
        BuildPipeline pipeline = new BuildPipeline();
        pipeline.addSystem(ModifierSystem.CLIENT);
        pipeline.addSystem(RandomizerSystem.INSTANCE);
        pipeline.addSystem(PaletteSystem.CLIENT);
        pipeline.addSystem(ConstraintSystem.INSTANCE);
        return pipeline;
    }

    /** Client-side item usage tracker — updated each frame during preview rendering. */
    public static final ItemUsageTracker ITEM_USAGE = new ItemUsageTracker();

    /** Client-side break display tracker — updated each frame during breaking preview. */
    public static final BreakDisplayTracker BREAK_DISPLAY = new BreakDisplayTracker();

    /** Preview lock (anchor) state: when true, the ghost preview stays frozen in the world. */
    public static boolean previewLocked = false;

    /**
     * Everything needed to place the anchored preview later, captured when locking, so the server
     * regenerates exactly the frozen shape no matter where the player walks or which options change.
     */
    private record Anchor(BlockSet blocks, ResourceKey<Level> dimension, BuildModeEnum mode,
                          BlockPos firstPos, BlockPos secondPos, @Nullable BlockPos thirdPos,
                          Direction hitFace, Vec3 hitLocation,
                          ModeOptions.ActionEnum fill, ModeOptions.ActionEnum cubeFill,
                          ModeOptions.ActionEnum raisedEdge, ModeOptions.ActionEnum circleStart,
                          @Nullable ShapeParams shape, @Nullable BlockPalette palette, boolean big) {}

    @Nullable private static Anchor anchor = null;

    /** Moved, turned or edited since it was locked: letting go of it then takes a second left-click. */
    private static boolean anchorAdjusted = false;
    private static long releaseAskedUntil = 0;
    private static final long RELEASE_MILLIS = 3_000;
    /** Only part of it could be built; what stands already is dropped from the preview. */
    private static boolean anchorPartial = false;
    /** Sunk one block so its floor replaces the one underfoot (flush); false when it sits on top, as locked. */
    private static boolean anchorFlush = false;

    /** A preview too big to work out per frame: its prepared state and where its anchor block is. */
    public record BigView(BigGhost.State state, BlockPos origin) {}

    @Nullable private static BigView bigView = null;

    /** Set by {@link #getPreviewBlocks} when this frame's preview is a big one (it then returns null). */
    public static @Nullable BigView getBigView() { return bigView; }

    /** The shape whose size limit applies: the anchored one, else the one about to be placed. */
    public static @Nullable ShapeParams limitShape() {
        return anchor != null ? anchor.shape() : shapeFor(BuildModes.CLIENT.getBuildMode());
    }

    /** The big preview's state for this shape, or null when the ordinary preview handles it. */
    private static @Nullable BigGhost.State bigState(Player player, @Nullable ShapeParams shape) {
        if (shape == null || shape.sizing() != ShapeParams.Sizing.SCREEN || shape.getInt(ShapeType.FOLLOW_GROUND) == 1) return null;
        if (ModifierSystem.CLIENT.getModifiers().stream().anyMatch(m -> m.isEnabled() && m.matchesDimension(player))) return null;
        BigGhost.State state = BigGhost.get(player, shape);
        return state.small() ? null : state;
    }

    /** Stands in for the blocks of a big anchored preview, which are never listed on the client. */
    private static BlockSet onlyAnchorBlock(BlockPos pos) {
        BlockSet blocks = new BlockSet();
        blocks.add(new BlockEntry(pos));
        blocks.firstPos = pos;
        blocks.lastPos = pos;
        return blocks;
    }

    /** The most recently computed preview (used to initialize the lock). */
    @Nullable private static BlockSet lastPreviewBlocks = null;

    /** Toggles the preview lock on/off using the last computed preview. */
    public static void togglePreviewLock() {
        if (previewLocked) {
            clearAnchor();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // A copy anchors itself when its second corner is clicked
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY) return;
        BigView big = bigView;
        BlockSet preview = big != null ? onlyAnchorBlock(big.origin()) : lastPreviewBlocks;
        if (mc.level == null || preview == null || preview.isEmpty()
                || preview.firstPos == null || preview.lastPos == null) return;

        BuildModeEnum mode = BuildModes.CLIENT.getBuildMode();
        // Same position semantics as a finished click sequence (see handleClick). A three-click
        // mode locked before its second click is sent as a single layer (third = second).
        BlockPos intermediate = buildState != null ? mode.instance.getIntermediatePos() : null;
        BlockPos secondPos = intermediate != null ? intermediate : preview.lastPos;
        BlockPos thirdPos = intermediate != null ? preview.lastPos
                : mode.instance instanceof ThreeClicksBuildMode ? preview.lastPos : null;

        BlockHitResult hit = firstClickHit != null ? firstClickHit
                : mc.hitResult instanceof BlockHitResult b ? b : null;
        ShapeParams shape = shapeFor(mode);
        // Before the first click the preview shows the shape at the screen's size
        if (shape != null && buildState == null) shape = shape.withSizing(ShapeParams.Sizing.SCREEN);

        anchor = new Anchor(preview, mc.level.dimension(), mode, preview.firstPos, secondPos, thirdPos,
                hit != null ? hit.getDirection() : Direction.UP,
                hit != null ? hit.getLocation() : Vec3.atCenterOf(preview.firstPos),
                ModeOptions.getFill(), ModeOptions.getCubeFill(),
                ModeOptions.getRaisedEdge(), ModeOptions.getCircleStart(), shape, PaletteClientState.getActive(), big != null);
        previewLocked = true;
        anchorAdjusted = false;
        anchorPartial = false;
        anchorFlush = false;
        releaseAskedUntil = 0;

        // The click sequence is captured; start over so the next right-click places the anchor
        mode.instance.initialize();
        buildState = null;
        firstClickHit = null;
    }

    /** Toggles the lock; unlocking says so on the action bar (while locked the tool bar says it all). */
    public static void togglePreviewLockWithMessage() {
        boolean was = previewLocked;
        togglePreviewLock();
        Player player = Minecraft.getInstance().player;
        if (player != null && was) {
            BuildHud.toast(Component.translatable("shapewright.message.preview_unlocked"), HudModel.Tone.QUIET);
        }
    }

    /** Whether one more left-click lets go of the anchored preview. */
    public static boolean isReleaseAsked() {
        return previewLocked && Util.getMillis() <= releaseAskedUntil;
    }

    /** Whether right-click has a job that needs nothing in hand: Copy mode, or the anchor tool that is out. */
    public static boolean anchorToolWantsClick() {
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY || isCopyAnchored()) return true;
        return previewLocked && anchor != null && (anchorTool == AnchorTool.POSITION
                || anchorTool == AnchorTool.EDIT || anchorTool == AnchorTool.VIEW);
    }

    /** Whether left-click belongs to Copy mode whatever is in hand: dropping the copy or the box being picked. */
    public static boolean copyWantsLeftClick() {
        return isCopyAnchored() || BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY && ClipboardClient.isSelecting();
    }

    /** Whether the anchored preview is a copy waiting to be pasted. */
    public static boolean isCopyAnchored() {
        return previewLocked && anchor != null && anchor.mode() == BuildModeEnum.COPY;
    }

    /** Holds a fresh copy as an anchored preview where it was taken, ready to be put somewhere else. */
    public static void anchorCopy(BlockPos origin) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;
        Vec3i size = ClipboardClient.size();
        anchor = new Anchor(ClipboardClient.preview(player, origin), player.level().dimension(), BuildModeEnum.COPY,
                origin, origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1), null, Direction.UP,
                Vec3.atCenterOf(origin), ModeOptions.getFill(), ModeOptions.getCubeFill(), ModeOptions.getRaisedEdge(),
                ModeOptions.getCircleStart(), null, null, false);
        previewLocked = true;
        anchorTool = pickedCopyTool;
        anchorAdjusted = false;
        anchorPartial = false;
        anchorFlush = false;
        releaseAskedUntil = 0;
        copyCheckedAt = Util.getMillis();
    }

    /** Lets go of a held copy (it was moved, or the server would not take it). */
    public static void dropCopy() {
        if (isCopyAnchored()) clearAnchor();
        else ClipboardClient.reset();
    }

    /** After a paste: back to the tool last picked (Position moved on to pasting by itself), and one left-click lets go. */
    public static void readyNextPaste() {
        if (!isCopyAnchored()) return;
        anchorTool = pickedCopyTool;
        anchorAdjusted = false;
    }

    private static long copyCheckedAt;

    /** Looks again at what is in the way of the held copy; the world changes under it, not least by pasting. */
    private static void refreshCopy(Player player) {
        if (Util.getMillis() - copyCheckedAt < 500) return;
        copyCheckedAt = Util.getMillis();
        Anchor a = anchor;
        BlockSet now = ClipboardClient.preview(player, a.firstPos());
        if (!now.validPositions().equals(a.blocks().validPositions())) reanchor(a, a.firstPos(), a.secondPos(), null, a.hitLocation(), null);
    }

    /** How many blocks the anchored preview would place, 0 while a big one is still being worked out. */
    public static int anchorBlockCount() {
        Anchor a = anchor;
        if (a == null) return 0;
        if (!a.big()) return a.blocks().validPositions().size();
        return bigView != null && bigView.state().model() != null ? bigView.state().model().count() : 0;
    }

    /** Spots the shown preview leaves empty: blocks a schematic wants and this game doesn't have. */
    public static int previewMissingBlocks() {
        if (bigView != null) return bigView.state().model() == null ? 0 : bigView.state().model().missingCount();
        BlockSet blocks = previewLocked && anchor != null ? anchor.blocks() : lastPreviewBlocks;
        if (blocks == null) return 0;
        int missing = 0;
        for (BlockEntry entry : blocks.values()) if (entry.getStatus() == BlockStatus.MISSING_BLOCK) missing++;
        return missing;
    }

    /**
     * Whether a right-click now belongs to the block under the crosshair: while anchored, a chest, furnace or
     * anything else with its own screen opens as usual. Sneak to build against it.
     */
    public static boolean leavesClickToBlock() {
        Minecraft mc = Minecraft.getInstance();
        if (!previewLocked || mc.player == null || mc.level == null || mc.player.isShiftKeyDown()
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        BlockPos pos = hit.getBlockPos();
        return mc.level.getBlockState(pos).getMenuProvider(mc.level, pos) != null
                || mc.level.getBlockEntity(pos) instanceof net.minecraft.world.MenuProvider;
    }

    /** Drops the anchored preview, e.g. when the build mode changes. */
    public static void clearAnchor() {
        if (anchor != null && anchor.mode() == BuildModeEnum.COPY) ClipboardClient.reset();
        previewLocked = false;
        anchor = null;
        anchorTool = AnchorTool.MOVE;
        releaseAskedUntil = 0;
        anchorPartial = false;
        anchorFlush = false;
    }

    /** The build mode the anchor was locked in, or null when nothing is anchored. */
    public static @Nullable BuildModeEnum getAnchorMode() {
        return anchor != null ? anchor.mode() : null;
    }

    /** A generator shape locked in place, and the block its anchor is on. */
    public record AnchoredShape(ShapeParams shape, BlockPos origin) {}

    /** The locked shape in this dimension, or null when nothing (or something else) is locked. */
    public static @Nullable AnchoredShape getAnchoredShape() {
        Minecraft mc = Minecraft.getInstance();
        Anchor a = anchor;
        return a == null || a.mode() != BuildModeEnum.SHAPE || a.shape() == null || mc.level == null || a.dimension() != mc.level.dimension()
                ? null : new AnchoredShape(a.shape(), a.firstPos());
    }

    /** The anchored preview's blocks, or null when nothing is anchored. */
    public static @Nullable BlockSet getAnchorBlocks() {
        return anchor != null ? anchor.blocks() : null;
    }

    /**
     * Moves the anchored preview by whole blocks. The clicks are shifted and the preview is worked out
     * again the way the server will (modifiers included), so what is shown is still what gets built.
     */
    public static void nudgeAnchor(int dx, int dy, int dz) {
        Anchor a = anchor;
        if (a == null || (dx == 0 && dy == 0 && dz == 0)) return;
        BlockPos first = a.firstPos().offset(dx, dy, dz), second = a.secondPos().offset(dx, dy, dz);
        BlockPos third = a.thirdPos() != null ? a.thirdPos().offset(dx, dy, dz) : null;
        anchorAdjusted = true;
        anchorPartial = false;
        reanchor(a, first, second, third, a.hitLocation().add(dx, dy, dz), a.shape());
    }

    /** Whether the anchored preview sits flush with the floor (sunk one block) rather than on top of it. */
    public static boolean isAnchorFlush() {
        return anchor != null && anchorFlush;
    }

    /**
     * Flips the anchored preview between sitting on top of the floor and flush with it: down one block to
     * replace the floor, up one block to sit on it again, so two toggles land on the exact starting height.
     * Does nothing (and keeps the state) when the moved preview cannot be worked out.
     */
    public static void toggleAnchorFlush() {
        Anchor a = anchor;
        if (a == null) return;
        boolean wasAdjusted = anchorAdjusted;
        nudgeAnchor(0, anchorFlush ? 1 : -1, 0);
        if (anchor == a) { // reanchor found nothing to place; the preview did not move
            anchorAdjusted = wasAdjusted;
            return;
        }
        anchorFlush = !anchorFlush;
    }

    /** Whether the anchored preview can be turned (only shapes from the generator can). */
    public static boolean canRotateAnchor() {
        return anchor != null && anchor.shape() != null;
    }

    /** The generator shape currently anchored, or null if none. */
    public static @Nullable ShapeParams getAnchorShape() {
        return anchor != null ? anchor.shape() : null;
    }

    /** Updates the anchored generator shape in place and recomputes the preview. */
    public static void updateAnchorShape(ShapeParams shape) {
        Anchor a = anchor;
        if (a == null || a.shape() == null || shape == null) return;
        ShapeParams updated = a.shape().path().isEmpty() ? shape : shape.withPath(a.shape().path());
        if (a.firstPos().equals(a.secondPos()) && updated.sizing() != ShapeParams.Sizing.SCREEN) {
            updated = updated.withSizing(ShapeParams.Sizing.SCREEN);
        }
        if (!updated.equals(a.shape())) {
            anchorAdjusted = true;
            anchorPartial = false;
        }
        reanchor(a, a.firstPos(), a.secondPos(), a.thirdPos(), a.hitLocation(), updated);
    }

    /** Turns an anchored generator shape a quarter turn around its vertical axis. */
    public static void rotateAnchor(int quarterTurns) {
        Anchor a = anchor;
        if (a == null || quarterTurns == 0) return;
        if (a.mode() == BuildModeEnum.COPY) {
            Vec3i before = ClipboardClient.size();
            ClipboardClient.turn(quarterTurns);
            Vec3i after = ClipboardClient.size();
            // Turn about the middle, not the corner
            BlockPos origin = a.firstPos().offset((before.getX() - after.getX()) / 2, 0, (before.getZ() - after.getZ()) / 2);
            changeCopy(a, origin);
            PreviewMotion.turn(quarterTurns);
            return;
        }
        if (a.shape() == null) return;
        double turned = a.shape().get(ShapeType.ROTATE_Y) + 90.0 * quarterTurns;
        double wrapped = Math.floorMod((long) turned + 180, 360L) - 180; // the angle is kept in -180..179
        anchorAdjusted = true;
        anchorPartial = false;
        reanchor(a, a.firstPos(), a.secondPos(), a.thirdPos(), a.hitLocation(), a.shape().with(ShapeType.ROTATE_Y, wrapped));
        if (anchor != a) PreviewMotion.turn(quarterTurns);
    }

    private static void changeCopy(Anchor a, BlockPos origin) {
        anchorAdjusted = true;
        reanchor(a, origin, origin, null, a.hitLocation(), null);
    }

    /** Works the anchor out again for new clicks/shape, the way the server will (modifiers included). */
    private static void reanchor(Anchor a, BlockPos first, BlockPos second, @Nullable BlockPos third,
                                 Vec3 hitLocation, @Nullable ShapeParams shape) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;

        if (a.mode() == BuildModeEnum.COPY) {
            Vec3i size = ClipboardClient.size();
            anchor = new Anchor(ClipboardClient.preview(player, first), a.dimension(), a.mode(), first,
                    first.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1), null, a.hitFace(), hitLocation,
                    a.fill(), a.cubeFill(), a.raisedEdge(), a.circleStart(), null, null, false);
            copyCheckedAt = Util.getMillis();
            return;
        }

        if (bigState(player, shape) != null) {
            anchor = new Anchor(onlyAnchorBlock(first), a.dimension(), a.mode(), first, second, third, a.hitFace(),
                    hitLocation, a.fill(), a.cubeFill(), a.raisedEdge(), a.circleStart(), shape, a.palette(), true);
            if (anchorTool == AnchorTool.VIEW) anchorTool = AnchorTool.MOVE;
            return;
        }

        // Work it out with the options captured at lock time, then put the current ones back
        ModeOptions.ActionEnum fill = ModeOptions.getFill(), cubeFill = ModeOptions.getCubeFill();
        ModeOptions.ActionEnum raisedEdge = ModeOptions.getRaisedEdge(), circleStart = ModeOptions.getCircleStart();
        BlockSet blocks = new BlockSet();
        try {
            ModeOptions.applyForCalculation(a.fill(), a.cubeFill(), a.raisedEdge(), a.circleStart());
            for (BlockPos pos : a.mode().instance.getServerBlocks(player, first, second, third, shape)) {
                blocks.add(new BlockEntry(pos));
            }
            blocks.firstPos = first;
            blocks.lastPos = third != null ? third : second;
            a.mode().instance.assignItems(blocks, player, first, second, shape);
            CLIENT.processBlocks(blocks, player, BuildPipeline.BuildState.PLACING);
        } finally {
            ModeOptions.applyForCalculation(fill, cubeFill, raisedEdge, circleStart);
        }
        if (blocks.isEmpty()) return;
        anchor = new Anchor(blocks, a.dimension(), a.mode(), first, second, third, a.hitFace(),
                hitLocation, a.fill(), a.cubeFill(), a.raisedEdge(), a.circleStart(), shape, a.palette(), false);
    }

    // -------------------------------------------------------------------------
    // Anchor toolbar, with Create's schematic controls: hold the menu key and scroll to pick a tool,
    // Ctrl+scroll uses it
    // -------------------------------------------------------------------------

    /** What the controls do to the anchored preview. */
    public enum AnchorTool {
        MOVE("move"), LIFT("lift"), FLUSH("flush"), POSITION("position"), ROTATE("rotate"), FLIP("flip"), CUT("cut"),
        EDIT("edit"), VIEW("view");

        public final String key;
        AnchorTool(String key) { this.key = key; }

        public String getNameKey() { return "shapewright.anchor_tool." + key; }
        public String getDescriptionKey() { return getNameKey() + ".desc"; }
    }

    private static AnchorTool anchorTool = AnchorTool.MOVE;
    /** The tool the player last picked for a held copy; the next paste and the next copy start with it. */
    private static AnchorTool pickedCopyTool = AnchorTool.POSITION;
    /** How far away the Position tool picks a spot in the air (Ctrl held). */
    private static int positionDistance = 10;
    private static final double POINT_RANGE = 200;
    private static final int MIN_POSITION_RANGE = 75;

    public static AnchorTool getAnchorTool() { return anchorTool; }

    /**
     * Tools on offer for the current anchor. Rotating needs a generator shape or a copy, editing a shape,
     * flipping and moving a copy.
     */
    public static java.util.List<AnchorTool> availableAnchorTools() {
        if (isCopyAnchored()) {
            return java.util.List.of(AnchorTool.MOVE, AnchorTool.LIFT, AnchorTool.FLUSH, AnchorTool.POSITION, AnchorTool.ROTATE,
                    AnchorTool.FLIP, AnchorTool.CUT);
        }
        java.util.List<AnchorTool> tools = new java.util.ArrayList<>(java.util.List.of(AnchorTool.values()));
        tools.remove(AnchorTool.FLIP);
        tools.remove(AnchorTool.CUT);
        if (!canRotateAnchor()) {
            tools.remove(AnchorTool.ROTATE);
            tools.remove(AnchorTool.EDIT);
        }
        if (anchor != null && anchor.big()) tools.remove(AnchorTool.VIEW); // its blocks are not listed
        return tools;
    }

    /** Selects the next/previous tool. */
    public static void cycleAnchorTool(int direction) {
        java.util.List<AnchorTool> tools = availableAnchorTools();
        int i = Math.max(0, tools.indexOf(anchorTool));
        anchorTool = tools.get(Math.floorMod(i + (direction > 0 ? -1 : 1), tools.size())); // scroll up = previous
        if (isCopyAnchored()) pickedCopyTool = anchorTool;
    }

    /** Whether the tool bar has the focus: the radial menu's key held while anchored (with Shift, the menu opens). */
    public static boolean isToolMenuHeld() {
        return previewLocked && anchor != null && !Screen.hasShiftDown() && KeyBindings.isKeyDown(KeyBindings.openRadialMenu);
    }

    /**
     * Mouse-wheel gestures for the anchored preview: with the menu key it picks a tool, with Ctrl it uses it
     * (Ctrl+Shift, 5 blocks). Any other scroll is left to the hotbar.
     *
     * @return true when the scroll was taken
     */
    public static boolean handleAnchorScroll(boolean menu, boolean ctrl, boolean shift, double scrollY) {
        if (scrollY == 0 || (!menu && !ctrl)) return false;
        int direction = scrollY > 0 ? 1 : -1;
        if (!previewLocked && ctrl && BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY && ClipboardClient.isSelecting()) {
            ClipboardClient.raise(direction * (shift ? 5 : 1));
            return true;
        }
        if (!previewLocked || anchor == null) return false;
        if (menu) cycleAnchorTool(direction);
        else useAnchorTool(direction, shift);
        return true;
    }

    /** Uses the selected tool once; {@code direction} is +1 or -1, {@code big} goes 5 blocks. */
    public static void useAnchorTool(int direction, boolean big) {
        if (anchor == null) return;
        int n = direction * (big ? 5 : 1);
        switch (anchorTool) {
            case MOVE -> pushAnchor(n);
            case LIFT -> nudgeAnchorRelative(0, 0, n);
            case FLUSH -> toggleAnchorFlush();
            case POSITION -> positionDistance = Math.max(1, Math.min(100, positionDistance + n));
            case ROTATE -> rotateAnchor(direction);
            case FLIP -> {
                ClipboardClient.flip(getPointedFace());
                changeCopy(anchor, anchor.firstPos());
            }
            case CUT -> {
                ClipboardClient.toggleCut();
                changeCopy(anchor, anchor.firstPos());
            }
            case EDIT -> Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen(true));
            case VIEW -> Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.AnchorViewScreen());
        }
    }

    /** Pushes the face being looked at (positive moves it away); with no face under the crosshair, goes forward. */
    private static void pushAnchor(int blocks) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;
        Direction face = getPointedFace();
        Direction push = face != null ? face.getOpposite() : player.getDirection();
        nudgeAnchor(push.getStepX() * blocks, push.getStepY() * blocks, push.getStepZ() * blocks);
    }

    private static Object boundsOf;
    private static AABB bounds;

    /** The box around the anchored preview, or null while a big one is still being worked out. */
    private static @Nullable AABB anchorBounds() {
        Anchor a = anchor;
        if (a == null) return null;
        if (a.big()) {
            BigView view = bigView;
            if (view == null || view.state().model() == null) return null;
            BigGhost.Model model = view.state().model();
            return box(view.origin().offset(model.min()), view.origin().offset(model.max()));
        }
        if (boundsOf != a) {
            BlockPos.MutableBlockPos min = a.firstPos().mutable(), max = a.firstPos().mutable();
            boolean first = true;
            for (BlockPos pos : a.blocks().keySet()) {
                if (first) {
                    min.set(pos);
                    max.set(pos);
                    first = false;
                }
                min.set(Math.min(min.getX(), pos.getX()), Math.min(min.getY(), pos.getY()), Math.min(min.getZ(), pos.getZ()));
                max.set(Math.max(max.getX(), pos.getX()), Math.max(max.getY(), pos.getY()), Math.max(max.getZ(), pos.getZ()));
            }
            boundsOf = a;
            bounds = box(min, max);
        }
        return bounds;
    }

    private static AABB box(BlockPos min, BlockPos max) {
        return new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
    }

    /** The face of the anchored preview's box under the crosshair while Move or Flip is out, else null. */
    public static @Nullable Direction getPointedFace() {
        Player player = Minecraft.getInstance().player;
        if (!previewLocked || anchorTool != AnchorTool.MOVE && anchorTool != AnchorTool.FLIP || player == null) return null;
        AABB box = anchorBounds();
        Vec3 eye = player.getEyePosition();
        if (box == null || box.contains(eye)) return null;
        BlockHitResult hit = AABB.clip(java.util.List.of(box), eye, eye.add(player.getLookAngle().scale(POINT_RANGE)), BlockPos.ZERO);
        return hit != null ? hit.getDirection() : null;
    }

    /** How far the Position tool would move the anchored preview right now, or null if it would not. */
    public static @Nullable BlockPos getPositionOffset() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (!previewLocked || anchor == null || anchorTool != AnchorTool.POSITION || player == null || mc.level == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        BlockPos target;
        if (Screen.hasControlDown()) {
            target = BlockPos.containing(eye.add(player.getLookAngle().scale(positionDistance)));
        } else {
            double range = Math.max(ServerConfig.INSTANCE.getReach(player), MIN_POSITION_RANGE);
            BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(range)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) return null;
            target = resolveFirstClickPos(hit, BuildPipeline.BuildState.PLACING, mc.level);
        }
        BlockPos handle = anchor.firstPos();
        if (anchor.mode() == BuildModeEnum.COPY) {
            // A copy is held by the middle of its floor
            Vec3i size = ClipboardClient.size();
            handle = handle.offset(size.getX() / 2, 0, size.getZ() / 2);
        }
        BlockPos delta = target.subtract(handle);
        return delta.equals(BlockPos.ZERO) ? null : delta;
    }

    /** Moves the anchored preview relative to where the player looks: forward/right in blocks, up in blocks. */
    public static void nudgeAnchorRelative(int forward, int right, int up) {
        Player player = Minecraft.getInstance().player;
        if (player == null || anchor == null) return;
        Direction facing = player.getDirection();
        Direction rightSide = facing.getClockWise();
        nudgeAnchor(facing.getStepX() * forward + rightSide.getStepX() * right, up,
                facing.getStepZ() * forward + rightSide.getStepZ() * right);
    }

    /** Builds the anchored preview (same as right-clicking while anchored). */
    public static void buildAnchor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.level != null && anchor != null) sendLockedPlacement(mc, mc.player);
    }

    // -------------------------------------------------------------------------
    // Multi-click sequence state
    // -------------------------------------------------------------------------

    @Nullable private static BuildPipeline.BuildState buildState = null;
    @Nullable private static BlockHitResult firstClickHit = null;

    static {
        // Run while the old mode is still active, so its multi-click state is reset.
        BuildModes.CLIENT.setBeforeDisable(() -> {
            cancelCurrentSequence();
            if (isCopyAnchored()) clearAnchor(); // a held copy goes with the mode
        });
    }

    public static @Nullable BuildPipeline.BuildState getBuildState() { return buildState; }
    public static @Nullable BlockHitResult getFirstClickHit() { return firstClickHit; }

    // -------------------------------------------------------------------------
    // Interception decision
    // -------------------------------------------------------------------------

    /**
     * Returns {@code true} if the mod should intercept vanilla click handling.
     */
    public static boolean shouldInterceptPlacing() {
        Minecraft mc = Minecraft.getInstance();
        return BuildModes.CLIENT.getBuildMode() != BuildModeEnum.DISABLED
                || mc.player != null && mc.player.getMainHandItem().getItem() instanceof RandomizerToolItem;
    }
    
    /**
     * Returns {@code true} if the mod should intercept vanilla break handling.
     */
    public static boolean shouldInterceptBreaking() {
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.DISABLED) return false;
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null) return false;
        // Letting go of an anchored preview is not breaking: it works whatever the server allows
        if (previewLocked && anchor != null) return true;
        // Copy mode only takes the click to give up a box being picked; otherwise mining stays vanilla
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY) return ClipboardClient.isSelecting();
        if (!player.getAbilities().instabuild && !ServerConfig.INSTANCE.survivalAllowBreaking) {
            return false;
        }
        // A left-click during an existing sequence cancels that sequence, rather than mining.
        if (buildState != null || player.getAbilities().instabuild) return true;

        // Do not take over vanilla mining for a target that this mod would reject. This lets
        // survival players hold attack to break that single block with vanilla behaviour.
        if (mc.level != null && mc.hitResult instanceof BlockHitResult hit) {
            BlockPos target = hit.getBlockPos();
            BlockSet singleTarget = new BlockSet();
            singleTarget.add(new BlockEntry(target));
            ConstraintSystem.INSTANCE.processBlocks(singleTarget, player, BuildPipeline.BuildState.BREAKING);
            BlockEntry entry = singleTarget.get(target);
            if (entry != null && !entry.isValid()) return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Click handling — called by platform-specific client tick handlers
    // -------------------------------------------------------------------------

    public static void handleRightClick(Minecraft mc) {
        handleClick(mc, BuildPipeline.BuildState.PLACING);
    }

    public static void handleLeftClick(Minecraft mc) {
        handleClick(mc, BuildPipeline.BuildState.BREAKING);
    }

    // -------------------------------------------------------------------------
    // Confirming big breaks, so one stray left-click cannot take out a whole build
    // -------------------------------------------------------------------------

    /** A break waiting for its second left-click: on the same block, with the same mode and shape. */
    private record PendingBreak(@Nullable BlockPos target, BuildModeEnum mode, Object shape, long until, Runnable send) {}

    private static final long CONFIRM_MILLIS = 5_000;
    @Nullable private static PendingBreak pendingBreak = null;

    private static @Nullable BlockPos targetedBlock(Player player) {
        Vec3 start = player.getEyePosition();
        Vec3 end = start.add(player.getLookAngle().scale(ServerConfig.INSTANCE.getReach(player)));
        BlockHitResult hit = player.level().clip(new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    private static void askToBreak(Player player, int blocks, Runnable send) {
        pendingBreak = new PendingBreak(targetedBlock(player), BuildModes.CLIENT.getBuildMode(),
                ShapeClientState.getActive(), Util.getMillis() + CONFIRM_MILLIS, send);
        BuildHud.toast(Component.translatable("shapewright.message.confirm_break", blocks), HudModel.Tone.BAD);
    }

    private static void handleClick(Minecraft mc, BuildPipeline.BuildState action) {
        BuildModeEnum mode = BuildModes.CLIENT.getBuildMode();
        Player player = mc.player;
        if (player == null || mc.level == null) return;

        // Any click ends the wait; only a matching second left-click goes ahead with the break
        PendingBreak pending = pendingBreak;
        pendingBreak = null;
        if (pending != null && action == BuildPipeline.BuildState.BREAKING && !previewLocked
                && Util.getMillis() <= pending.until() && pending.mode() == mode
                && pending.shape().equals(ShapeClientState.getActive())
                && Objects.equals(pending.target(), targetedBlock(player))) {
            pending.send().run();
            return;
        }

        // While anchored, right-click builds the anchored shape (or does what the tool that is out says)
        // and left-click releases it, asking first if it has been adjusted
        if (previewLocked && anchor != null) {
            if (action == BuildPipeline.BuildState.BREAKING) {
                if (anchorAdjusted && !isReleaseAsked()) {
                    releaseAskedUntil = Util.getMillis() + RELEASE_MILLIS;
                } else {
                    clearAnchor();
                    BuildHud.toast(Component.translatable("shapewright.message.preview_unlocked"), HudModel.Tone.QUIET);
                }
            } else if (anchorTool == AnchorTool.POSITION) {
                BlockPos delta = getPositionOffset();
                if (delta != null) {
                    nudgeAnchor(delta.getX(), delta.getY(), delta.getZ());
                    // A copy is put down in two clicks: here, then paste
                    if (isCopyAnchored()) anchorTool = AnchorTool.MOVE;
                }
            } else if (anchorTool == AnchorTool.EDIT || anchorTool == AnchorTool.VIEW) {
                useAnchorTool(1, false);
                anchorTool = AnchorTool.MOVE; // so the next right-click builds
            } else {
                sendLockedPlacement(mc, player);
            }
            return;
        }

        if (mode == BuildModeEnum.COPY) {
            ClipboardClient.click(mc, action == BuildPipeline.BuildState.BREAKING);
            return;
        }

        BlockPos clickedPos;
        if (mode.instance.isFirstClick()) {
            Vec3 start = player.getEyePosition();
            Vec3 end = start.add(player.getLookAngle().scale(ServerConfig.INSTANCE.getReach(player)));
            ClipContext ctx = new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player);
            BlockHitResult hit = mc.level.clip(ctx);
            if (hit.getType() != HitResult.Type.BLOCK) return;
            clickedPos = resolveFirstClickPos(hit, action, mc.level);
            BigGhost.State big = mode == BuildModeEnum.SHAPE ? bigState(player, shapeFor(mode)) : null;
            if (big != null) {
                // The server works the blocks out, not this frame
                sendBigBuild(mc, hit, clickedPos, action, big);
                return;
            }
            buildState = action;
            firstClickHit = hit;
        } else {
            clickedPos = player.blockPosition();
        }

        BlockSet blocks = new BlockSet();
        boolean shouldPlace = mode.instance.onClick(blocks, clickedPos, player);

        if (shouldPlace) {
            mode.instance.findCoordinates(blocks, player);
            CLIENT.processBlocks(blocks, player, action);

            if (blocks.firstPos != null && blocks.lastPos != null) {
                SoundType soundType;
                if (action == BuildPipeline.BuildState.PLACING) {
                    var held = player.getMainHandItem();
                    BlockEntry firstEntry = blocks.get(blocks.firstPos);
                    if (firstEntry != null && firstEntry.blockState != null) {
                        soundType = firstEntry.blockState.getSoundType();
                    } else {
                        soundType = held.getItem() instanceof BlockItem blockItem
                                ? blockItem.getBlock().defaultBlockState().getSoundType()
                                : SoundType.STONE;
                    }
                    mc.level.playLocalSound(blocks.firstPos, soundType.getPlaceSound(), SoundSource.BLOCKS,
                            soundType.getVolume(), soundType.getPitch(), false);
                }

                BlockPos intermediate = mode.instance.getIntermediatePos();
                BlockPos secondPos = intermediate != null ? intermediate : blocks.lastPos;
                BlockPos thirdPos  = intermediate != null ? blocks.lastPos : null;

                if (action == BuildPipeline.BuildState.PLACING) {
                    // Show warnings for rejected entries during placement
                    if (!blocks.rejectedEntries().isEmpty()) {
                        BlockStatus firstRejection = blocks.rejectedEntries().getFirst().getValue().getStatus();
                        if (firstRejection == BlockStatus.WORLD_BORDER) {
                            BuildHud.toast(Component.translatable("shapewright.message.world_border"), HudModel.Tone.BAD);
                        } else if (!player.getAbilities().instabuild) {
                            if (firstRejection == BlockStatus.NOT_PLACED_BY_PLAYER) {
                                BuildHud.toast(Component.translatable("shapewright.message.only_replace_placed"), HudModel.Tone.BAD);
                            } else if (firstRejection == BlockStatus.TOO_HARD) {
                                BuildHud.toast(Component.translatable("shapewright.message.too_hard"), HudModel.Tone.BAD);
                            } else if (firstRejection == BlockStatus.PROTECTED_TILE_ENTITY) {
                                BuildHud.toast(Component.translatable("shapewright.message.protected_tile_entity"), HudModel.Tone.BAD);
                            }
                        }
                    }
                    Direction hitFace = firstClickHit != null ? firstClickHit.getDirection() : Direction.UP;
                    Vec3 hitLocation = firstClickHit != null ? firstClickHit.getLocation() : Vec3.atCenterOf(blocks.firstPos);
                    PacketHandler.sendToServer(new PlaceBuildModePacket(
                            mode, blocks.firstPos, secondPos, thirdPos,
                            hitFace, hitLocation,
                            ModeOptions.getFill(), ModeOptions.getCubeFill(),
                            ModeOptions.getRaisedEdge(), ModeOptions.getCircleStart(),
                            BuildSettings.CLIENT.getReplaceMode(),
                            ClientConfig.INSTANCE.shouldProtectTileEntities(),
                            shapeFor(mode), PaletteClientState.getActive()));
                    RoomGuides.placed(shapeFor(mode), blocks.firstPos);
                    // Client-side placement tracking
                    PlacedBlockTracker.clientTrackAll(mc.level.dimension(), blocks.keySet());
                } else {
                    // Show warnings for specific rejection reasons
                    if (!blocks.rejectedEntries().isEmpty()) {
                        BlockStatus firstRejection = blocks.rejectedEntries().getFirst().getValue().getStatus();
                        if (firstRejection == BlockStatus.WORLD_BORDER) {
                            BuildHud.toast(Component.translatable("shapewright.message.world_border"), HudModel.Tone.BAD);
                        } else if (!player.getAbilities().instabuild) {
                            if (firstRejection == BlockStatus.NOT_PLACED_BY_PLAYER) {
                                BuildHud.toast(Component.translatable("shapewright.message.only_break_placed"), HudModel.Tone.BAD);
                            } else if (firstRejection == BlockStatus.TOO_HARD) {
                                BuildHud.toast(Component.translatable("shapewright.message.too_hard"), HudModel.Tone.BAD);
                            } else if (firstRejection == BlockStatus.PROTECTED_TILE_ENTITY) {
                                BuildHud.toast(Component.translatable("shapewright.message.protected_tile_entity"), HudModel.Tone.BAD);
                            }
                        }
                    }
                    BreakBuildModePacket packet = new BreakBuildModePacket(
                            mode, blocks.firstPos, secondPos, thirdPos,
                            ModeOptions.getFill(), ModeOptions.getCubeFill(),
                            ModeOptions.getRaisedEdge(), ModeOptions.getCircleStart(),
                            ClientConfig.INSTANCE.shouldProtectTileEntities(),
                            shapeFor(mode));
                    BlockPos soundPos = blocks.firstPos;
                    Runnable send = () -> sendBreak(mc, soundPos, packet);
                    if (blocks.size() > BigGhost.THRESHOLD) askToBreak(player, blocks.size(), send);
                    else send.run();
                }
            } else {
                Constants.LOG.warn("[Shapewright] Build mode {} produced no block positions", mode);
            }

            mode.instance.initialize();
            buildState = null;
            firstClickHit = null;
        }
    }

    private static void sendBreak(Minecraft mc, BlockPos soundPos, BreakBuildModePacket packet) {
        if (mc.level == null) return;
        SoundType sound = mc.level.getBlockState(soundPos).getSoundType();
        mc.level.playLocalSound(soundPos, sound.getBreakSound(), SoundSource.BLOCKS, sound.getVolume(), sound.getPitch(), false);
        PacketHandler.sendToServer(packet);
    }

    private static void sendBigBuild(Minecraft mc, BlockHitResult hit, BlockPos pos, BuildPipeline.BuildState action,
                                     BigGhost.State big) {
        BuildModeEnum mode = BuildModeEnum.SHAPE;
        if (action == BuildPipeline.BuildState.PLACING) {
            mc.level.playLocalSound(pos, SoundType.STONE.getPlaceSound(), SoundSource.BLOCKS,
                    SoundType.STONE.getVolume(), SoundType.STONE.getPitch(), false);
            PacketHandler.sendToServer(new PlaceBuildModePacket(mode, pos, pos, null, hit.getDirection(), hit.getLocation(),
                    ModeOptions.getFill(), ModeOptions.getCubeFill(), ModeOptions.getRaisedEdge(), ModeOptions.getCircleStart(),
                    BuildSettings.CLIENT.getReplaceMode(), ClientConfig.INSTANCE.shouldProtectTileEntities(),
                    shapeFor(mode), PaletteClientState.getActive()));
            RoomGuides.placed(shapeFor(mode), pos);
        } else if (big.model() == null) {
            BuildHud.toast(Component.translatable("shapewright.message.preview_loading"), HudModel.Tone.QUIET);
        } else {
            BreakBuildModePacket packet = new BreakBuildModePacket(mode, pos, pos, null,
                    ModeOptions.getFill(), ModeOptions.getCubeFill(), ModeOptions.getRaisedEdge(), ModeOptions.getCircleStart(),
                    ClientConfig.INSTANCE.shouldProtectTileEntities(), shapeFor(mode));
            askToBreak(mc.player, big.model().count(), () -> sendBreak(mc, pos, packet));
        }
        BuildModes.CLIENT.getBuildMode().instance.initialize();
        firstClickHit = null;
    }

    // -------------------------------------------------------------------------
    // Preview computation
    // -------------------------------------------------------------------------

    /**
     * Computes the block set that should be highlighted in the preview this frame.
     */
    public static BlockSet getPreviewBlocks(Minecraft mc) {
        bigView = null;
        Player player = mc.player;
        if (player == null || mc.level == null) return null;

        // If preview is locked, return the frozen block set (released when leaving its dimension)
        if (previewLocked && anchor != null) {
            if (anchor.dimension() == mc.level.dimension()) {
                if (anchor.mode() == BuildModeEnum.COPY) {
                    refreshCopy(player);
                    updateDisplayTrackers(player, anchor.blocks());
                    return anchor.blocks();
                }
                if (!anchor.big()) {
                    if (anchorPartial && !dropBuilt(mc.level)) return null;
                    updateDisplayTrackers(player, anchor.blocks());
                    return anchor.blocks();
                }
                BigGhost.State state = bigState(player, anchor.shape());
                if (state != null) {
                    bigView = new BigView(state, anchor.firstPos());
                    return null;
                }
                // No longer big (modifiers switched on, say): work it out the ordinary way
                Anchor a = anchor;
                reanchor(a, a.firstPos(), a.secondPos(), a.thirdPos(), a.hitLocation(), a.shape());
                return anchor.blocks();
            }
            clearAnchor();
        }

        BuildModeEnum mode = BuildModes.CLIENT.getBuildMode();
        if (mode == BuildModeEnum.COPY) {
            // The box being picked is drawn by ClipboardRenderer; there are no blocks to show yet
            lastPreviewBlocks = null;
            ITEM_USAGE.initialize();
            BREAK_DISPLAY.initialize();
            return null;
        }

        BlockSet result;
        if (!mode.instance.isFirstClick()) {
            BlockSet previewBlocks = new BlockSet();
            mode.instance.findCoordinates(previewBlocks, player);
            BuildPipeline.BuildState action = buildState != null ? buildState : BuildPipeline.BuildState.PLACING;
            CLIENT.processBlocks(previewBlocks, player, action);
            if (previewBlocks.isEmpty()) return null;
            previewBlocks.sortByDistance();
            previewBlocks.truncate(ServerConfig.INSTANCE.getMaxBlocksPlaced(player, shapeFor(mode)));
            result = previewBlocks;
        } else {
            Vec3 start = player.getEyePosition();
            Vec3 end = start.add(player.getLookAngle().scale(ServerConfig.INSTANCE.getReach(player)));
            ClipContext ctx = new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player);
            BlockHitResult hit = mc.level.clip(ctx);
            if (hit.getType() != HitResult.Type.BLOCK) return null;
            BlockPos targetPos = resolveFirstClickPos(hit, BuildPipeline.BuildState.PLACING, mc.level);
            if (mode == BuildModeEnum.SHAPE) {
                BigGhost.State state = bigState(player, shapeFor(mode));
                if (state != null) {
                    bigView = new BigView(state, targetPos);
                    lastPreviewBlocks = null;
                    ITEM_USAGE.initialize();
                    BREAK_DISPLAY.initialize();
                    return null;
                }
            }
            BlockSet blockSet = new BlockSet();
            if (mode == BuildModeEnum.SHAPE) {
                // Show the whole shape where it would stand, not just the targeted block
                ((ShapeMode) mode.instance).previewAt(blockSet, player, targetPos);
            } else {
                blockSet.add(new BlockEntry(targetPos));
                blockSet.firstPos = targetPos;
                blockSet.lastPos = targetPos;
            }
            CLIENT.processBlocks(blockSet, player, BuildPipeline.BuildState.PLACING);
            result = blockSet;
        }

        // Cache the result for preview lock
        lastPreviewBlocks = result;

        // Update item usage tracker for the preview
        updateDisplayTrackers(player, result);
        return result;
    }

    /**
     * Updates the client-side trackers based on the current preview block set.
     */
    private static void updateDisplayTrackers(Player player, BlockSet blockSet) {
        BuildPipeline.BuildState action = buildState != null ? buildState : BuildPipeline.BuildState.PLACING;

        if (isCopyAnchored()) {
            // Moving and creative pasting cost nothing; otherwise each block says what it takes
            if (ClipboardClient.isCut() || player.getAbilities().instabuild) ITEM_USAGE.initialize();
            else ITEM_USAGE.compute(player, blockSet, null, false);
            BREAK_DISPLAY.initialize();
        } else if (action == BuildPipeline.BuildState.BREAKING) {
            BREAK_DISPLAY.compute(player, blockSet);
            ITEM_USAGE.initialize();
        } else {
            var held = player.getMainHandItem();
            net.minecraft.world.item.Item heldItem = null;
            if (held.getItem() instanceof BlockItem) {
                heldItem = held.getItem();
            } else if (held.getItem() instanceof BucketItem bucketItem) {
                var fluid = ((BucketItemAccessor) bucketItem).shapewright$getFluid();
                if (!fluid.isSame(Fluids.EMPTY)) {
                    heldItem = held.getItem();
                }
            }

            if (held.getItem() instanceof RandomizerToolItem || blockSet.values().stream().anyMatch(e -> e.item != null)) {
                // Per-block items; blocks without one use the held block
                ITEM_USAGE.compute(player, blockSet, heldItem, player.getAbilities().instabuild);
            } else if (heldItem != null) {
                ITEM_USAGE.compute(player, blockSet.validPositions(), heldItem, player.getAbilities().instabuild);
            } else {
                ITEM_USAGE.initialize();
            }
            BREAK_DISPLAY.initialize();
        }
    }

    // -------------------------------------------------------------------------
    // Sequence cancellation
    // -------------------------------------------------------------------------

    /** Takes what already stands out of a half-built preview. False, and released, once nothing is left. */
    private static boolean dropBuilt(Level level) {
        if (BuildSettings.CLIENT.getReplaceMode() != BuildSettings.ReplaceMode.ONLY_AIR) return true;
        anchor.blocks().keySet().removeIf(pos -> !level.getBlockState(pos).canBeReplaced());
        if (!anchor.blocks().isEmpty()) return true;
        clearAnchor();
        return false;
    }

    /**
     * Builds the anchored shape with the settings captured when it was locked, then releases it. In survival
     * without enough blocks it stays anchored, so the rest can be built after restocking.
     */
    private static void sendLockedPlacement(Minecraft mc, Player player) {
        Anchor a = anchor;
        if (a == null) return;
        if (a.mode() == BuildModeEnum.COPY) {
            ClipboardClient.paste(a.firstPos()); // the server's answer decides what happens to the anchor
            return;
        }
        // A Drone Array job waits for materials, so nothing is kept back for later
        boolean limited = !player.getAbilities().instabuild && !a.big()
                && !(a.shape() != null && io.github.watdafawx.shapewright.utilities.ArrayBuild.Holder.active(player));
        if (limited && ITEM_USAGE.total.isEmpty() && !BuildPipeline.isBuildTriggerItem(player.getMainHandItem())) {
            // Nothing to build with: keep the anchor
            BuildHud.toast(Component.translatable("shapewright.hud.anchor_hold"), HudModel.Tone.BAD);
            return;
        }
        if (limited && !ITEM_USAGE.missingPositions.isEmpty()) {
            anchorPartial = true;
        } else {
            clearAnchor();
        }

        SoundType soundType = player.getMainHandItem().getItem() instanceof BlockItem blockItem
                ? blockItem.getBlock().defaultBlockState().getSoundType()
                : SoundType.STONE;
        mc.level.playLocalSound(a.firstPos(), soundType.getPlaceSound(), SoundSource.BLOCKS,
                soundType.getVolume(), soundType.getPitch(), false);

        PacketHandler.sendToServer(new PlaceBuildModePacket(
                a.mode(), a.firstPos(), a.secondPos(), a.thirdPos(),
                a.hitFace(), a.hitLocation(),
                a.fill(), a.cubeFill(), a.raisedEdge(), a.circleStart(),
                BuildSettings.CLIENT.getReplaceMode(),
                ClientConfig.INSTANCE.shouldProtectTileEntities(),
                a.shape(), a.palette()));
        RoomGuides.placed(a.shape(), a.firstPos());
        if (!a.big()) PlacedBlockTracker.clientTrackAll(mc.level.dimension(), a.blocks().keySet());
    }

    public static void cancelCurrentSequence() {
        if (buildState != null) {
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_OUT, 1f));
        }
        BuildModes.CLIENT.getBuildMode().instance.initialize();
        ClipboardClient.cancelSelection();
        buildState = null;
        firstClickHit = null;
        pendingBreak = null;
        // A shape's anchor is deliberately kept: it stays locked until built or unlocked,
        // even when building is disabled and enabled again.
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    /** The Shape Generator settings to send with a build, only for SHAPE mode. */
    private static @Nullable ShapeParams shapeFor(BuildModeEnum mode) {
        if (mode != BuildModeEnum.SHAPE) return null;
        ShapeParams active = ShapeClientState.getActive();
        return mode.instance instanceof io.github.watdafawx.shapewright.buildmode.buildmodes.ShapeMode shape
                ? active.withPath(shape.pathPoints()) : active;
    }

    private static BlockPos resolveFirstClickPos(BlockHitResult hit, BuildPipeline.BuildState action, Level level) {
        BlockPos hitPos = hit.getBlockPos();
        if (action == BuildPipeline.BuildState.BREAKING) return hitPos;
        // Tools interact with the clicked block itself, not adjacent
        var mc = Minecraft.getInstance();
        if (mc.player != null && BuildPipeline.isToolInteractionItem(mc.player.getMainHandItem())) {
            return hitPos;
        }
        // When replacing blocks, click on the block itself instead of adjacent
        if (BuildSettings.CLIENT.shouldOffsetStartPosition()) return hitPos;
        if (level.getBlockState(hitPos).canBeReplaced()) return hitPos;
        return hitPos.relative(hit.getDirection());
    }
}
