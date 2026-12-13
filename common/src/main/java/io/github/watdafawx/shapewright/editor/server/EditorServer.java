package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.network.EditorGotoC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The server side of the world editor: checks what a client asks for and runs it. */
public final class EditorServer {

    /** The newest edit of each player that is still running: one box edit at a time, strokes follow each other. */
    private static final Map<UUID, EditJob> RUNNING = new HashMap<>();
    /** The last stroke each player started, so a late packet of an undone one does not begin it again. */
    private static final Map<UUID, Integer> STROKES = new HashMap<>();

    private EditorServer() {}

    /** Who may use the editor: creative, or an operator. Also what the client goes by to open it. */
    public static boolean allowed(Player player) {
        return ServerConfig.INSTANCE.editorEnabled && !player.isSpectator()
                && (player.isCreative() || player.hasPermissions(2));
    }

    public static void handleEdit(EditRequest request, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        BlockPos min = request.box().min(), max = request.box().max();
        int bottom = level.getMinBuildHeight(), top = level.getMaxBuildHeight() - 1;
        if (max.getY() < bottom || min.getY() > top) {
            refuse(player, "outside_world");
            return;
        }
        BlockBox box = new BlockBox(min.atY(Math.max(min.getY(), bottom)), max.atY(Math.min(max.getY(), top)));
        if (box.volume() > ServerConfig.INSTANCE.editorMaxBlocks) {
            refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
            return;
        }
        if (!level.hasChunksAt(box.min(), box.max())) {
            refuse(player, "not_loaded");
            return;
        }
        if (!validBlocks(request, player)) return;

        UUID id = player.getUUID();
        RegionJob[] made = new RegionJob[1];
        RegionJob job = made[0] = new RegionJob(player, level, request, box, () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    /** More of a brush stroke. */
    public static void handleStroke(EditorStrokeC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        UUID id = player.getUUID();
        EditJob running = RUNNING.get(id);
        StrokeJob stroke = running instanceof StrokeJob s && s.id == packet.id() ? s : null;
        if (stroke == null) {
            if (packet.dabs().length == 0 || Integer.valueOf(packet.id()).equals(STROKES.get(id))) return;
            STROKES.put(id, packet.id());
            if (!allowed(player)) {
                refuse(player, "not_allowed");
                return;
            }
            if (running instanceof StrokeJob earlier) earlier.end();
            else if (running != null) {
                refuse(player, "busy");
                return;
            }
            BrushSettings settings = packet.settings();
            if (settings.tool() == BrushTool.PAINT && (settings.paint().isEmpty() || settings.paint().stream()
                    .map(Block::stateById).anyMatch(state -> state.isAir() || EditRequest.isTwoBlocks(state)))) {
                refuse(player, "no_paint");
                return;
            }
            StrokeJob[] made = new StrokeJob[1];
            stroke = made[0] = new StrokeJob(player, level, packet.id(), settings, () -> RUNNING.remove(id, made[0]));
            RUNNING.put(id, stroke);
            BuildQueue.begin();
            BuildQueue.submitBulk(player, stroke);
        }
        stroke.heard();
        for (long dab : packet.dabs()) {
            BlockPos at = new BlockPos(Stroke.x(dab), level.getMinBuildHeight(), Stroke.z(dab));
            if (level.getWorldBorder().isWithinBounds(at) && level.hasChunkAt(at)) stroke.dab(dab);
        }
        if (packet.end()) stroke.end();
    }

    /** Whether claim mods let the player turn what is at {@code pos} into {@code target}. */
    static boolean mayChange(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState old, BlockState target) {
        if (!old.isAir() && !Services.PLATFORM.mayBreak(player, pos, old)) return false;
        return target.isAir() ? level.mayInteract(player, pos) : Services.PLATFORM.mayPlace(player, pos);
    }

    private static boolean validBlocks(EditRequest request, ServerPlayer player) {
        if (request.op() == EditOp.DELETE) return true;
        BlockState with = Block.stateById(request.state());
        if (request.op() == EditOp.FILL) {
            if (!EditRequest.isTwoBlocks(with)) return true;
            refuse(player, "two_blocks");
            return false;
        }
        if (request.from() == null || !BuiltInRegistries.BLOCK.containsKey(request.from())) {
            refuse(player, "no_source");
            return false;
        }
        BlockState from = BuiltInRegistries.BLOCK.get(request.from()).defaultBlockState();
        // A door can only become another door: half of one is nothing
        // (getProperties() is a view that only equals itself)
        if (EditRequest.isTwoBlocks(with) && !(request.keepShape()
                && Set.copyOf(from.getProperties()).equals(Set.copyOf(with.getProperties())))) {
            refuse(player, "two_blocks");
            return false;
        }
        return true;
    }

    /** The Stop button: the running edit ends and what it did is taken back. */
    public static void handleStop(ServerPlayer player) {
        EditJob job = RUNNING.get(player.getUUID());
        if (job == null) return;
        if (job.recorded()) PacketHandler.handleUndo(player, 1);
        else job.cancel();
    }

    /**
     * Undo pressed while an edit is running that has not changed anything yet: stop it, rather than take back
     * whatever came before it.
     *
     * @return true when that is what happened
     */
    public static boolean cancelUnstarted(ServerPlayer player) {
        EditJob job = RUNNING.get(player.getUUID());
        if (job == null || job.recorded()) return false;
        job.cancel();
        return true;
    }

    /** Brings the player to where the editor's camera is, flying. */
    public static void handleGoto(EditorGotoC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (!player.getAbilities().mayfly) {
            refuse(player, "cannot_fly");
            return;
        }
        if (!Double.isFinite(packet.x()) || !Double.isFinite(packet.y()) || !Double.isFinite(packet.z())) return;
        BlockPos at = BlockPos.containing(packet.x(), packet.y(), packet.z());
        if (!level.getWorldBorder().isWithinBounds(at) || !level.hasChunkAt(at)) {
            refuse(player, "not_loaded");
            return;
        }
        player.teleportTo(level, packet.x(), packet.y(), packet.z(), packet.yaw(), packet.pitch());
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
    }

    private static void refuse(ServerPlayer player, String key, Object... args) {
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor." + key, args),
                HudMessageS2CPacket.Tone.BAD, 0, 0);
    }
}
