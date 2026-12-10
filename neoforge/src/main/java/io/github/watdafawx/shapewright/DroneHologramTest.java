package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Drone Station hologram with a huge schematic: loads {@code run/schematics/mars.schem} (any big file under that
 * name) into a station, shows the preview and compares the frame rate with the preview off. Also records the
 * longest frame while the outline is uploaded. Runs only with AE2 in the run's mods and the file in place.
 */
final class DroneHologramTest {
    static final Path FILE = Path.of("schematics", "mars.schem");
    private static final BlockPos STATION = new BlockPos(9000, -60, 9000);

    private static boolean listening;
    private static long lastFrame, maxFrameNs;

    private DroneHologramTest() {}

    static boolean present() {
        return Files.isRegularFile(FILE);
    }

    private static void onFrame(RenderFrameEvent.Pre event) {
        long now = System.nanoTime();
        if (lastFrame != 0) maxFrameNs = Math.max(maxFrameNs, now - lastFrame);
        lastFrame = now;
    }

    private static DroneStationBlockEntity clientStation() {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    static SelfTest.Seq scenario() {
        int[] fps = {0, 0, 0};
        long[] loadMax = {0};
        long[] loadStart = {0};
        long[] ghost = {0, 0};
        return new SelfTest.Seq("drone-hologram")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.setNoGravity(true);
                    p.teleportTo(p.serverLevel(), STATION.getX() - 60.5, 40, STATION.getZ() - 60.5, -45, 8);
                })
                .waitTicks(200) // let the far-away chunks load
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.resizeDisplay();
                    // Uncapped, or every view reads the same capped number
                    mc.options.framerateLimit().set(260);
                    mc.options.enableVsync().set(false);
                    mc.getWindow().updateVsync(false);
                    // Towards the middle of the 392 x 262 x 392 schematic, from just outside its corner
                    mc.player.setYRot(-45);
                    mc.player.setXRot(-5);
                    if (!listening) {
                        NeoForge.EVENT_BUS.addListener(DroneHologramTest::onFrame);
                        listening = true;
                    }
                })
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var station = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                    try {
                        station.replaceBlueprint(FILE.getFileName().toString(), Files.readAllBytes(FILE));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    station.setPreviewOffset(new BlockPos(0, 3, 0));
                    station.setPreviewing(true);
                    station.setChanged();
                    level.sendBlockUpdated(STATION, station.getBlockState(), station.getBlockState(), 3);
                    loadStart[0] = System.nanoTime();
                    maxFrameNs = 0;
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && s.isPreviewing && s.getBlueprint() != null;
                }, 2400, "the client never got the schematic")
                .run(() -> SelfTest.log(String.format(Locale.ROOT, "drone-hologram: schematic on the client after %.1f s",
                        (System.nanoTime() - loadStart[0]) / 1e9)))
                // Ghost blocks first (the default): the model is built on a worker, the mesh a budget per frame
                .waitTicks(300)
                .run(() -> ghost[1] = maxFrameNs)
                .waitTicks(120)
                .run(() -> ghost[0] = Minecraft.getInstance().getFps())
                .check("drone-hologram-ghost", () -> {
                    var s = clientStation();
                    var m = s == null ? null : io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts.model(s);
                    SelfTest.log(String.format(Locale.ROOT,
                            "drone-hologram: ghost %s, %d fps, longest frame while loading %.1f ms",
                            m == null ? "none" : m.count() + " blocks, " + m.ghosts().size() + " previews", ghost[0], ghost[1] / 1e6));
                    if (m == null) return List.of("no ghost model for the Mars schematic");
                    return ghost[0] >= 30 ? List.of() : List.of("only " + ghost[0] + " fps with the Mars ghost");
                })
                // The rest measures the line outline, which ghost mode skips before a build
                .run(() -> {
                    io.github.watdafawx.shapewright.drones.config.ClientConfig.GHOST_BLOCKS.set(false);
                    maxFrameNs = 0;
                })
                .waitTicks(200) // outline built on its thread, then uploaded a few pieces per frame
                .run(() -> loadMax[0] = maxFrameNs)
                .waitTicks(120) // the fps counter updates once a second
                .run(() -> fps[0] = Minecraft.getInstance().getFps())
                .check("drone-hologram", () -> {
                    var s = clientStation();
                    if (s != null) {
                        var mc = Minecraft.getInstance();
                        var w = s.getWireframe();
                        var cam = mc.gameRenderer.getMainCamera().getPosition();
                        SelfTest.log(String.format(Locale.ROOT,
                                "drone-hologram: camera %.1f %.1f %.1f yaw %.0f pitch %.0f, wireframe %s, bounds %s",
                                cam.x, cam.y, cam.z, mc.player.getYRot(), mc.player.getXRot(),
                                w == null ? "null" : (w.edges().length / 6) + " lines " + w.min() + ".." + w.max() + " " + w.detail(),
                                s.getPreviewBounds()));
                    }
                    if (s == null || !s.isPreviewing) return List.of("station is not previewing on the client");
                    // The outline is only fetched while drawn: none means the hologram was never rendered.
                    return s.getWireframe() != null ? List.of() : List.of("the hologram outline was never drawn");
                })
                // Same view drawn the old way (immediate lines every frame), to compare
                .run(() -> io.github.watdafawx.shapewright.drones.config.ClientConfig.HOLOGRAM_GPU_BUFFERS.set(false))
                .waitTicks(120)
                .run(() -> fps[2] = Minecraft.getInstance().getFps())
                .check("drone-hologram-immediate", () -> List.of())
                .run(() -> {
                    io.github.watdafawx.shapewright.drones.config.ClientConfig.HOLOGRAM_GPU_BUFFERS.set(true);
                    io.github.watdafawx.shapewright.drones.config.ClientConfig.GHOST_BLOCKS.set(true);
                })
                .onServerRun(p -> {
                    var station = (DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION);
                    station.setPreviewing(false);
                    station.setChanged();
                    p.serverLevel().sendBlockUpdated(STATION, station.getBlockState(), station.getBlockState(), 3);
                })
                .waitTicks(140)
                .run(() -> fps[1] = Minecraft.getInstance().getFps())
                .check("drone-hologram-off", () -> {
                    SelfTest.log(String.format(Locale.ROOT,
                            "drone-hologram: preview %d fps (GPU buffers), %d fps (immediate), preview off %d fps, longest frame while loading %.1f ms",
                            fps[0], fps[2], fps[1], loadMax[0] / 1e6));
                    return fps[0] >= 30 ? List.of() : List.of("only " + fps[0] + " fps with the Mars hologram");
                });
    }
}
