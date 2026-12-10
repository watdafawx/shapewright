package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every outer block of a big preview, as it would look built, kept on the GPU in 16-block sections. The sections are
 * made a few milliseconds a frame, nearest the camera first, so a huge build never freezes the game. Each frame only the
 * sections in view are drawn, nearest first, up to a budget of blocks that follows how the frame rate holds up: it shrinks
 * while frames are slow and grows back while they are quick, never below what the player allows at least. Sections left
 * out are stood in for by their outlined faces.
 */
final class BigGhostMesh {

    private static final int SECTION = 16;
    /** How long making sections may hold up one frame (at least one section is made per frame). */
    private static final long BUILD_NANOS = 5_000_000L;
    /** Frames slower than this shrink the budget (45 per second)... */
    private static final double SLOW_NANOS = 1e9 / 45;
    /** ...and quicker than this let it grow again. */
    private static final double FAST_NANOS = 0.8 * SLOW_NANOS;
    /** The radius of the sphere round a section, with room for blocks that are drawn a little larger. */
    private static final float RADIUS = SECTION * 0.8661f + 1f;

    private static final class Section {
        final int sx, sy, sz;
        final List<BlockPos> positions = new ArrayList<>(); // where the blocks are in the built layout
        int[] faces = new int[0];                           // x, y, z, side, relative to the anchor
        /** Blocks already standing in the world (see {@link #hideBuilt}), left out of the mesh and stand-ins. */
        final Set<BlockPos> gone = new HashSet<>();
        boolean dirty;
        long rebuiltAt;
        GhostMesh mesh;
        final BlockPreviewRenderer.Buf standIn = new BlockPreviewRenderer.Buf();
        boolean built;

        Section(int sx, int sy, int sz) {
            this.sx = sx; this.sy = sy; this.sz = sz;
        }

        int blocks() {
            return positions.size() - gone.size();
        }
    }

    private final ClientLevel level;
    private final BlockPos builtAt;
    private final Map<BlockPos, BlockState> layout = new HashMap<>();
    private final List<Section> sections = new ArrayList<>();
    private final List<Section> queue = new ArrayList<>();
    private int next;
    /** Blocks drawn by their own renderer (chests, signs) in the sections drawn last frame, the nearest few. */
    private final List<GhostMesh.Special> specials = new ArrayList<>();
    private static final int MAX_SPECIALS = 256;
    private final float size;
    private final int floor;
    private final int total;

    /** Every block with its section, for {@link #scanBuilt}. */
    private final List<BlockPos> scanPositions = new ArrayList<>();
    private final List<Section> scanSections = new ArrayList<>();
    private int scanCursor;
    private boolean hideBuilt;
    private final List<Section> dirty = new ArrayList<>();
    /** Blocks checked against the world per frame while hiding built ones. */
    private static final int SCAN_PER_FRAME = 16_384;
    /** A section that changed is remade at most this often (a build lands blocks in the same place for a while). */
    private static final long REBUILD_NANOS = 250_000_000L;

    private double budget;
    private double frameNanos = -1;
    private long lastFrame;
    private int drawnBlocks, drawnSections;

    /**
     * @param origin the block the preview's blocks are relative to now
     * @param camera where the camera is, relative to the same (sections near it are made first)
     * @param floor  blocks always drawn when in view, however slow the frames
     */
    BigGhostMesh(ClientLevel level, BlockPos origin, BigGhost.Model model, float size, double[] camera, int floor) {
        this.level = level;
        this.builtAt = origin;
        this.size = size;
        this.floor = floor;
        Map<Long, Section> byKey = new HashMap<>();
        for (int i = 0; i < model.ghosts().size(); i++) {
            BlockPos rel = model.ghosts().get(i);
            BlockPos at = origin.offset(rel);
            layout.put(at, model.ghostStates().get(i));
            Section sec = section(byKey, rel.getX(), rel.getY(), rel.getZ());
            sec.positions.add(at);
            scanPositions.add(at);
            scanSections.add(sec);
        }
        int[] faces = model.faces();
        if (faces.length > 0) {
            Map<Section, int[]> lists = new HashMap<>();
            Map<Section, Integer> counts = new HashMap<>();
            for (int i = 0; i < faces.length; i += 4) {
                Section s = section(byKey, faces[i], faces[i + 1], faces[i + 2]);
                int[] list = lists.computeIfAbsent(s, k -> new int[64]);
                int n = counts.getOrDefault(s, 0);
                if (n + 4 > list.length) {
                    list = java.util.Arrays.copyOf(list, list.length * 2);
                    lists.put(s, list);
                }
                System.arraycopy(faces, i, list, n, 4);
                counts.put(s, n + 4);
            }
            lists.forEach((s, list) -> s.faces = java.util.Arrays.copyOf(list, counts.get(s)));
        }
        sections.addAll(byKey.values());
        sections.removeIf(s -> s.positions.isEmpty() && s.faces.length == 0);
        int blocks = 0;
        for (Section s : sections) blocks += s.blocks();
        total = blocks;
        budget = blocks;
        queue.addAll(sections);
        queue.sort(Comparator.comparingDouble(s -> distanceSq(s, 0, 0, 0, camera[0], camera[1], camera[2])));
    }

