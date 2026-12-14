package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.Palette;
import io.github.watdafawx.shapewright.editor.PaletteFill;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.editor.path.PathPlan;
import io.github.watdafawx.shapewright.editor.LevelView;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Voxels;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorMoveC2SPacket;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
import io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorRegenC2SPacket;
import io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import io.github.watdafawx.shapewright.network.EditorPathC2SPacket;
import io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorScatterC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicUploads;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import io.github.watdafawx.shapewright.network.EditorGotoC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStatusS2CPacket;
import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** The server side of the world editor: checks what a client asks for and runs it. */
public final class EditorServer {

    /** The newest edit of each player that is still running: one box edit at a time, strokes follow each other. */
    private static final Map<UUID, EditJob> RUNNING = new HashMap<>();
    /** The last stroke each player started, so a late packet of an undone one does not begin it again. */
    private static final Map<UUID, Integer> STROKES = new HashMap<>();
    /** The selection each player last sent, when it is not a plain box. */
    private static final Map<UUID, Upload> UPLOADS = new HashMap<>();
    /** Where else each player's edits are made. */
    private static final Map<UUID, Symmetry> SYMMETRY = new HashMap<>();
    /** What each player last copied. */
    private static final Map<UUID, MoveJob.Copied> COPIES = new HashMap<>();
    /** Where each player's scattered copies stand. */
    private static final Map<UUID, ScatterSpots> SCATTERED = new HashMap<>();
    /** Blocks a copy may hold: it is read in one go, and kept. */
    public static final int MOST_COPIED = 500_000;

    private static final class Upload {
        final int id, parts;
        int next;
        final Voxels voxels = new Voxels();

        Upload(int id, int parts) {
            this.id = id;
            this.parts = parts;
        }
    }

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
        Region region = region(level, player, request.box(), request.selection());
        if (region == null) return;
        if (!validBlocks(request, player)) return;

