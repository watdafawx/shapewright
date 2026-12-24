package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.drones.security.StationSessions;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TrapDoorBlock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The Drone Station's Materials tab with a schematic from a newer game: its unknown blocks head the list, one click
 * opens the block picker and the choice reaches server and client, the scrollbar can be clicked and dragged, and the
 * search box and "Show" button narrow the list. Acceleration cards go in and out through the slots beside the panel, and the footer's load button reaches
 * the station.
 * Runs only with AE2 in the run's mods.
 */
final class DroneReplaceTest {
    private static final BlockPos STATION = new BlockPos(9300, -60, 9300);
    private static final String TRAPDOOR = "minecraft:pale_oak_trapdoor";
    private static final String MOSS = "minecraft:pale_moss_block";
    private static final int KNOWN = 40;

    private DroneReplaceTest() {}

    private static DroneStationBlockEntity clientStation() {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    /** A Sponge v2 schematic: a row of many different blocks (so the list scrolls) and two unknown ones. */
    private static byte[] schematic() {
        List<String> states = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (states.size() == KNOWN) break;
            var state = block.defaultBlockState();
            if (!state.isAir() && block.asItem() != net.minecraft.world.item.Items.AIR && block.defaultDestroyTime() >= 0
                    && state.canOcclude()) states.add(BuiltInRegistries.BLOCK.getKey(block).toString());
        }
        states.add(TRAPDOOR + "[facing=west,half=top]");
        states.add(MOSS);
        CompoundTag palette = new CompoundTag();
        for (int i = 0; i < states.size(); i++) palette.putInt(states.get(i), i);
        // Three trapdoors and two moss blocks before the known ones: the trapdoor row comes first
        byte[] cells = new byte[KNOWN + 5];
        for (int i = 0; i < 5; i++) cells[i] = (byte) (KNOWN + (i < 3 ? 0 : 1));
        for (int i = 0; i < KNOWN; i++) cells[5 + i] = (byte) i;
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) cells.length);
        root.putShort("Height", (short) 1);
        root.putShort("Length", (short) 1);
        root.put("Palette", palette);
        root.putByteArray("BlockData", cells);
        try (var out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static void click(double x, double y) {
        var screen = Minecraft.getInstance().screen;
        screen.mouseClicked(x, y, 0);
        screen.mouseReleased(x, y, 0);
    }

    private static void type(String text) {
        var screen = Minecraft.getInstance().screen;
        click(left() + 40, 65); // the search box
        for (char c : text.toCharArray()) screen.charTyped(c, 0);
    }

    private static void clearSearch() {
        Minecraft.getInstance().screen.mouseClicked(left() + 40, 65, 1);
    }

    /** Clicks "Show" and lists what is wrong if the list then doesn't have {@code rows} rows. */
    private static List<String> nextShow(DroneStationScreen station, int rows) {
        click(left() + 232, 65);
        return station.shownRows().size() == rows ? List.of()
                : List.of("expected " + rows + " rows, got " + station.shownRows());
    }

    private static List<String> found(DroneStationScreen station, int rows, String part) {
        var shown = station.shownRows();
        return shown.size() == rows && shown.stream().allMatch(n -> n.toLowerCase(java.util.Locale.ROOT).contains(part))
                ? List.of() : List.of("expected " + rows + " '" + part + "' rows, got " + shown);
    }

    // The station screen's layout: a 280 wide panel, from y = 56 (search, actions, then the list) down to the footer
    private static int left() { return (Minecraft.getInstance().screen.width - 280) / 2; }
    private static int listBottom() { return 56 + Minecraft.getInstance().screen.height - 56 - 128; }

    /** Stone, air, stone over three dirt blocks: "Clear conflicts" replaces the outer two and leaves the middle. */
    static SelfTest.Seq conflictsScenario() {
        BlockPos at = STATION.east(40);
        return new SelfTest.Seq("drone-conflicts")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), at.getX() + 0.5, at.getY() + 4, at.getZ() - 4.5, 0, 30);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(at, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    for (int x = 0; x < 3; x++) level.setBlockAndUpdate(at.offset(x, 0, 3), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
                    StationSessions.grant(p, at);
                    var station = (DroneStationBlockEntity) level.getBlockEntity(at);
                    station.replaceBlueprint("Gap.schem", gap());
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var station = (DroneStationBlockEntity) p.serverLevel().getBlockEntity(at);
                    station.setPreviewOffset(new BlockPos(0, 0, 3));
                    station.requestBuild(p, ObstacleMode.CLEAR_CONFLICTS, true);
                })
                .waitUntil(() -> SelfTest.onServer(p -> p.serverLevel().getBlockEntity(at) instanceof DroneStationBlockEntity s && !s.isBuilding),
                        600, "the build never finished")
                .check("drone-conflicts", () -> SelfTest.onServer(p -> {
                    var level = p.serverLevel();
                    var got = java.util.stream.IntStream.range(0, 3).mapToObj(x -> level.getBlockState(at.offset(x, 0, 3)).getBlock()).toList();
                    var want = List.of(net.minecraft.world.level.block.Blocks.STONE, net.minecraft.world.level.block.Blocks.DIRT,
                            net.minecraft.world.level.block.Blocks.STONE);
                    return got.equals(want) ? List.of() : List.of("got " + got);
                }))
                .onServerRun(p -> p.serverLevel().removeBlock(at, false));
    }

    private static byte[] gap() {
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:air", 0);
        palette.putInt("minecraft:stone", 1);
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) 3);
        root.putShort("Height", (short) 1);
        root.putShort("Length", (short) 1);
        root.put("Palette", palette);
        root.putByteArray("BlockData", new byte[] {1, 0, 1});
        try (var out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    static SelfTest.Seq scenario() {
        int[] savedScale = {0};
        DroneStationScreen[] station = {null};
        return new SelfTest.Seq("drone-replace")
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    savedScale[0] = mc.options.guiScale().get();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.options.guiScale().set(2);
                    mc.resizeDisplay();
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
                    StationSessions.grant(p, STATION);
                    ((DroneStationBlockEntity) level.getBlockEntity(STATION)).replaceBlueprint("Pale.schem", schematic());
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && s.getBlueprint() != null;
                }, 400, "the client never got the schematic")
                .run(() -> {
                    station[0] = new DroneStationScreen(STATION);
                    Minecraft.getInstance().setScreen(station[0]);
                })
                .run(() -> click(left() + 210, 43)) // the Materials tab
                .waitUntil(() -> station[0].materialMaxScroll() > 0 && station[0].materialScroll() == 0, 200, "the list never filled")
                .waitTicks(40) // the server's bill arrives under the unknown blocks
                .check("drone-replace-list", () -> {
                    var blueprint = clientStation().getBlueprint();
                    return blueprint.unknownCount() == 5 && blueprint.blockCount() == KNOWN ? List.of()
                            : List.of("left out " + blueprint.unknownCount() + ", blocks " + blueprint.blockCount());
                })
                .run(() -> click(left() + 277, listBottom() - 6)) // the track, far below the handle
                .check("drone-replace-track-click", () -> station[0].materialScroll() > station[0].materialMaxScroll() * 0.8
                        ? List.of() : List.of("scrolled " + station[0].materialScroll() + " of " + station[0].materialMaxScroll()))
                .run(() -> {
                    double x = left() + 277, y = listBottom() - 10; // the handle is at the bottom now
                    station[0].mouseClicked(x, y, 0);
                    station[0].mouseDragged(x, y - 600, 0, 0, -600);
                    station[0].mouseReleased(x, y - 600, 0);
                })
                .check("drone-replace-drag", () -> station[0].materialScroll() == 0
                        ? List.of() : List.of("still scrolled " + station[0].materialScroll()))
                .onServerRun(p -> p.getInventory().add(new net.minecraft.world.item.ItemStack(
                        appeng.core.definitions.AEItems.SPEED_CARD.asItem(), 5)))
                .waitTicks(10)
                // The player's cards are the column's first slot below the station's four
                .run(() -> {
                    for (int i = 0; i < 5; i++) click(left() + 293, 56 + 4 * 18 + 8 + 9); // the fifth doesn't fit
                })
                .waitUntil(() -> clientStation().cardSpeed() == 16, 100, "clicking the carried cards didn't put them in")
                .waitTicks(5)
                .check("drone-cards-in", () -> {
                    var inventory = Minecraft.getInstance().player.getInventory();
                    int kept = inventory.countItem(appeng.core.definitions.AEItems.SPEED_CARD.asItem());
                    return kept == 1 ? List.of() : List.of(kept + " cards left in the inventory");
                })
                .run(() -> click(left() + 293, 56 + 9)) // the station's first slot: out again
                .waitUntil(() -> clientStation().cardSpeed() == 8, 100, "clicking an installed card didn't take it out")
                .waitTicks(2)
                .run(() -> click(left() + 240, Minecraft.getInstance().screen.height - 128 + 76)) // the load button, third row
                .waitUntil(() -> clientStation().getServerLoad() == io.github.watdafawx.shapewright.drones.construction.ServerLoad.MEDIUM,
                        100, "the load button never reached the station")
                // Holding Ctrl + Shift turns Build into the OP override (this player is creative)
                .check("drone-override-hidden", () -> station[0].overrideArmed() ? List.of("armed without the keys") : List.of())
                .run(() -> station[0].holdOverrideKeysForTest(true))
                .waitTicks(5)
                .check("drone-override-armed", () -> station[0].overrideArmed() ? List.of() : List.of("Ctrl + Shift didn't arm it"))
                .run(() -> station[0].holdOverrideKeysForTest(false))
                // Search and filter. There is no ME network, so everything is missing and nothing craftable
                .run(() -> type("granite"))
                .check("drone-search-name", () -> found(station[0], 2, "granite"))
                .run(() -> {
                    clearSearch();
                    type("#base_stone_overworld -granite");
                })
                .check("drone-search-tag", () -> station[0].shownRows().contains("Stone") && station[0].shownRows().contains("Diorite")
                        && station[0].shownRows().stream().noneMatch(n -> n.contains("Granite"))
                        ? List.of() : List.of("got " + station[0].shownRows()))
                .run(() -> {
                    clearSearch();
                    type("@create");
                })
                .check("drone-search-none", () -> station[0].shownRows().isEmpty()
                        ? List.of() : List.of("got " + station[0].shownRows()))
                .run(DroneReplaceTest::clearSearch)
                .check("drone-show-missing", () -> nextShow(station[0], KNOWN + 2))
                .check("drone-show-craftable", () -> nextShow(station[0], 0))
                .check("drone-show-no-pattern", () -> nextShow(station[0], KNOWN))
                .check("drone-show-all", () -> nextShow(station[0], KNOWN + 2))
                .run(() -> click(left() + 100, 108)) // the first row, under the search and action rows: the trapdoor
                .waitTicks(10)
                .check("drone-replace-picker", () -> Minecraft.getInstance().screen instanceof BlockPickerScreen
                        ? List.of() : List.of("no block picker, screen is " + Minecraft.getInstance().screen))
                .run(() -> {
                    var screen = Minecraft.getInstance().screen;
                    int w = Math.min(screen.width - 16, 700), h = Math.min(screen.height - 16, 460);
                    click((screen.width - w) / 2.0 + 6 + 9, (screen.height - h) / 2.0 + 42 + 9); // the first block offered
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && s.getReplacements().containsKey(TRAPDOOR) && s.getBlueprint() != null
                            && s.getBlueprint().blockCount() == KNOWN + 3;
                }, 200, "the replacement never reached the client")
                .waitTicks(40)
                .check("drone-replace-done", () -> {
                    List<String> f = new ArrayList<>();
                    var s = clientStation();
                    var state = s.getBlueprint().stateAt(0);
                    if (state == null || !(state.getBlock() instanceof TrapDoorBlock)) f.add("built " + state);
                    else if (!state.toString().contains("facing=west") || !state.toString().contains("half=top")) f.add("turned " + state);
                    if (s.getBlueprint().unknownCount() != 2) f.add("left out " + s.getBlueprint().unknownCount());
                    if (Minecraft.getInstance().screen != station[0]) f.add("did not return to the station screen");
                    return f;
                })
                // The preview in the world: the moss blocks nothing was picked for stand there as missing
                .run(() -> Minecraft.getInstance().setScreen(null))
                .onServerRun(p -> {
                    ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION)).setPreviewing(true);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 3.5, STATION.getY() + 2, STATION.getZ() - 2.5, 0, -5);
                })
                .waitTicks(60)
                .check("drone-replace-preview", () -> {
                    var model = StationGhosts.model(clientStation());
                    return model != null && model.missingCount() == 2 && model.count() == KNOWN + 3 ? List.of()
                            : List.of(model == null ? "no ghost preview" : "missing " + model.missingCount() + ", ghosts " + model.count());
                })
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.options.guiScale().set(savedScale[0]);
                    mc.resizeDisplay();
                })
                // Far away the station's chunk leaves the client, and the preview stays
                .onServerRun(p -> p.teleportTo(p.serverLevel(), STATION.getX() + 600.5, STATION.getY() + 1, STATION.getZ(), 0, 0))
                .waitUntil(() -> clientStation() == null, 200, "the station's chunk never left the client")
                .waitTicks(10)
                .check("drone-ghost-far", () -> StationGhosts.cached(STATION) ? List.of() : List.of("the preview was dropped"))
                // Broken while nobody had it loaded: the preview goes when the chunk comes back
                .onServerRun(p -> {
                    p.serverLevel().removeBlock(STATION, false);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 3.5, STATION.getY() + 2, STATION.getZ() - 2.5, 0, -5);
                })
                .waitUntil(() -> !StationGhosts.cached(STATION), 100, "a station broken while away kept its preview")
                // And broken in front of the player
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var again = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                    again.replaceBlueprint("Pale.schem", schematic());
                    again.setPreviewing(true);
                })
                .waitUntil(() -> StationGhosts.cached(STATION), 200, "the new station never previewed")
                .waitTicks(20)
                .onServerRun(p -> p.serverLevel().removeBlock(STATION, false))
                .waitUntil(() -> !StationGhosts.cached(STATION), 100, "breaking the station kept its preview")
                .check("drone-ghost-broken", List::of);
    }
}
