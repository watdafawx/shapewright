package io.github.watdafawx.shapewright.living.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.watdafawx.shapewright.living.net.LivingCrumbleS2C;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Blocks taken out of a build tumble, shrink and fall away, with dust and sound. */
final class Crumble {

    private static final int MAX_ACTIVE = 1500;
    private static final int MAX_PARTICLE_BLOCKS = 48;
    private static final int MAX_SOUNDS = 5;

    private static final class Piece {
        final BlockPos pos;
        final BlockState state;
        final long start;
        final long duration;
        final float vx, vy, vz, spinX, spinZ;

        Piece(BlockPos pos, BlockState state, long start, long duration, float vx, float vy, float vz, float spinX, float spinZ) {
            this.pos = pos;
            this.state = state;
            this.start = start;
            this.duration = duration;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.spinX = spinX;
            this.spinZ = spinZ;
        }
    }

    private static final List<Piece> ACTIVE = new ArrayList<>();
    private static final RandomSource RANDOM = RandomSource.create();
    private static Level level;

    private Crumble() {}

    static void add(LivingCrumbleS2C packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (mc.level != level) {
            ACTIVE.clear();
            level = mc.level;
        }
        int n = packet.positions().length;
        if (n == 0) return;
        long now = System.nanoTime();
        // Work out the middle so pieces fall outwards from it, and top blocks go last for a toppling look
        double mx = 0, my = 0, mz = 0;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        BlockPos[] pos = new BlockPos[n];
        for (int i = 0; i < n; i++) {
            pos[i] = BlockPos.of(packet.positions()[i]);
            mx += pos[i].getX() + 0.5;
            my += pos[i].getY();
            mz += pos[i].getZ() + 0.5;
            minY = Math.min(minY, pos[i].getY());
            maxY = Math.max(maxY, pos[i].getY());
        }
        mx /= n;
        mz /= n;
        int sounds = 0, dusty = 0;
        int every = Math.max(1, n / MAX_PARTICLE_BLOCKS);
        for (int i = 0; i < n; i++) {
            BlockState state = Block.stateById(packet.states()[i]);
            if (state.isAir()) continue;
            BlockPos p = pos[i];
            // Top first: blocks high up start sooner, so the build peels away from the top down
            long delay = (long) ((maxY - p.getY()) * 35_000_000L + RANDOM.nextInt(60) * 1_000_000L);
            double dx = p.getX() + 0.5 - mx, dz = p.getZ() + 0.5 - mz;
            double len = Math.max(0.3, Math.sqrt(dx * dx + dz * dz));
            float out = 0.6f + RANDOM.nextFloat() * 1.4f;
            if (ACTIVE.size() < MAX_ACTIVE) {
                ACTIVE.add(new Piece(p, state, now + delay, 700_000_000L + RANDOM.nextInt(400) * 1_000_000L,
                        (float) (dx / len * out + RANDOM.nextGaussian() * 0.6), 1.5f + RANDOM.nextFloat() * 2.5f,
                        (float) (dz / len * out + RANDOM.nextGaussian() * 0.6),
                        (RANDOM.nextFloat() - 0.5f) * 720f, (RANDOM.nextFloat() - 0.5f) * 720f));
            }
            if (i % every == 0 && dusty < MAX_PARTICLE_BLOCKS) {
                dusty++;
                mc.particleEngine.destroy(p, state);
            }
            if (sounds < MAX_SOUNDS && (i % Math.max(1, n / MAX_SOUNDS)) == 0) {
                sounds++;
                SoundType sound = state.getSoundType();
                mc.level.playLocalSound(p, sound.getBreakSound(), SoundSource.BLOCKS,
                        (sound.getVolume() + 1f) / 2f * 0.8f, sound.getPitch() * (0.75f + RANDOM.nextFloat() * 0.2f), false);
            }
        }
    }

    static void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ) {
        if (ACTIVE.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != level) {
            ACTIVE.clear();
            return;
        }
        long now = System.nanoTime();
        Iterator<Piece> it = ACTIVE.iterator();
        while (it.hasNext()) {
            Piece p = it.next();
            long age = now - p.start;
            if (age < 0) {
                // Still standing (the server already took the real block): show it whole until it goes
                draw(mc, poseStack, buffers, p, camX, camY, camZ, 0, 0, 0, 0, 0, 1);
                continue;
            }
            if (age > p.duration) {
                it.remove();
                continue;
            }
            float t = age / (float) p.duration;
            float sec = age / 1e9f;
            float x = p.vx * sec, z = p.vz * sec;
            float y = p.vy * sec - 9.0f * sec * sec;
            float scale = 1f - t * t * 0.9f;
            draw(mc, poseStack, buffers, p, camX, camY, camZ, x, y, z, p.spinX * t, p.spinZ * t, scale);
        }
        buffers.endBatch();
    }

    private static void draw(Minecraft mc, PoseStack poseStack, MultiBufferSource.BufferSource buffers, Piece p,
                             double camX, double camY, double camZ, float x, float y, float z, float rx, float rz, float scale) {
        poseStack.pushPose();
        poseStack.translate(p.pos.getX() - camX + 0.5 + x, p.pos.getY() - camY + 0.5 + y, p.pos.getZ() - camZ + 0.5 + z);
        poseStack.mulPose(Axis.XP.rotationDegrees(rx));
        poseStack.mulPose(Axis.ZP.rotationDegrees(rz));
        poseStack.scale(scale, scale, scale);
        poseStack.translate(-0.5, -0.5, -0.5);
        try {
            mc.getBlockRenderer().renderSingleBlock(p.state, poseStack, buffers,
                    LevelRenderer.getLightColor(mc.level, p.pos), OverlayTexture.NO_OVERLAY);
        } catch (RuntimeException ignored) {
            // A block that cannot be drawn on its own is simply skipped
        }
        poseStack.popPose();
    }

    static void clear() {
        ACTIVE.clear();
    }
}
