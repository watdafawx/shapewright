package io.github.watdafawx.shapewright.clipboard;

import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.buildmodes.Floor;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.ClipboardC2SPacket;
import io.github.watdafawx.shapewright.hud.BuildHud;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.network.ClipboardResultS2CPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import io.github.watdafawx.shapewright.utilities.BlockStatus;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * Client side of the Copy mode: picking the two corners of a box, then holding the copy. The copy is shown
 * and moved as an anchored preview, with the anchor's own tools plus Flip and Move.
 */
public final class ClipboardClient {

    /** A box of whole blocks, both corners included. */
    public record Box(BlockPos min, BlockPos max) {
        public int width() { return max.getX() - min.getX() + 1; }
        public int height() { return max.getY() - min.getY() + 1; }
        public int depth() { return max.getZ() - min.getZ() + 1; }
    }

    private static final long ANSWER_MILLIS = 3_000;

    private static @Nullable BlockPos corner;
    private static @Nullable ResourceKey<Level> cornerDimension;
    /** Blocks added on top of (or, negative, taken off) the box while picking it. */
    private static int raise;

    private static @Nullable Clip clip;
    /** Where the copy was taken from. */
    private static @Nullable Box source;
    private static Clip.Transform transform = Clip.Transform.NONE;
    private static boolean cut;
    /** A paste is on its way; another click waits for the server's answer. */
    private static long waitingUntil;

    private ClipboardClient() {}

    // -------------------------------------------------------------------------
    // Picking the box
    // -------------------------------------------------------------------------

    /** Whether the first corner is set and the second is being picked. */
    public static boolean isSelecting() {
        Minecraft mc = Minecraft.getInstance();
        return corner != null && mc.level != null && mc.level.dimension() == cornerDimension;
    }

