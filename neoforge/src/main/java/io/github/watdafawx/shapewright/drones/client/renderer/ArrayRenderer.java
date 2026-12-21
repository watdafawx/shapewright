package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import io.github.watdafawx.shapewright.drones.PersonalArray;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity.ClientDrone;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import io.github.watdafawx.shapewright.drones.network.ArrayFlightPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.particles.DustParticleOptions;
import org.joml.Vector3f;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Cosmetic only. The server's BuildQueue pays for and lands each block once. */
public final class ArrayRenderer {
    private static final RenderType SHELL = RenderType.entityCutout(ResourceLocation.fromNamespaceAndPath(
        "shapewright", "textures/entities/array_white.png"));
    private static final ModelPart BOX = new ModelPart(List.of(CubeListBuilder.create().texOffs(0, 0)
        .addBox(-.5f, -.5f, -.5f, 1, 1, 1).getCubes().getFirst().bake(16, 16)), Map.of());
    private static final Map<Player, ArrayRenderer> ARRAYS = new WeakHashMap<>();
    private static final DustParticleOptions TRAIL = new DustParticleOptions(new Vector3f(.08f, .9f, 1f), .55f);
    private static final int GLOW = LightTexture.FULL_BRIGHT;
    static DroneStationRenderer flights;

    private final Pod left = new Pod(), right = new Pod();
    private boolean alternate;

    private static final class Pod {
        final List<ClientDrone> drones = new ArrayList<>();
        Vec3 last;
        double lastTime;
        float open;
        int particleTick;
    }

    public static void launch(ArrayFlightPacket packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !ClientConfig.showDrones() || !(level.getEntity(packet.playerId()) instanceof Player player)) return;
        var array = ARRAYS.computeIfAbsent(player, ignored -> new ArrayRenderer());
        var batch = packet.batch();
        for (int i = 0; i < batch.positions().length; i++) {
            Pod pod = array.alternate ? array.left : array.right;
            array.alternate = !array.alternate;
            if (pod.drones.size() >= Math.min(64, ClientConfig.maxVisibleDrones() / 2)) pod.drones.removeFirst();
            pod.drones.add(new ClientDrone(net.minecraft.core.BlockPos.of(batch.positions()[i]),
                Block.stateById(batch.states()[i]), level.getGameTime(), batch.ticks(), false));
        }
    }

    public static boolean inFlight(Player player) {
        var array = ARRAYS.get(player);
        return array != null && (!array.left.drones.isEmpty() || !array.right.drones.isEmpty());
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || flights == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float pt = mc.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 camera = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        for (Player player : mc.level.players()) {
            if (!player.position().closerThan(camera, 64) || player.isSpectator() || player.isInvisible()
                    || player.isSleeping() || !PersonalArray.worn(player, true)) {
                ARRAYS.remove(player);
                continue;
            }
            var array = ARRAYS.computeIfAbsent(player, ignored -> new ArrayRenderer());
            boolean firstPerson = player == mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson();
            float yaw = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot);
            Vec3 center = player.getPosition(pt).add(0, player.getBbHeight() * .82, 0);
            double time = player.tickCount + pt;
            int light = LevelRenderer.getLightColor(mc.level, player.blockPosition());
            for (int side = -1; side <= 1; side += 2) {
                Pod pod = side < 0 ? array.left : array.right;
                pod.drones.removeIf(d -> mc.level.getGameTime() > d.endTick());
                boolean active = !pod.drones.isEmpty();
                float dt = (float) Mth.clamp(time - pod.lastTime, 0, 5);
                pod.lastTime = time;
                pod.open = Mth.clamp(pod.open + dt * (active ? .45f : -.2f), 0, 1);
                double phase = time * .135 + side * 1.4;
                Vec3 goal = center.add(new Vec3(side * (.72 + .13 * pod.open), .05 * Math.sin(phase),
                    -.13 + .13 * pod.open).yRot(-yaw * Mth.DEG_TO_RAD));
                if (pod.last == null || pod.last.distanceToSqr(goal) > 2.25) pod.last = goal;
                pod.last = pod.last.lerp(goal, 1 - Math.exp(-dt * .85));
                if (!firstPerson && player.tickCount != pod.particleTick
                        && player.walkDist != player.walkDistO && camera.closerThan(pod.last, 24)) {
                    pod.particleTick = player.tickCount;
                    mc.level.addParticle(TRAIL,
                        pod.last.x, pod.last.y - .23, pod.last.z, 0, -.035, 0);
                }
                Vec3 offset = pod.last.subtract(camera);
                var pose = event.getPoseStack();
                if (!firstPerson) {
                    pose.pushPose();
                    pose.translate(offset.x, offset.y, offset.z);
                    pose.mulPose(Axis.YP.rotationDegrees(-yaw));
                    draw(pose, buffers.getBuffer(SHELL), light, pod.open, (float) (time * side));
                    pose.popPose();
                }
                if (active) flights.drawArrayFlights(mc.level, pod.last, pod.drones, pt, pose, buffers);
            }
        }
        buffers.endBatch(SHELL);
    }

    private static void draw(PoseStack pose, VertexConsumer out, int light, float open, float time) {
        box(pose, out, 0, 0, 0, 3.4f, 4.2f, 3.4f, 0xff242939, light);
        for (int side = -1; side <= 1; side += 2) {
            float x = side * (2.15f + open * .9f);
            box(pose, out, x, 0, 0, 1, 4, 3.8f, 0xffdce8fa, light);
            box(pose, out, x, 0, 0, .5f, 2.5f, 4.1f, 0xff35edf9, GLOW);
            box(pose, out, x + side * .52f, 0, 0, .2f, 2, 2, 0xff463582, light);
            box(pose, out, x + side * .65f, 0, 0, .15f, 1.25f, 1.25f, 0xffbf84ff, GLOW);
            box(pose, out, side * 1.4f, 2.35f, 0, 1.6f, 1, 3.2f, 0xffe4efff, light);
            box(pose, out, side * 1.4f, -2.35f, 0, 1.6f, 1, 3.2f, 0xff7888a0, light);
            pose.pushPose();
            pose.translate(0, 0, side * .119);
            pose.mulPose(Axis.ZP.rotationDegrees(time * 4));
            box(pose, out, 0, 0, 0, 2.2f, 2.2f, .6f, 0xff9851f9, GLOW);
            box(pose, out, 0, 0, 0, 1.24f, 1.24f, .8f, 0xffe0c9ff, GLOW);
            pose.popPose();
        }
        box(pose, out, 0, 3, 0, 1.75f, .85f, 2.45f, 0xffeef6ff, light);
        box(pose, out, 0, -3, 0, 1.75f, .8f, 2.4f, 0xff35edf9, GLOW);
        box(pose, out, 0, -4.1f, 0, .9f, .5f, 1.25f, 0xff1babbc, GLOW);
    }

    private static void box(PoseStack pose, VertexConsumer out, float x, float y, float z,
                            float w, float h, float d, int color, int light) {
        pose.pushPose();
        pose.translate(x / 16, y / 16, z / 16);
        pose.scale(w, h, d);
        BOX.render(pose, out, light, OverlayTexture.NO_OVERLAY, color);
        pose.popPose();
    }
}

