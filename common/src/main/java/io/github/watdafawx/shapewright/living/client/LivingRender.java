package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.living.LivingPath;
import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Everything the hammer draws in the world: ghosts, the golden line, handles, the spectral hand, highlights. */
final class LivingRender {

    private static final int GOLD = 0xF2C14E, GOLD_HOT = 0xFFE7A0, CYAN = 0x5CD6EB, RED = 0xFF5A5A, WHITE = 0xFFFFFF;
    /** Highlights for builds bigger than this many blocks fall back to a box. */
    private static final int SHELL_LIMIT = 4000;

    private LivingRender() {}

    // ---- cached GPU ghosts ------------------------------------------------------------------------------

    private record GhostKey(Object blocks, Object level, Object models) {}

    private static final class Slot {
        @Nullable GhostKey key;
        @Nullable GhostBlocks mesh;

        @Nullable GhostBlocks get(Map<BlockPos, BlockState> blocks) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return null;
            // The stone model is a new object after a resource reload, when the old mesh's texture places are stale
            GhostKey k = new GhostKey(blocks, mc.level, mc.getBlockRenderer().getBlockModel(Blocks.STONE.defaultBlockState()));
            if (!k.equals(key)) {
                free();
                key = k;
                mesh = GhostBlocks.build(mc.level, blocks);
            }
            return mesh;
        }