        UUID id = player.getUUID();
        RegionJob[] made = new RegionJob[1];
        RegionJob job = made[0] = new RegionJob(player, level, request, region, symmetry(player), () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    /** A part of a selection that is not a box, ahead of the edit that names it. */
    public static void handleSelection(EditorSelectionC2SPacket packet, ServerPlayer player) {
        if (!allowed(player)) return;
        UUID id = player.getUUID();
        Upload upload = UPLOADS.get(id);
        if (packet.part() == 0) UPLOADS.put(id, upload = new Upload(packet.id(), packet.parts()));
        if (upload == null || upload.id != packet.id() || upload.next != packet.part() || upload.voxels.size()
                > ServerConfig.INSTANCE.editorMaxBlocks) {
            UPLOADS.remove(id);
            return;
        }
        upload.next++;
        for (int i = 0; i < packet.cubes().length; i++) upload.voxels.addCube(packet.cubes()[i], packet.words()[i]);
    }

    /**
     * What a request is about, checked: the box clamped to the world's height, or the uploaded selection.
     * Says why and returns null when it cannot be worked on.
     */
    private static Region region(ServerLevel level, ServerPlayer player, BlockBox asked, int selection) {
        Region region;
        int bottom = level.getMinBuildHeight(), top = level.getMaxBuildHeight() - 1;
        if (selection != 0) {
            // Used once: each request sends its own
            Upload upload = UPLOADS.remove(player.getUUID());
            region = upload == null || upload.id != selection || upload.next != upload.parts
                    ? null : Region.of(upload.voxels);
            if (region == null || region.box().min().getY() < bottom || region.box().max().getY() > top) {
                refuse(player, "no_selection_sent");
                return null;
            }
        } else {
            BlockPos min = asked.min(), max = asked.max();
            if (max.getY() < bottom || min.getY() > top) {
                refuse(player, "outside_world");
                return null;
            }
            region = Region.of(new BlockBox(min.atY(Math.max(min.getY(), bottom)), max.atY(Math.min(max.getY(), top))));
        }
        if (region.size() > ServerConfig.INSTANCE.editorMaxBlocks) {
            refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
            return null;
        }
        // A sparse selection can span far more than it holds, and every chunk of it is walked
        if (region.box().sizeX() > 2048 || region.box().sizeZ() > 2048
                || !level.hasChunksAt(region.box().min(), region.box().max())) {
            refuse(player, "not_loaded");
            return null;
        }
        return region;
    }

    public static void handleMove(EditorMoveC2SPacket packet, ServerPlayer player) {
        MoveRequest move = packet.request();
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        Region region = region(level, player, move.box(), move.selection());
        if (region == null) return;
        // Positions are worked out from the bounds the client saw
        if (!region.box().equals(move.box())) {
            refuse(player, "outside_world");
            return;
        }
        if (region.size() * move.copies() > ServerConfig.INSTANCE.editorMaxBlocks) {
            refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
            return;
        }
        BlockBox lands = move.destination();
        if (lands.max().getY() < level.getMinBuildHeight() || lands.min().getY() >= level.getMaxBuildHeight()
                || !level.hasChunksAt(lands.min(), lands.max())) {
            refuse(player, "not_loaded");
            return;
        }
        UUID id = player.getUUID();
        MoveJob[] made = new MoveJob[1];
        MoveJob job = made[0] = new MoveJob(player, level, move, region, symmetry(player), () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    public static void handleBiome(EditorBiomeC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        var biome = level.registryAccess().registryOrThrow(Registries.BIOME)
                .getHolder(ResourceKey.create(Registries.BIOME, packet.biome()));
        if (biome.isEmpty()) {
            refuse(player, "no_biome");
            return;
        }
        Region region = region(level, player, packet.box(), packet.selection());
        if (region == null) return;
        if (region.size() > ServerConfig.INSTANCE.editorMaxBlocks) {
            refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
            return;
        }
        UUID id = player.getUUID();
        BiomeJob[] made = new BiomeJob[1];
        BiomeJob job = made[0] = new BiomeJob(player, level, region, biome.get(), () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    /** Builds along a path, working it out here from the same points and settings the preview used. */
    public static void handlePath(EditorPathC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        List<BlockPos> points = packet.points();
        PathSettings settings = packet.settings();
        if (!singleBlocks(packet.mix()) || settings.mode() == PathSettings.Mode.TUBE && packet.mix().isEmpty()) {
            refuse(player, "no_paint");
            return;
        }
        if (points.size() < 2 || PathPlan.length(points) > PathPlan.MAX_LENGTH) {
            refuse(player, points.size() < 2 ? "too_few_points" : "path_too_long");
            return;
        }
        for (BlockPos point : points) {
            if (!level.getWorldBorder().isWithinBounds(point) || !level.hasChunkAt(point)) {
                refuse(player, "not_loaded");
                return;
            }
        }
        PathPlan.Plan plan = PathPlan.plan(points, settings, packet.mix(), packet.mask(), LevelView.of(level, settings.naturalOnly()),
                level.getMinBuildHeight(), level.getMaxBuildHeight() - 1, ServerConfig.INSTANCE.editorMaxBlocks);
        if (plan == null) {
            refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
            return;
        }
        UUID id = player.getUUID();
        PlanJob[] made = new PlanJob[1];
        PlanJob job = made[0] = new PlanJob(player, level, plan, symmetry(player), settings.steps(),
                () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    public static void handleSymmetry(EditorSymmetryC2SPacket packet, ServerPlayer player) {
        if (packet.symmetry().on()) SYMMETRY.put(player.getUUID(), packet.symmetry());
        else SYMMETRY.remove(player.getUUID());
    }

    private static Symmetry symmetry(ServerPlayer player) {
        return SYMMETRY.getOrDefault(player.getUUID(), Symmetry.NONE);
    }

    /** A player left: their copy, symmetry and half sent selection go. */
    public static void forget(UUID player) {
        COPIES.remove(player);
        SYMMETRY.remove(player);
        UPLOADS.remove(player);
        SCATTERED.remove(player);
    }

    /** Keeps a copy of the selection, with what is in its chests. */
    public static void handleCopy(EditorCopyC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        Region region = region(level, player, packet.box(), packet.selection());
        if (region == null) return;
        int most = Math.min(MOST_COPIED, ServerConfig.INSTANCE.editorMaxBlocks);
        if (region.size() > most) {
            refuse(player, "too_big", most);
            return;
        }
        EditorClip.Taken taken = EditorClip.take(level, region);
        Int2ObjectOpenHashMap<CompoundTag> data = new Int2ObjectOpenHashMap<>();
        for (int i = 0; i < taken.clip().positions().size(); i++) {
            BlockState state = Block.stateById(taken.clip().states().getInt(i));
            if (!state.hasBlockEntity()) continue;
            BlockPos pos = taken.clip().placed(i, Clip.Transform.NONE, taken.corner());
            // Contents only of what may be broken: a claim's chest is not for duplicating
            if (!mayChange(player, level, pos, state, Blocks.AIR.defaultBlockState())) continue;
            CompoundTag held = QuietBlocks.save(level, pos);
            if (held != null) data.put(i, held);
        }
        // Entities only of what may be taken, for the same reason
        List<CompoundTag> entities = new ArrayList<>();
        for (Entity e : EditorEntities.inside(level, region)) {
            CompoundTag saved = EditorEntities.mayTake(player, level, e) ? EditorEntities.save(e) : null;
            if (saved != null) entities.add(saved);
        }
        COPIES.put(player.getUUID(), new MoveJob.Copied(taken.clip(), data, entities, taken.corner()));
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor.clipped",
                String.format(Locale.ROOT, "%,d", taken.clip().positions().size())), HudMessageS2CPacket.Tone.GOOD, 0, 0);
    }

    public static void handlePaste(EditorPasteC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        MoveJob.Copied copied;
        if (packet.schematic() != 0) {
            copied = schematic(packet, player, level);
            if (copied == null) return;
        } else {
            copied = COPIES.get(player.getUUID());
            if (copied == null) {
                refuse(player, "nothing_copied");
                return;
            }
            if (copied.clip().positions().size() > ServerConfig.INSTANCE.editorMaxBlocks) {
                refuse(player, "too_big", ServerConfig.INSTANCE.editorMaxBlocks);
                return;
            }
        }
        UUID id = player.getUUID();
        MoveJob[] made = new MoveJob[1];
        MoveJob job = made[0] = new MoveJob(player, level, copied, packet.to(), packet.transform(), packet.air(),
                packet.entities(), symmetry(player),
                () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    /**
     * The schematic a client sent ahead of a paste, as a copy. All of it is the client's word: the size is
     * capped, every state must be a block of this world, and there is no block entity data to take.
     *
     * @return null when it cannot be pasted, having said why
     */
    private static MoveJob.Copied schematic(EditorPasteC2SPacket packet, ServerPlayer player, ServerLevel level) {
        SchematicUploads.Upload upload = SchematicUploads.take(player.getUUID(), SchematicUploads.PASTE);
        if (upload == null || upload.hash() != packet.schematic()) {
            refuse(player, "no_schematic_sent");
            return null;
        }
        int most = ServerConfig.INSTANCE.editorMaxBlocks;
        if (upload.blocks().size() > most) {
            refuse(player, "too_big", most);
            return null;
        }
        Map<ShapeGenerator.Cell, BlockState> states = SchematicLibrary.parseStates(upload.blocks());
        EditorClip clip = states.size() < upload.blocks().size() || states.values().stream()
                .anyMatch(state -> !state.getBlock().isEnabled(level.enabledFeatures()))
                ? null : EditorClip.of(states, Block::getId);
        if (clip == null) {
            refuse(player, "bad_schematic");
            return null;
        }
        if (packet.air()) {
            // The empty places are cleared too, so they count
            if (clip.volume() > most) {
                refuse(player, "too_big", most);
                return null;
            }
            clip = clip.withAir();
        }
        return new MoveJob.Copied(clip, new Int2ObjectOpenHashMap<>(), List.of(), BlockPos.ZERO);
    }

    public static void handleRegen(EditorRegenC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (RUNNING.containsKey(player.getUUID())) {
            refuse(player, "busy");
            return;
        }
        Region region;
        if (packet.wholeChunks()) {
            BlockBox asked = packet.box();
            if (RegenJob.chunks(asked) > RegenJob.MOST_CHUNKS) {
                refuse(player, "too_many_chunks", RegenJob.MOST_CHUNKS);
                return;
            }
            BlockPos min = new BlockPos(asked.min().getX() & ~15, level.getMinBuildHeight(), asked.min().getZ() & ~15);
            BlockPos max = new BlockPos(asked.max().getX() | 15, level.getMaxBuildHeight() - 1, asked.max().getZ() | 15);
            if (!level.hasChunksAt(min, max)) {
                refuse(player, "not_loaded");
                return;
            }
            region = Region.of(new BlockBox(min, max));
        } else {
            region = region(level, player, packet.box(), packet.selection());
            if (region == null) return;
            if (RegenJob.chunks(region.box()) > RegenJob.MOST_CHUNKS) {
                refuse(player, "too_many_chunks", RegenJob.MOST_CHUNKS);
                return;
            }
        }
        long seed = packet.newSeed() ? level.getRandom().nextLong() : level.getSeed();
        UUID id = player.getUUID();
        RegenJob[] made = new RegenJob[1];
        RegenJob job = made[0] = new RegenJob(player, level, region, seed, packet.gapsOnly(), packet.mask(),
                () -> RUNNING.remove(id, made[0]));
        RUNNING.put(id, job);
        BuildQueue.begin();
        BuildQueue.submitBulk(player, job);
    }

    /** More of a brush stroke. */
    public static void handleStroke(EditorStrokeC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        brush(player, packet.id(), packet.dabs(), packet.end(), done -> {
            BrushSettings settings = packet.settings();
            if (settings.tool() == BrushTool.PAINT && (settings.mix().isEmpty() || !singleBlocks(settings.mix()))) {
                refuse(player, "no_paint");
                return null;
            }
            if (settings.steps()) {
                if (settings.stepMaterial() == null || !BuiltInRegistries.BLOCK.containsKey(settings.stepMaterial())) {
                    refuse(player, "no_paint");
                    return null;
                }
                BlockState stepBlock = BuiltInRegistries.BLOCK.get(settings.stepMaterial()).defaultBlockState();
                if (stepBlock.isAir() || EditRequest.isTwoBlocks(stepBlock)) {
                    refuse(player, "two_blocks");
                    return null;
                }
            }
            return settings.is3D()
                    ? new SculptJob(player, level, packet.id(), settings, symmetry(player), done)
                    : new StrokeJob(player, level, packet.id(), settings, symmetry(player), done);
        });
    }

    /** More of a stroke of the biome brush. */
    public static void handleBiomeStroke(EditorBiomeStrokeC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        brush(player, packet.id(), packet.dabs(), packet.end(), done -> {
            var biome = level.registryAccess().registryOrThrow(Registries.BIOME)
                    .getHolder(ResourceKey.create(Registries.BIOME, packet.biome()));
            if (biome.isEmpty()) {
                refuse(player, "no_biome");
                return null;
            }
            return new BiomeJob(player, level, packet.id(), biome.get(), packet.radius(), packet.height(), packet.within(),
                    symmetry(player), done);
        });
    }

    /** More of a stroke of the scatter brush, with the copy this side holds. */
    public static void handleScatter(EditorScatterC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        brush(player, packet.id(), packet.dabs(), packet.end(), done -> {
            MoveJob.Copied copied = COPIES.get(player.getUUID());
            long blocks = copied == null ? 0 : copied.clip().states().intStream()
                    .filter(id -> !Block.stateById(id).isAir()).count();
            if (blocks == 0) {
                refuse(player, "scatter_nothing");
                return null;
            }
            int most = Math.min(Scatter.MOST_BLOCKS, ServerConfig.INSTANCE.editorMaxBlocks);
            if (blocks > most) {
                refuse(player, "scatter_too_big", most);
                return null;
            }
            return new ScatterJob(player, level, packet, copied.clip(),
                    SCATTERED.computeIfAbsent(player.getUUID(), u -> new ScatterSpots()), symmetry(player), done);
        });
    }

    /**
     * Passes a stroke's dabs to its job, starting one for a stroke not seen before.
     *
     * @param make the job, given what to run when it ends; null when it refused
     */
    private static void brush(ServerPlayer player, int stroke, long[] dabs, boolean end,
                              Function<Runnable, BrushJob> make) {
        ServerLevel level = player.serverLevel();
        UUID id = player.getUUID();
        EditJob running = RUNNING.get(id);
        BrushJob job = running instanceof BrushJob b && b.id() == stroke ? b : null;
        if (job == null) {
            if (dabs.length == 0 || Integer.valueOf(stroke).equals(STROKES.get(id))) return;
            STROKES.put(id, stroke);
            if (!allowed(player)) {
                refuse(player, "not_allowed");
                return;
            }
            if (running instanceof BrushJob earlier) earlier.end();
            else if (running != null) {
                refuse(player, "busy");
                return;
            }
            BrushJob[] made = new BrushJob[1];
            job = made[0] = make.apply(() -> RUNNING.remove(id, made[0]));
            if (job == null) return;
            RUNNING.put(id, job);
            BuildQueue.begin();
            BuildQueue.submitBulk(player, job);
        }
        job.heard();
        // Ground brushes name columns, the rest blocks
        boolean columns = job instanceof StrokeJob;
        for (long dab : dabs) {
            BlockPos at = columns ? new BlockPos(Stroke.x(dab), level.getMinBuildHeight(), Stroke.z(dab)) : BlockPos.of(dab);
            if ((columns || !level.isOutsideBuildHeight(at.getY()))
                    && level.getWorldBorder().isWithinBounds(at) && level.hasChunkAt(at)) job.dab(dab);
        }
        if (end) job.end();
    }

    /** Whether claim mods let the player turn what is at {@code pos} into {@code target}. */
    static boolean mayChange(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState old, BlockState target) {
        if (!old.isAir() && !Services.PLATFORM.mayBreak(player, pos, old)) return false;
        return target.isAir() ? level.mayInteract(player, pos) : Services.PLATFORM.mayPlace(player, pos);
    }

    /** Whether every block of a mix can stand on its own. */
    private static boolean singleBlocks(Mix mix) {
        return mix.states().stream().map(Block::stateById)
                .noneMatch(state -> state.isAir() || EditRequest.isTwoBlocks(state));
    }

    private static boolean validBlocks(EditRequest request, ServerPlayer player) {
        if (request.op() == EditOp.DELETE || request.op() == EditOp.DRAIN) return true;
        if (request.op() == EditOp.WATER || request.op() == EditOp.LAVA || request.op() == EditOp.HOLLOW
                || request.op() == EditOp.GRAVITY || request.op() == EditOp.SNOW) return true;
        if (request.op() == EditOp.PALETTE || request.op() == EditOp.FAMILY) {
            try {
                if (request.op() == EditOp.FAMILY && (request.from() == null
                        || !BuiltInRegistries.BLOCK.containsKey(request.from())
                        || !validState(request.state()))) throw new IllegalArgumentException("Unknown family");
                Map<Block, Block> pairs = request.op() == EditOp.PALETTE ? request.palette().blocks()
                        : Palette.family(request.from(), BuiltInRegistries.BLOCK.getKey(Block.stateById(request.state()).getBlock()));
                if (pairs.isEmpty() || pairs.entrySet().stream().anyMatch(e -> !Palette.compatible(e.getKey(), e.getValue()))) {
                    throw new IllegalArgumentException("Invalid palette");
                }
                return true;
            } catch (IllegalArgumentException e) {
                refuse(player, "ops.invalid_palette");
                return false;
            }
        }
        if (request.pattern() != null) return validPattern(request, player);
        if (!validState(request.state())) {
            refuse(player, "no_paint");
            return false;
        }
        if (!singleBlocks(request.mix())) {
            refuse(player, "no_paint");
            return false;
        }
        BlockState with = Block.stateById(request.state());
        if (request.op() == EditOp.FILL || request.op() == EditOp.HOLES) {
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

    /** A building palette stands for the block: fill and replace only, and only blocks that stand on their own. */
    private static boolean validPattern(EditRequest request, ServerPlayer player) {
        PaletteFill fill = PaletteFill.of(request.pattern(), player);
        if (request.op() != EditOp.FILL && request.op() != EditOp.REPLACE || !request.mix().isEmpty() || fill.isEmpty()) {
            refuse(player, "no_paint");
            return false;
        }
        if (fill.states().stream().anyMatch(EditRequest::isTwoBlocks)) {
            refuse(player, "two_blocks");
            return false;
        }
        if (request.op() == EditOp.REPLACE
                && (request.from() == null || !BuiltInRegistries.BLOCK.containsKey(request.from()))) {
            refuse(player, "no_source");
            return false;
        }
        return true;
    }

    private static boolean validState(int id) {
        return id >= 0 && Block.getId(Block.stateById(id)) == id;
    }

    /** The Stop button: the running edit ends and what it did is taken back. */
    public static void handleStop(ServerPlayer player) {
        EditJob job = RUNNING.get(player.getUUID());
        if (job == null) return;
        if (job.recorded()) PacketHandler.handleUndo(player, 1, UndoManager.Scope.EDITOR);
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

    /** How long a player who cannot fly drifts after going somewhere: time to start a jetpack, or to land. */
    private static final int SOFT_LANDING_TICKS = 30 * 20;

    /**
     * Brings the player to where the editor's camera is: flying if they can, else falling slowly. A jetpack shows
     * in no ability or attribute, so nothing is refused for want of flight (who opens the editor may teleport).
     */
    public static void handleGoto(EditorGotoC2SPacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!allowed(player)) {
            refuse(player, "not_allowed");
            return;
        }
        if (!Double.isFinite(packet.x()) || !Double.isFinite(packet.y()) || !Double.isFinite(packet.z())) return;
        BlockPos at = BlockPos.containing(packet.x(), packet.y(), packet.z());
        if (!level.getWorldBorder().isWithinBounds(at) || !level.hasChunkAt(at)) {
            refuse(player, "not_loaded");
            return;
        }
        // In creative nothing suffocates; anyone else must not arrive inside blocks
        if (!player.isCreative() && !level.noCollision(player,
                player.getDimensions(Pose.STANDING).makeBoundingBox(packet.x(), packet.y(), packet.z()))) {
            refuse(player, "in_blocks");
            return;
        }
        player.teleportTo(level, packet.x(), packet.y(), packet.z(), packet.yaw(), packet.pitch());
        player.resetFallDistance();
        if (Services.PLATFORM.mayFly(player)) {
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        } else {
            player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, SOFT_LANDING_TICKS));
        }
    }

    private static void refuse(ServerPlayer player, String key, Object... args) {
        EditorStatusS2CPacket.send(player, Component.translatable("shapewright.editor." + key, args),
                HudMessageS2CPacket.Tone.BAD, 0, 0);
    }
}
