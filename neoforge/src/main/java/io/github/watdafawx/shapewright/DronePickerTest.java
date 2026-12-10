package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.screen.SchematicLibraryScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The Drone Station's Schematics tab: the loaded schematic shows with its picture, "Choose schematic..." opens the
 * schematic library (folders, plus old {@code .schematic} files only the station reads), hovering a card shows the
 * large preview, and picking one loads it into the station. Runs only with AE2 in the run's mods.
 */
final class DronePickerTest {
    private static final BlockPos STATION = new BlockPos(9200, -60, 9200);

    private DronePickerTest() {}

    private static DroneStationBlockEntity clientStation() {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    private static void writeFixtures(Path dir) throws IOException {
        Map<ShapeGenerator.Cell, BlockState> hut = new HashMap<>();
        for (int x = 0; x < 5; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 5; z++) {
            boolean wall = x == 0 || x == 4 || z == 0 || z == 4 || y == 3;
            if (wall) hut.put(new ShapeGenerator.Cell(x, y, z), y == 3 ? Blocks.OAK_PLANKS.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState());
        }
        Map<ShapeGenerator.Cell, BlockState> tower = new HashMap<>();
        for (int y = 0; y < 9; y++) tower.put(new ShapeGenerator.Cell(0, y, 0), Blocks.STONE_BRICKS.defaultBlockState());
        Files.createDirectories(dir.resolve("Village"));
        Files.createDirectories(dir.resolve("Castle"));
        SchematicWriter.write(dir.resolve("Village/DroneHut.schem"), hut);
        SchematicWriter.write(dir.resolve("Castle/DroneTower.schem"), tower);
        // Only listed, never loaded here: the content does not matter
        Files.write(dir.resolve("Castle/OldKeep.schematic"), new byte[]{0});
    }

    /** Moves the real pointer (the library reads hover from it) to a GUI position. */
    private static void pointAt(int guiX, int guiY) {
        Minecraft mc = Minecraft.getInstance();
        double scale = mc.getWindow().getGuiScale();
        double x = guiX * scale, y = guiY * scale;
        GLFW.glfwSetCursorPos(mc.getWindow().getWindow(), x, y);
        try {
            var move = MouseHandler.class.getDeclaredMethod("onMove", long.class, double.class, double.class);
            move.setAccessible(true);
            move.invoke(mc.mouseHandler, mc.getWindow().getWindow(), x, y);
        } catch (ReflectiveOperationException e) {
            SelfTest.log("drone-picker: couldn't move the pointer: " + e);
        }
    }

    static SelfTest.Seq scenario() {
        Path[] dir = {null};
        int[] savedScale = {0};
        DroneStationScreen[] station = {null};
        SchematicLibraryScreen[] library = {null};
        return new SelfTest.Seq("drone-picker")
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    savedScale[0] = mc.options.guiScale().get();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.options.guiScale().set(2);
                    mc.resizeDisplay();
                    dir[0] = mc.gameDirectory.toPath().resolve("eb-drone-picker-test");
                    try {
                        writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    SchematicLibrary.setExtraFolders(List.of(dir[0]));
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 0.5, STATION.getY() + 1, STATION.getZ() - 3.5, 0, 0);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && s.getBlueprint() != null;
                }, 400, "the client never got DroneHut")
                .run(() -> {
                    station[0] = new DroneStationScreen(STATION);
                    Minecraft.getInstance().setScreen(station[0]);
                })
                .waitUntil(() -> station[0].currentPictureReady(), 200, "the loaded schematic's picture never showed")
                .check("drone-picker-tab", () -> station[0].currentPictureReady()
                        ? List.of() : List.of("no picture for the loaded schematic"))
                .run(() -> {
                    if (!station[0].pressChoose()) SelfTest.fail("drone-picker-open", "Choose schematic... is missing or disabled");
                })
                .waitTicks(2)
                .check("drone-picker-library", () -> {
                    List<String> f = new ArrayList<>();
                    if (!(Minecraft.getInstance().screen instanceof SchematicLibraryScreen lib)) return List.of("library did not open");
                    library[0] = lib;
                    var names = lib.shownNames().stream().filter(n -> n.startsWith("Village/") || n.startsWith("Castle/")).toList();
                    if (!names.equals(List.of("Castle/DroneTower", "Castle/OldKeep.schematic", "Village/DroneHut")))
                        f.add("listed " + names);
                    if (!"Village/DroneHut".equals(lib.selectedName())) f.add("preselected " + lib.selectedName());
                    return f;
                })
                .run(() -> {
                    for (char c : "dronet".toCharArray()) library[0].charTyped(c, 0);
                })
                .waitTicks(2)
                .run(() -> {
                    int[] at = library[0].cardCenter(0);
                    pointAt(at[0], at[1]);
                })
                .waitUntil(() -> library[0].loadedHoverPreviews() > 0, 200, "the hover preview never rendered")
                .check("drone-picker-hover", () -> library[0].loadedHoverPreviews() > 0
                        ? List.of() : List.of("no hover preview"))
                .run(() -> {
                    int[] at = library[0].cardCenter(0);
                    library[0].mouseClicked(at[0], at[1], 0);
                    library[0].mouseClicked(at[0], at[1], 0); // double click picks
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && "DroneTower.schem".equals(s.getBlueprintName()) && s.getBlueprint() != null;
                }, 400, "the picked DroneTower never reached the station")
                .waitUntil(() -> Minecraft.getInstance().screen == station[0] && station[0].currentPictureReady(), 200,
                        "back on the station, DroneTower's picture never showed")
                .check("drone-picker-picked", () -> {
                    List<String> f = new ArrayList<>();
                    var s = clientStation();
                    if (s == null || !"DroneTower.schem".equals(s.getBlueprintName())) f.add("station has " + (s == null ? null : s.getBlueprintName()));
                    if (Minecraft.getInstance().screen != station[0]) f.add("did not return to the station screen");
                    if (library[0].loadedPreviews() != 0 || library[0].loadedHoverPreviews() != 0) f.add("library textures not released");
                    return f;
                })
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(null);
                    mc.options.guiScale().set(savedScale[0]);
                    mc.resizeDisplay();
                    SchematicLibrary.setExtraFolders(List.of());
                    if (dir[0] != null && Files.exists(dir[0])) {
                        try (Stream<Path> walk = Files.walk(dir[0])) {
                            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                        } catch (IOException e) {
                            SelfTest.log("drone-picker: couldn't delete the fixtures: " + e);
                        }
                    }
                })
                .onServerRun(p -> p.serverLevel().removeBlock(STATION, false));
    }
}