        void free() {
            if (mesh != null) mesh.close();
            mesh = null;
            key = null;
        }
    }

    private static final Slot PREVIEW = new Slot();
    private static final List<Slot> PENDING = new ArrayList<>();

    /** Exposed faces of a set of cells, worked out once per set. */
    private static final Map<Object, int[]> SHELLS = new IdentityHashMap<>();

    private static long lastSparkle;

    static void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ,
                       boolean holding) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        Fx.freeStale();
        float time = (System.nanoTime() % 1_000_000_000_000L) / 1e9f;
        float pulse = (float) (0.5 + 0.5 * Math.sin(time * 3.5));
        Matrix4f pose = poseStack.last().pose();

        // Edits on their way to the server keep showing until the answer comes
        int slot = 0;
        for (Map.Entry<UUID, LivingClient.Pending> e : LivingClient.pending().entrySet()) {
            LivingClient.Pending p = e.getValue();
            if (p.after() == null) continue;
            while (PENDING.size() <= slot) PENDING.add(new Slot());
            Plans.Diff d = Plans.diff(p.before(), p.after());
            if (d.changed().isEmpty()) continue;
            drawGhost(PENDING.get(slot++), d.changed(), poseStack, camX, camY, camZ, 1f, 0.95f, 0.8f, 0.35f + 0.15f * pulse);
        }
        for (int i = slot; i < PENDING.size(); i++) PENDING.get(i).free();
        if (!holding) {
            PREVIEW.free();
            return;
        }

        LivingClient.Preview preview = LivingClient.preview();
        Tool tool = LivingClient.tool();

        // ---- the ghost of what would be built ---------------------------------------------------------
        if (preview != null && !preview.removing()) {
            Plans.Diff d = Plans.diff(preview.before(), preview.after());
            if (!d.changed().isEmpty()) {
                float a = 0.5f + 0.18f * pulse;
                drawGhost(PREVIEW, d.changed(), poseStack, camX, camY, camZ, 1f, 0.93f, 0.72f, a);
            } else {
                PREVIEW.free();
            }
            if (!d.removed().isEmpty()) {
                Fx fx = Fx.begin(pose, camX, camY, camZ);
                shell(fx, d.removed(), Fx.argb(RED, 0.22f + 0.12f * pulse));
                fx.end(false, false);
            }
            // A faint outline of the whole new build, so it reads as one shape from a distance
            if (preview.after() != null && d.changed().size() < SHELL_LIMIT) {
                Fx fx = Fx.begin(pose, camX, camY, camZ);
                shell(fx, Plans.blueprint(preview.after()).blocks().keySet(), Fx.argb(GOLD, 0.06f + 0.05f * pulse));
                fx.end(true, false);
            }
        } else {
            PREVIEW.free();
        }

        // ---- highlight of the build being aimed at --------------------------------------------------------
        if (tool == Tool.STYLE || tool == Tool.REMOVE || tool == Tool.OPENING) {
            Builds.Build b = tool == Tool.STYLE && LivingClient.styleId() != null ? Builds.get(LivingClient.styleId()) : null;
            if (b == null) b = LivingClient.aimed();
            if (b != null) {
                boolean mine = b.editable();
                int color = !mine ? 0x888888 : tool == Tool.REMOVE ? RED : CYAN;
                // Restyling is about seeing the new look, so its skin is barely there
                float alpha = tool == Tool.REMOVE ? 0.28f + 0.18f * pulse
                        : tool == Tool.STYLE ? 0.025f + 0.025f * pulse : 0.12f + 0.08f * pulse;
                Fx fx = Fx.begin(pose, camX, camY, camZ);
                if (b.blueprint().blocks().size() <= SHELL_LIMIT) shell(fx, b.blueprint().blocks().keySet(), Fx.argb(color, alpha));
                else boxOutline(fx, b.box().minX, b.box().minY, b.box().minZ, b.box().maxX, b.box().maxY, b.box().maxZ, Fx.argb(color, 0.9f));
                fx.end(tool != Tool.REMOVE, false);
                // The path through it, so the shape of the build is clear even behind other blocks
                Fx line = Fx.begin(pose, camX, camY, camZ);
                path(line, LivingClient.paths(b.spec()), 0.05, Fx.argb(color, 0.5f));
                line.end(true, true);
            }
            if (tool == Tool.OPENING && LivingClient.hoverOpening() != null && b != null) {
                markOpening(pose, camX, camY, camZ, b.spec(), LivingClient.hoverOpening().at(), LivingClient.hoverOpening().type().width,
                        LivingClient.hoverOpening().type().sill, LivingClient.hoverOpening().type().height, pulse);
            }
        }

        // ---- drawing: the golden line through the points ----------------------------------------------------
        if (tool.draws()) {
            List<BlockPos> pts = LivingClient.drawPoints();
            BlockPos cursor = LivingClient.cursor();
            Spec s = LivingClient.drawSpec();
            Fx glow = Fx.begin(pose, camX, camY, camZ);
            if (s != null) {
                LivingPath path = LivingClient.paths(s);
                path(glow, path, 0.16, Fx.argb(GOLD, 0.25f));
                path(glow, path, 0.05, Fx.argb(GOLD_HOT, 0.95f));
                flowingSparks(glow, path, time);
            }
            for (int i = 0; i < pts.size(); i++) {
                Vec3 c = LivingPath.centre(pts.get(i)).add(0, 0.5, 0);
                glow.gem(c, 0.16, time * 1.5 + i, Fx.argb(GOLD_HOT, 0.95f), Fx.argb(GOLD, 0.6f));
                glow.ring(LivingPath.centre(pts.get(i)).add(0, 0.02, 0), 0.42, 0.04, Fx.argb(GOLD, 0.7f));
            }
            if (cursor != null) {
                Vec3 c = LivingPath.centre(cursor);
                float r = 0.35f + 0.08f * pulse;
                glow.ring(c.add(0, 0.02, 0), r, 0.05, Fx.argb(WHITE, 0.85f));
                glow.ring(c.add(0, 0.02, 0), r + 0.2, 0.03, Fx.argb(GOLD, 0.45f));
                glow.gem(c.add(0, 0.55 + 0.08 * pulse, 0), 0.12, -time * 2, Fx.argb(WHITE, 0.9f), Fx.argb(GOLD, 0.7f));
                // A beam down from high up so the spot is easy to find
                glow.line(c.add(0, 0.05, 0), c.add(0, 2.2, 0), 0.025, Fx.argb(GOLD, 0.35f));
            }
            glow.end(true, false);
            // The same line faintly through walls, so it never gets lost behind a hill
            if (s != null) {
                Fx xray = Fx.begin(pose, camX, camY, camZ);
                path(xray, LivingClient.paths(s), 0.03, Fx.argb(GOLD, 0.22f));
                xray.end(true, true);
            }
        }

        // ---- grabbing: handles, the spectral hand ------------------------------------------------------------
        if (tool == Tool.GRAB) renderGrab(mc, pose, camX, camY, camZ, time, pulse);
    }

    private static void drawGhost(Slot slot, Map<BlockPos, BlockState> blocks, PoseStack poseStack,
                                  double camX, double camY, double camZ, float r, float g, float b, float a) {
        GhostBlocks mesh = slot.get(blocks);
        if (mesh == null) return;
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose())
                .translate((float) (mesh.origin.getX() - camX), (float) (mesh.origin.getY() - camY), (float) (mesh.origin.getZ() - camZ));
        try {
            mesh.draw(view, r, g, b, a);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
    }

    // ---- grab --------------------------------------------------------------------------------------------

    private static void renderGrab(Minecraft mc, Matrix4f pose, double camX, double camY, double camZ, float time, float pulse) {
        LivingClient.Drag drag = LivingClient.drag();
        LivingClient.Handle hover = LivingClient.hoverHandle();
        Fx fx = Fx.begin(pose, camX, camY, camZ);
        Fx xray = Fx.begin(pose, camX, camY, camZ);
        // The paths of grabbable builds, faint, so the handles read as belonging to something
        Set<UUID> pathed = new HashSet<>();
        for (LivingClient.Handle h : LivingClient.handles()) {
            if (!pathed.add(h.id())) continue;
            Builds.Build b = Builds.get(h.id());
            if (b == null) continue;
            Spec s = drag != null && drag.id().equals(h.id()) && LivingClient.dragSpec() != null ? LivingClient.dragSpec() : b.spec();
            boolean active = drag != null ? drag.id().equals(h.id()) : hover != null && hover.id().equals(h.id());
            topLine(fx, s, active ? 0.07 : 0.025, Fx.argb(active ? GOLD_HOT : GOLD, active ? 0.8f : 0.3f));
        }
        for (LivingClient.Handle h : LivingClient.handles()) {
            boolean dragged = drag != null && drag.id().equals(h.id()) && drag.handle() == h.index();
            if (dragged) continue;
            boolean hot = hover != null && hover.id().equals(h.id()) && hover.index() == h.index();
            boolean mid = h.index() >= 100, height = h.index() < 0;
            int color = height ? WHITE : mid ? CYAN : GOLD;
            double r = (mid ? 0.13 : 0.18) * (hot ? 1.5 + 0.15 * pulse : 1);
            float a = hot ? 1f : 0.75f;
            fx.gem(h.pos(), r, time * (hot ? 3 : 1.2) + h.index(), Fx.argb(hot ? WHITE : color, a), Fx.argb(color, a * 0.7f));
            xray.gem(h.pos(), r * 0.8, time + h.index(), Fx.argb(color, 0.3f), Fx.argb(color, 0.15f));
            if (height) {
                // Up/down arrows on the height handle
                fx.line(h.pos().add(0, r * 1.6, 0), h.pos().add(0, r * 3.2, 0), 0.03, Fx.argb(WHITE, a * 0.8f));
                fx.line(h.pos().add(0, -r * 1.6, 0), h.pos().add(0, -r * 3.2, 0), 0.03, Fx.argb(WHITE, a * 0.8f));
            }
            if (hot) fx.ring(h.pos(), 0.45 + 0.08 * pulse, 0.03, Fx.argb(WHITE, 0.8f));
        }
        if (drag != null && LivingClient.dragShown() != null) spectralHand(mc, fx, xray, LivingClient.dragShown(), time, pulse);
        fx.end(true, false);
        xray.end(true, true);
    }

    /**
     * A ghostly arm from the hammer to the handle: a glowing, gently swaying beam, a hand of light gripping the gem,
     * and a fading trail where the handle has been.
     */
    private static void spectralHand(Minecraft mc, Fx fx, Fx xray, Vec3 at, float time, float pulse) {
        var player = mc.player;
        if (player == null) return;
        float pt = mc.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 eye = player.getEyePosition(pt);
        Vec3 look = player.getViewVector(pt);
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 up = right.cross(look).normalize();
        Vec3 hand = eye.add(look.scale(0.6)).add(right.scale(0.38)).add(up.scale(-0.32));

        // Beam: a curve that sags a little and ripples
        List<Vec3> beam = new ArrayList<>();
        Vec3 mid = hand.lerp(at, 0.5).add(0, -0.4 - 0.15 * Math.sin(time * 2.3), 0);
        for (int i = 0; i <= 24; i++) {
            double t = i / 24.0;
            Vec3 a = hand.lerp(mid, t), b = mid.lerp(at, t);
            Vec3 p = a.lerp(b, t);
            double wobble = Math.sin(t * Math.PI) * 0.06 * Math.sin(time * 9 - t * 12);
            beam.add(p.add(up.scale(wobble)));
        }
        fx.ribbon(beam, 0.11, Fx.argb(CYAN, 0.05f), Fx.argb(CYAN, 0.35f));
        fx.ribbon(beam, 0.03, Fx.argb(WHITE, 0.15f), Fx.argb(WHITE, 0.9f));

        // The hand: a palm glow and five fingers curling round the gem
        Vec3 toward = hand.subtract(at).normalize();
        Vec3 side = toward.cross(new Vec3(0, 1, 0));
        side = side.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : side.normalize();
        Vec3 over = side.cross(toward).normalize();
        Vec3 palm = at.add(toward.scale(0.42));
        double grip = 0.75 + 0.1 * pulse;
        for (int f = 0; f < 5; f++) {
            double ang = -1.1 + f * 0.55 + (f == 0 ? -0.5 : 0);
            Vec3 dir = over.scale(Math.cos(ang)).add(side.scale(Math.sin(ang)));
            List<Vec3> finger = new ArrayList<>();
            for (int k = 0; k <= 6; k++) {
                double u = k / 6.0;
                double reach = 0.32 * Math.sin(u * Math.PI * grip);
                double forward = u * 0.62;
                finger.add(palm.subtract(toward.scale(forward)).add(dir.scale(0.08 + reach)));
            }
            fx.ribbon(finger, 0.035, Fx.argb(CYAN, 0.75f), Fx.argb(WHITE, 0.95f));
        }
        fx.gem(palm, 0.1, time * 2, Fx.argb(WHITE, 0.6f), Fx.argb(CYAN, 0.4f));
        // The grabbed handle itself
        fx.gem(at, 0.24 + 0.04 * pulse, time * 4, Fx.argb(WHITE, 1f), Fx.argb(GOLD_HOT, 0.9f));
        fx.ring(at, 0.55 + 0.1 * pulse, 0.035, Fx.argb(CYAN, 0.8f));
        xray.gem(at, 0.2, time * 4, Fx.argb(CYAN, 0.5f), Fx.argb(CYAN, 0.3f));

        // Trail
        List<Vec3> trail = LivingClient.trail();
        if (trail.size() >= 2) fx.ribbon(new ArrayList<>(trail), 0.09, Fx.argb(CYAN, 0f), Fx.argb(GOLD_HOT, 0.55f));

        // Sparkles drifting off the handle
        long now = System.nanoTime();
        if (now - lastSparkle > 60_000_000L && mc.level != null) {
            lastSparkle = now;
            var r = mc.level.random;
            mc.level.addParticle(ParticleTypes.END_ROD, at.x + (r.nextDouble() - 0.5) * 0.4, at.y + (r.nextDouble() - 0.5) * 0.4,
                    at.z + (r.nextDouble() - 0.5) * 0.4, (r.nextDouble() - 0.5) * 0.02, 0.02, (r.nextDouble() - 0.5) * 0.02);
        }
    }

    // ---- shapes ------------------------------------------------------------------------------------------

    private static void path(Fx fx, LivingPath path, double halfWidth, int argb) {
        List<Vec3> s = path.samples();
        if (s.size() < 2) return;
        List<Vec3> pts = new ArrayList<>(s.size() / 2 + 2);
        for (int i = 0; i < s.size(); i += 2) pts.add(s.get(i).add(0, 0.06, 0));
        if ((s.size() - 1) % 2 != 0) pts.add(s.getLast().add(0, 0.06, 0));
        fx.ribbon(pts, halfWidth, argb, argb);
    }

    /** The path drawn at handle height, joining the handles of one build. */
    private static void topLine(Fx fx, Spec spec, double halfWidth, int argb) {
        Vec3 first = LivingClient.handlePos(spec, 0);
        if (first == null) return;
        double rise = first.y - spec.points().getFirst().getY();
        List<Vec3> s = LivingClient.paths(spec).samples();
        List<Vec3> pts = new ArrayList<>();
        for (int i = 0; i < s.size(); i += 3) pts.add(s.get(i).add(0, rise, 0));
        pts.add(s.getLast().add(0, rise, 0));
        fx.ribbon(pts, halfWidth, argb, argb);
    }

    /** Little lights that run along the line towards the cursor. */
    private static void flowingSparks(Fx fx, LivingPath path, float time) {
        double len = path.length();
        if (len < 0.5) return;
        double spacing = 1.6;
        double offset = (time * 3.0) % spacing;
        for (double s = offset; s < len; s += spacing) {
            Vec3 p = path.at(s).add(0, 0.06, 0);
            fx.gem(p, 0.06, time * 4 + s, Fx.argb(WHITE, 0.9f), Fx.argb(GOLD_HOT, 0.7f));
        }
    }

    private static void markOpening(Matrix4f pose, double camX, double camY, double camZ, Spec spec, float at, int width,
                                    int sill, int height, float pulse) {
        LivingPath path = LivingClient.paths(spec);
        Vec3 c = path.at(at);
        Vec3 t = path.tangent(at);
        Vec3 half = t.scale(width / 2.0);
        double y0 = spec.points().getFirst().getY() + sill;
        double yBase = Math.floor(c.y) + sill;
        if (Double.isNaN(yBase)) yBase = y0;
        Vec3 a = new Vec3(c.x - half.x, yBase, c.z - half.z), b = new Vec3(c.x + half.x, yBase, c.z + half.z);
        Vec3 a2 = a.add(0, height, 0), b2 = b.add(0, height, 0);
        Fx fx = Fx.begin(pose, camX, camY, camZ);
        int col = Fx.argb(RED, 0.7f + 0.3f * pulse);
        fx.line(a, b, 0.04, col);
        fx.line(b, b2, 0.04, col);
        fx.line(b2, a2, 0.04, col);
        fx.line(a2, a, 0.04, col);
        fx.end(true, true);
    }

    /** Translucent skin over the outside faces of the cells. */
    private static void shell(Fx fx, Collection<BlockPos> cells, int argb) {
        int[] faces = SHELLS.get(cells);
        if (faces == null) {
            if (SHELLS.size() > 32) SHELLS.clear();
            faces = faces(cells);
            SHELLS.put(cells, faces);
        }
        for (int i = 0; i < faces.length; i += 4) fx.face(faces[i], faces[i + 1], faces[i + 2], faces[i + 3], argb);
    }

    private static int[] faces(Collection<BlockPos> cells) {
        Set<BlockPos> set = cells instanceof Set<BlockPos> s ? s : new HashSet<>(cells);
        int[] out = new int[Math.min(cells.size(), SHELL_LIMIT) * 6 * 4];
        int n = 0, count = 0;
        for (BlockPos p : cells) {
            if (count++ >= SHELL_LIMIT) break;
            for (int side = 0; side < 6; side++) {
                BlockPos q = switch (side) {
                    case 0 -> p.below();
                    case 1 -> p.above();
                    case 2 -> p.north();
                    case 3 -> p.south();
                    case 4 -> p.west();
                    default -> p.east();
                };
                if (set.contains(q)) continue;
                out[n++] = p.getX();
                out[n++] = p.getY();
                out[n++] = p.getZ();
                out[n++] = side;
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static void boxOutline(Fx fx, double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        double w = 0.05;
        Vec3[] c = {new Vec3(x0, y0, z0), new Vec3(x1, y0, z0), new Vec3(x1, y0, z1), new Vec3(x0, y0, z1),
                new Vec3(x0, y1, z0), new Vec3(x1, y1, z0), new Vec3(x1, y1, z1), new Vec3(x0, y1, z1)};
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] e : edges) fx.line(c[e[0]], c[e[1]], w, argb);
    }

    static void freeAll() {
        PREVIEW.free();
        PENDING.forEach(Slot::free);
        SHELLS.clear();
    }
}