    /**
     * The block budget after a frame: shrunk while frames are slow (from what is in view, so it bites at once), grown
     * while they are quick, and kept between {@code floor} and {@code total}.
     */
    static double adjust(double budget, double frameNanos, int visible, int total, int floor) {
        if (frameNanos > SLOW_NANOS) {
            budget = Math.min(budget, visible) * 0.94;
        } else if (frameNanos < FAST_NANOS) {
            budget = budget * 1.04 + 300;
        }
        return Math.max(Math.min(budget, total), Math.min(floor, total));
    }

    private static Section section(Map<Long, Section> byKey, int x, int y, int z) {
        int sx = Math.floorDiv(x, SECTION), sy = Math.floorDiv(y, SECTION), sz = Math.floorDiv(z, SECTION);
        long key = BlockPos.asLong(sx, sy, sz);
        return byKey.computeIfAbsent(key, k -> new Section(sx, sy, sz));
    }

    /** Squared distance from a point (relative to {@code origin}, the preview's anchor) to the middle of a section. */
    private static double distanceSq(Section s, double ox, double oy, double oz, double x, double y, double z) {
        double dx = ox + (s.sx + 0.5) * SECTION - x, dy = oy + (s.sy + 0.5) * SECTION - y, dz = oz + (s.sz + 0.5) * SECTION - z;
        return dx * dx + dy * dy + dz * dz;
    }

    List<GhostMesh.Special> specials() {
        return specials;
    }

    boolean done() {
        return next >= queue.size();
    }

    /** What the last frame drew: blocks and sections. */
    int drawnBlocks() {
        return drawnBlocks;
    }

    int totalBlocks() {
        return total;
    }

    /**
     * Leave out blocks the world already has (the same block where the preview puts it), as a build goes up; a block
     * broken again comes back. Off shows them all again.
     */
    void hideBuilt(boolean hide) {
        if (hide == hideBuilt) return;
        hideBuilt = hide;
        if (hide) return;
        for (Section s : sections) {
            if (!s.gone.isEmpty()) {
                s.gone.clear();
                markDirty(s);
            }
        }
    }

    private void markDirty(Section s) {
        if (s.dirty) return;
        s.dirty = true;
        dirty.add(s);
    }

    /** Checks the next slice of blocks against the world at {@code origin}. */
    private void scanBuilt(BlockPos origin) {
        int n = scanPositions.size();
        if (n == 0) return;
        int dx = origin.getX() - builtAt.getX(), dy = origin.getY() - builtAt.getY(), dz = origin.getZ() - builtAt.getZ();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int i = 0, count = Math.min(n, SCAN_PER_FRAME); i < count; i++) {
            if (scanCursor >= n) scanCursor = 0;
            BlockPos pos = scanPositions.get(scanCursor);
            Section s = scanSections.get(scanCursor++);
            at.set(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
            if (!level.isLoaded(at)) continue;
            boolean built = level.getBlockState(at).getBlock() == layout.get(pos).getBlock();
            if (built ? s.gone.add(pos) : s.gone.remove(pos)) markDirty(s);
        }
    }

    /** One section's mesh and stand-in, without its gone blocks. */
    private void make(Section s) {
        if (s.mesh != null) s.mesh.close();
        s.mesh = null;
        List<BlockPos> shown = s.positions;
        if (!s.gone.isEmpty()) {
            shown = new ArrayList<>(s.positions.size());
            for (BlockPos p : s.positions) if (!s.gone.contains(p)) shown.add(p);
        }
        if (!shown.isEmpty()) {
            s.mesh = GhostMesh.build(level, builtAt, layout, shown, Set.of(), size);
            if (s.mesh.isEmpty()) s.mesh = null;
        }
        int[] faces = s.faces;
        if (!s.gone.isEmpty() && faces.length > 0) {
            int[] kept = new int[faces.length];
            int k = 0;
            for (int i = 0; i < faces.length; i += 4) {
                if (s.gone.contains(builtAt.offset(faces[i], faces[i + 1], faces[i + 2]))) continue;
                System.arraycopy(faces, i, kept, k, 4);
                k += 4;
            }
            faces = java.util.Arrays.copyOf(kept, k);
        }
        if (faces.length > 0) s.standIn.set(BlockPreviewRenderer.faceMesh(faces, 0, 0, 0, 150));
        else s.standIn.free();
        s.built = true;
        s.rebuiltAt = Util.getNanos();
    }