    public static void cancelSelection() {
        if (corner != null) {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_OUT, 1f));
        }
        corner = null;
        raise = 0;
    }

    /** Ctrl+scroll while picking: makes the box taller or shorter, for roofs the crosshair cannot reach. */
    public static void raise(int blocks) {
        raise = Math.clamp(raise + blocks, -64, 64);
    }

    private static @Nullable BlockPos lookedAt(Player player) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(ServerConfig.INSTANCE.getReach(player)));
        BlockHitResult hit = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    /**
     * The box that a click would copy now: from the first corner to the block looked at (in the air, to the
     * spot level with the first corner). Before the first click, just the block looked at. May be null.
     */
    public static @Nullable Box selection() {
        Player player = Minecraft.getInstance().player;
        if (player == null) return null;
        BlockPos looked = lookedAt(player);
        if (!isSelecting()) return looked != null ? new Box(looked, looked) : null;
        BlockPos other = looked != null ? looked : Floor.findFloor(player, corner, true);
        if (other == null) other = corner;
        BlockPos min = BlockPos.min(corner, other), max = BlockPos.max(corner, other);
        return new Box(min, new BlockPos(max.getX(), Math.max(min.getY(), max.getY() + raise), max.getZ()));
    }

    /** A click in Copy mode with nothing copied yet: right sets a corner, left starts over. */
    public static void click(Minecraft mc, boolean left) {
        Player player = mc.player;
        if (player == null || mc.level == null) return;
        if (left) {
            cancelSelection();
            return;
        }
        if (!isSelecting()) {
            BlockPos looked = lookedAt(player);
            if (looked == null) return;
            corner = looked;
            cornerDimension = mc.level.dimension();
            raise = 0;
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.2f));
            return;
        }
        Box box = selection();
        if (box != null) copy(player, box);
    }

    private static void copy(Player player, Box box) {
        int limit = ClipboardServer.limit(player);
        Clip taken = Clip.fits(box.min(), box.max()) ? Clip.capture(player.level(), box.min(), box.max(), limit, false) : null;
        if (taken == null) {
            BuildHud.toast(Component.translatable("shapewright.clipboard.too_big", limit), HudModel.Tone.BAD);
            return;
        }
        if (taken.cells().isEmpty()) {
            BuildHud.toast(Component.translatable("shapewright.clipboard.empty"), HudModel.Tone.BAD);
            return;
        }
        Services.NETWORK.sendPayloadToServer(ClipboardC2SPacket.copy(box.min(), box.max()));
        clip = taken;
        source = box;
        transform = Clip.Transform.NONE;
        cut = false;
        corner = null;
        waitingUntil = 0;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1f));
        BuildPipelineClient.anchorCopy(box.min());
    }

    // -------------------------------------------------------------------------
    // The copy
    // -------------------------------------------------------------------------

    public static boolean hasCopy() {
        return clip != null;
    }

    /** Whether pasting takes the original away. */
    public static boolean isCut() {
        return cut;
    }

    public static Clip.Transform getTransform() {
        return transform;
    }

    /** Where the copy was taken from, or null. */
    public static @Nullable Box getSource() {
        return source;
    }

    /** The size of the copy as turned now. */
    public static Vec3i size() {
        return clip == null ? new Vec3i(1, 1, 1) : transform.size(clip.size());
    }

    public static void turn(int quarterTurns) {
        transform = transform.turn(quarterTurns);
    }

    /** Mirrors the copy through the face pointed at; with none, swaps left and right as the player sees it. */
    public static void flip(@Nullable Direction pointed) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;
        transform = transform.flip(pointed != null ? pointed.getAxis() : player.getDirection().getClockWise().getAxis());
    }

    public static void toggleCut() {
        cut = !cut;
    }

    /** Forgets the copy. */
    public static void reset() {
        clip = null;
        source = null;
        transform = Clip.Transform.NONE;
        cut = false;
        waitingUntil = 0;
    }

    /** The copy as it would land with its low corner at {@code origin}, marking what is in the way. */
    public static BlockSet preview(Player player, BlockPos origin) {
        BlockSet blocks = new BlockSet();
        blocks.firstPos = origin;
        blocks.lastPos = origin;
        if (clip == null || source == null) return blocks;
        Level level = player.level();
        boolean creative = player.isCreative();
        // Still lying on the original: nothing is in the way yet
        boolean untouched = origin.equals(source.min()) && transform.equals(Clip.Transform.NONE);
        Set<BlockPos> leaving = new HashSet<>();
        if (cut) for (Clip.Cell cell : clip.cells()) leaving.add(source.min().offset(cell.pos()));

        var placed = clip.placed(transform, origin);
        for (var e : placed.entrySet()) {
            BlockPos pos = e.getKey();
            BlockState exact = e.getValue().state();
            // Moving takes the block as it is; so does creative
            BlockState state = cut || creative ? exact : Materials.survivalState(exact);
            BlockEntry entry = new BlockEntry(pos, state != null ? state : exact, null);
            entry.exactState = true;
            if (state == null) {
                entry.markRejected(BlockStatus.NOT_COPYABLE);
            } else if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                entry.markRejected(BlockStatus.WORLD_BORDER);
            } else if (!untouched && !leaving.contains(pos)
                    && !(creative ? BuildSettings.canPlaceAt(level, pos, BuildSettings.CLIENT.getReplaceMode(), player.getOffhandItem())
                    : level.getBlockState(pos).canBeReplaced())) {
                entry.markRejected(BlockStatus.OCCUPIED);
            }
            // Only blocks that will cost something carry an item, for the material count
            if (!cut && !creative && state != null && Materials.cost(state) > 0) entry.item = state.getBlock().asItem();
            blocks.add(entry);
        }
        return blocks;
    }

    /** Asks the server to put the copy down with its low corner at {@code origin}. */
    public static void paste(BlockPos origin) {
        if (clip == null || Util.getMillis() < waitingUntil) return;
        waitingUntil = Util.getMillis() + ANSWER_MILLIS;
        Services.NETWORK.sendPayloadToServer(ClipboardC2SPacket.paste(origin, transform, cut, BuildSettings.CLIENT.getReplaceMode()));
    }

    public static void onResult(ClipboardResultS2CPacket result) {
        if (result.message() != null) {
            BuildHud.toast(result.message(), result.good() ? HudModel.Tone.GOOD : HudModel.Tone.BAD);
            if (!result.paste() && !result.cut() && result.ok()) return; // only a line
        }
        if (!result.paste()) {
            if (!result.ok()) BuildPipelineClient.dropCopy();
            return;
        }
        waitingUntil = 0;
        if (!result.ok()) return;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.STONE_PLACE, 1f));
        // A move is done once; a copy stays in hand to be stamped again
        if (result.cut()) BuildPipelineClient.dropCopy();
        else BuildPipelineClient.readyNextPaste();
    }
}