    /** Makes sections for a few milliseconds, then remakes changed ones. Returns whether it made new ones. */
    private boolean build() {
        long end = Util.getNanos() + BUILD_NANOS;
        if (!done()) {
            do {
                Section s = queue.get(next++);
                s.dirty = false;
                dirty.remove(s);
                make(s);
            } while (!done() && Util.getNanos() < end);
            return true;
        }
        long now = Util.getNanos();
        for (int i = 0; i < dirty.size() && Util.getNanos() < end; i++) {
            Section s = dirty.get(i);
            if (!s.built || now - s.rebuiltAt < REBUILD_NANOS) continue;
            s.dirty = false;
            dirty.remove(i--);
            make(s);
        }
        return false;
    }

    /**
     * Makes what is due and draws what is in view and within budget.
     *
     * @param view   model-view matrix with the anchor at {@code origin} already in place
     * @param origin where the anchor is in the world
     * @return the stand-in faces of sections in view that are not drawn as blocks (to draw however the caller likes)
     */
    List<BlockPreviewRenderer.Buf> draw(Matrix4f view, float opacity, BlockPos origin, double camX, double camY, double camZ) {
        if (hideBuilt) scanBuilt(origin);
        boolean built = build();
        long now = Util.getNanos();
        if (lastFrame != 0) {
            double dt = Math.min(now - lastFrame, 100_000_000L); // a long stall is not what drawing costs
            frameNanos = frameNanos < 0 ? dt : frameNanos * 0.9 + dt * 0.1;
        }
        lastFrame = now;

        // What is in view, nearest first
        FrustumIntersection frustum = new FrustumIntersection(new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()));
        double ox = origin.getX() - camX, oy = origin.getY() - camY, oz = origin.getZ() - camZ;
        List<Section> inView = new ArrayList<>();
        int visibleBlocks = 0;
        for (Section s : sections) {
            double cx = ox + (s.sx + 0.5) * SECTION, cy = oy + (s.sy + 0.5) * SECTION, cz = oz + (s.sz + 0.5) * SECTION;
            if (!frustum.testSphere((float) cx, (float) cy, (float) cz, RADIUS)) continue;
            inView.add(s);
            visibleBlocks += s.blocks();
        }
        inView.sort(Comparator.comparingDouble(s -> distanceSq(s, ox, oy, oz, 0, 0, 0)));

        // Follow the frame rate (not while sections were being made, which costs frames of its own)
        if (!built && frameNanos > 0) {
            budget = adjust(budget, frameNanos, visibleBlocks, total, floor);
        }

        specials.clear();
        List<GhostMesh> drawn = new ArrayList<>();
        List<BlockPreviewRenderer.Buf> standIns = new ArrayList<>();
        int blocks = 0;
        for (Section s : inView) {
            boolean fits = s.built && s.mesh != null && (drawn.isEmpty() || blocks + s.blocks() <= budget);
            if (s.built && s.mesh == null && s.blocks() == 0 && !s.positions.isEmpty()) continue; // all built
            if (fits) {
                drawn.add(s.mesh);
                blocks += s.blocks();
                for (GhostMesh.Special special : s.mesh.specials()) {
                    if (specials.size() < MAX_SPECIALS) specials.add(special);
                }
            } else if (s.standIn.vb != null) {
                standIns.add(s.standIn);
            }
        }
        drawnBlocks = blocks;
        drawnSections = drawn.size();
        if (!drawn.isEmpty()) GhostMesh.drawMany(drawn, view, opacity);
        return standIns;
    }

    void close() {
        for (Section s : sections) {
            if (s.mesh != null) s.mesh.close();
            s.standIn.free();
            s.mesh = null;
        }
        sections.clear();
        queue.clear();
        dirty.clear();
        scanPositions.clear();
        scanSections.clear();
        layout.clear();
        specials.clear();
    }
}
