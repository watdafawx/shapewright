package io.github.watdafawx.shapewright;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitThemeMode;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.screen.ScrollBar;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.screen.ThemedRoomsScreen;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.render.BigGhost;
import io.github.watdafawx.shapewright.render.RoomGuides;
import io.github.watdafawx.shapewright.shape.RoomGuide;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;

/**
 * The Clockwork Factory from the Themed Rooms screen, built into a hill with the server's default block limit. The
 * server world is the judge: every block of the file stands where it belongs, the cellar is dug out, the ground around
 * it is untouched, and undo brings the hill back. {@code -Pebonly=themed-rooms}, with Create in the mods folder.
 */
final class ThemedRoomsTest {
    /** The middle of the hill, its top layer (its ground goes down to the world's bottom) and half its size. */
    private static int TOP, X, Z, RX, RZ;

    private static ThemedRooms.Room room;
    private static BlockPos corner;
    private static Map<BlockPos, BlockState> expected;
    private static Cell low;

    private static int strays;

    private ThemedRoomsTest() {}

    private static void press(String key) {
        String label = Component.translatable(key).getString();
        for (var child : mc().screen.children()) {
            if (child instanceof AbstractButton b && b.getMessage().getString().equals(label)) {
                b.onPress();
                return;
            }
        }
        throw new IllegalStateException("No button " + label);
    }

    /** The Shape Generator's own card, so the screen hands a room back the way it does for a player. */
    private static void openFromCard() {
        try {
            var method = ShapeGeneratorScreen.class.getDeclaredMethod("themedRoomsEntry");
            method.setAccessible(true);
            Object entry = method.invoke(mc().screen);
            var select = entry.getClass().getDeclaredMethod("select");
            select.setAccessible(true);
            ((Runnable) select.invoke(entry)).run();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One of the Themed Rooms screen's private whole-number layout values ({@code top}, {@code barX}, {@code listH}, ...). */
    private static int roomsInt(String method) {
        try {
            var m = ThemedRoomsScreen.class.getDeclaredMethod(method);
            m.setAccessible(true);
            return (int) m.invoke(mc().screen);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int roomsScroll() {
        try {
            var f = ThemedRoomsScreen.class.getDeclaredField("scroll");
            f.setAccessible(true);
            return (int) f.get(mc().screen);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Where the list's scrollbar handle is now: its top edge, and the x of its middle. */
    private static int handleTop() {
        int listH = roomsInt("listH");
        return ScrollBar.thumbTop(roomsInt("top"), listH, listH + roomsInt("maxScroll"), listH, roomsScroll());
    }

    private static final int[] handleWas = {0};

    /**
     * The list's scrollbar through its real mouse handlers: the fixed 15 px handle follows the mouse by the spot it was
     * picked up at, a click on the track jumps there, and the wheel still scrolls by rows.
     */
    private static void scrollbar(SelfTest.Seq seq) {
        seq.check("rooms-scrollbar-needed", () -> roomsInt("maxScroll") > 0 ? List.of() : List.of("the list does not scroll"))
                .run(() -> {
                    int x = roomsInt("barX") + 3, y = handleTop() + 7;
                    handleWas[0] = handleTop();
                    mc().screen.mouseClicked(x, y, 0);
                    mc().screen.mouseDragged(x, y + 40, 0, 0, 40);
                }).waitTicks(5)
                .check("rooms-scrollbar-drags", () -> {
                    List<String> f = new ArrayList<>();
                    if (roomsScroll() <= 0) f.add("the list did not move");
                    // The handle stays under the mouse where it was picked up, rather than jumping to centre on it
                    if (Math.abs(handleTop() - (handleWas[0] + 40)) > 1) f.add("handle at " + handleTop() + ", wanted " + (handleWas[0] + 40));
                    return f;
                })
                .run(() -> mc().screen.mouseReleased(roomsInt("barX") + 3, handleTop() + 7, 0)).waitTicks(2)
                .screenshotStep("rooms-scrolled")
                .run(() -> {
                    int x = roomsInt("barX") + 3;
                    mc().screen.mouseClicked(x, roomsInt("top") + roomsInt("listH") - 2, 0);
                    mc().screen.mouseReleased(x, roomsInt("top") + roomsInt("listH") - 2, 0);
                }).waitTicks(2)
                .check("rooms-scrollbar-track-jumps", () -> roomsScroll() == roomsInt("maxScroll") ? List.of()
                        : List.of("scroll " + roomsScroll() + " of " + roomsInt("maxScroll")))
                .run(() -> mc().screen.mouseScrolled(roomsInt("barX") - 60, roomsInt("top") + 20, 0, 1)).waitTicks(2)
                .check("rooms-wheel", () -> roomsScroll() == roomsInt("maxScroll") - 19 ? List.of()
                        : List.of("scroll " + roomsScroll() + " of " + roomsInt("maxScroll")));
    }

    private static BlockState ground(int y) {
        return (y == TOP ? Blocks.GRASS_BLOCK : y > TOP - 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
    }

    private static boolean building() {
        return SelfTest.onServer(p -> BuildQueue.isBuilding(p.getUUID()) || BuildQueue.isRestoring(p.getUUID()));
    }

    /** Looks from one point of the room to another, both in blocks from its lowest north-west corner. */
    private static void shot(SelfTest.Seq seq, String name, double x, double y, double z, double tx, double ty, double tz) {
        seq.run(() -> {
            double dx = tx - x, dy = ty - y, dz = tz - z;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            double wx = corner.getX() + x, wy = corner.getY() + y - 1.62, wz = corner.getZ() + z;
            SelfTest.onServer(p -> {
                p.teleportTo(p.serverLevel(), wx, wy, wz, yaw, pitch);
                return null;
            });
        }).waitTicks(20).waitUntil(() -> mc().levelRenderer.hasRenderedAllSections(), 600, name + ": the chunks never finished drawing")
                .waitTicks(10).screenshotStep(name);
    }

    /**
     * Equal, apart from the sides a railing, wall or girder joins, the corners of stairs, and whether a machine runs:
     * the game sets those itself.
     */
    private static boolean sameButJoined(BlockState file, BlockState now) {
        // a framed block sets these three from the block that covers it
        boolean framed = BuiltInRegistries.BLOCK.getKey(file.getBlock()).getNamespace().equals("framedblocks");
        for (var property : file.getProperties()) {
            if (framed && Set.of("solid", "glowing", "propagates_skylight").contains(property.getName())) continue;
            boolean side = Set.of("north", "east", "south", "west", "top", "bottom", "up", "shape", "distance", "active").contains(property.getName())
                    || property.getName().startsWith("connected_"); // glass that joins the panes beside it
            if (!side && !file.getValue(property).equals(now.getValue(property))) return false;
        }
        return true;
    }

    /**
     * Every big machine the file holds complete (Extreme Reactors, Mekanism) must have formed. Asked through the mods'
     * own answers by name, as neither is on the class path here.
     */
    private static List<String> machineProblems() {
        return SelfTest.onServer(p -> {
            List<String> f = new ArrayList<>();
            int formed = 0;
            for (BlockPos pos : expected.keySet()) {
                var id = BuiltInRegistries.BLOCK.getKey(expected.get(pos).getBlock());
                boolean reactors = id.getNamespace().equals("bigreactors") && id.getPath().endsWith("controller");
                boolean mekanism = Set.of("turbine_valve", "fission_reactor_port", "fusion_reactor_controller").contains(id.getPath());
                var tile = reactors || mekanism ? p.serverLevel().getBlockEntity(pos) : null;
                if (tile == null) {
                    if (reactors || mekanism) f.add(id + " has no block entity");
                    continue;
                }
                try {
                    boolean ok;
                    String why = "";
                    if (mekanism) {
                        Object data = tile.getClass().getMethod("getMultiblock").invoke(tile);
                        ok = (boolean) data.getClass().getMethod("isFormed").invoke(data);
                    } else {
                        Object machine = ((Optional<?>) tile.getClass().getMethod("getMultiblockController").invoke(tile)).orElseThrow();
                        ok = (boolean) machine.getClass().getMethod("isAssembled").invoke(machine);
                        var error = (Optional<?>) machine.getClass().getMethod("getLastError").invoke(machine);
                        if (error.isPresent()) why = ": " + ((Component) error.get().getClass().getMethod("getChatMessage").invoke(error.get())).getString();
                    }
                    if (ok) formed++;
                    else f.add(id + " at " + pos.subtract(corner).toShortString() + " did not form" + why);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    f.add(id + ": " + e);
                }
            }
            if (formed + f.size() > 0) SelfTest.log("themed-rooms: " + formed + " parts of big machines asked, all formed but " + f.size());
            return f;
        });
    }

    /** Flies over the middle of the room's big machines: they form only where the world ticks, and the mega base is wider than that. */
    private static void goToMachines() {
        SelfTest.onServer(p -> {
            long x = 0, z = 0, n = 0;
            for (var e : expected.entrySet()) {
                if (!Set.of("turbine_valve", "fission_reactor_port", "fusion_reactor_controller").contains(BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock()).getPath())) continue;
                x += e.getKey().getX();
                z += e.getKey().getZ();
                n++;
            }
            if (n > 0) p.teleportTo(p.serverLevel(), (double) x / n, TOP + 60, (double) z / n, 0, 90);
            return null;
        });
    }

    /** A Mekanism turbine needs blades, which are no blocks but held by its rotor: the player adds them, so the test does too. */
    private static void addBlades() {
        SelfTest.onServer(p -> {
            for (BlockPos pos : expected.keySet()) {
                if (!BuiltInRegistries.BLOCK.getKey(expected.get(pos).getBlock()).getPath().equals("turbine_rotor")) continue;
                var rotor = p.serverLevel().getBlockEntity(pos);
                try {
                    for (int i = 0; i < 2 && rotor != null; i++) rotor.getClass().getMethod("addBlade", boolean.class).invoke(rotor, true);
                } catch (ReflectiveOperationException e) {
                    SelfTest.log("themed-rooms: no blades: " + e);
                }
            }
            return null;
        });
    }

    /** Takes every turbine valve out and puts it back: a structure looks at itself again when one of its blocks changes. */
    private static void touchValves() {
        SelfTest.onServer(p -> {
            for (BlockPos pos : expected.keySet()) {
                BlockState valve = expected.get(pos);
                if (!BuiltInRegistries.BLOCK.getKey(valve.getBlock()).getPath().equals("turbine_valve")) continue;
                p.serverLevel().removeBlock(pos, false);
                p.serverLevel().setBlockAndUpdate(pos, valve);
            }
            return null;
        });
    }

    private static List<String> worldProblems() {
        return SelfTest.onServer(p -> {
            var level = p.serverLevel();
            List<String> f = new ArrayList<>();
            Map<String, Integer> wrong = new TreeMap<>();
            Map<String, Integer> states = new TreeMap<>();
            Map<Long, int[]> columns = new HashMap<>();
            for (var e : expected.entrySet()) {
                BlockState now = level.getBlockState(e.getKey());
                if (!now.is(e.getValue().getBlock())) {
                    wrong.merge(BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock()).getPath() + " -> "
                            + BuiltInRegistries.BLOCK.getKey(now.getBlock()).getPath(), 1, Integer::sum);
                } else if (!sameButJoined(e.getValue(), now)) {
                    states.merge(e.getValue() + " -> " + now, 1, Integer::sum);
                }
                int y = e.getKey().getY();
                int[] span = columns.computeIfAbsent(BlockPos.asLong(e.getKey().getX(), 0, e.getKey().getZ()), k -> new int[]{y, y});
                span[0] = Math.min(span[0], y);
                span[1] = Math.max(span[1], y);
            }
            if (!wrong.isEmpty()) f.add("wrong blocks: " + wrong);
            SelfTest.log("themed-rooms: " + expected.size() + " blocks checked, " + states.values().stream().mapToInt(Integer::intValue).sum() + " with another state than in the file");
            states.forEach((what, n) -> f.add(n + "x " + what));

            // Inside the building (between a column's lowest and highest block) only its own blocks are left;
            // beside it the hill is untouched
            int inside = 0, beside = 0;
            var pos = new BlockPos.MutableBlockPos();
            for (int x = X - RX; x <= X + RX; x++) for (int z = Z - RZ; z <= Z + RZ; z++) {
                int[] span = columns.get(BlockPos.asLong(x, 0, z));
                for (int y = -62; y <= corner.getY() + room.size()[1]; y++) {
                    pos.set(x, y, z);
                    if (expected.containsKey(pos)) continue;
                    BlockState now = level.getBlockState(pos);
                    if (span != null && y > span[0] && y < span[1]) {
                        if (!now.isAir()) inside++;
                    } else if (y <= TOP ? !now.is(ground(y).getBlock()) && !(now.is(Blocks.DIRT) && y == TOP) : !now.isAir()) {
                        beside++;
                        if (strays++ < 12) SelfTest.log("themed-rooms: " + now + " at " + pos.toShortString());
                    }
                }
            }
            if (inside > 0) f.add(inside + " blocks of ground are still inside the building");
            if (beside > 0) f.add(beside + " blocks changed outside the building");
            return f;
        });
    }

    private static List<String> hillProblems() {
        return SelfTest.onServer(p -> {
            var level = p.serverLevel();
            int wrong = 0;
            var pos = new BlockPos.MutableBlockPos();
            for (int x = X - RX; x <= X + RX; x++) for (int z = Z - RZ; z <= Z + RZ; z++)
                for (int y = -62; y <= corner.getY() + room.size()[1]; y++) {
                    BlockState now = level.getBlockState(pos.set(x, y, z));
                    if (y <= TOP ? !now.is(ground(y).getBlock()) && !(now.is(Blocks.DIRT) && y == TOP) : !now.isAir()) {
                        wrong++;
                        if (strays++ < 12) SelfTest.log("themed-rooms: " + now + " at " + pos.toShortString());
                    }
                }
            return wrong == 0 ? List.of() : List.of(wrong + " blocks are not as before the build");
        });
    }

    private static final String[] config = {null};
    private static final int[] scale = {0}, ticking = {3}, distance = {12};
    private static final boolean[] spawning = {true};

    /** The room to build next, and a hill for it: as deep as its cellar, far from the other ones. */
    private static void pick(int i) {
        room = ThemedRooms.all().get(i);
        X = 12000 + 400 * i;
        Z = 0;
        RX = room.size()[0] / 2 + 8;
        RZ = room.size()[2] / 2 + 10;
        TOP = -58 + room.floor();
    }

    private static void setUp(SelfTest.Seq seq) {
        seq.run(() -> {
            config[0] = ServerConfig.INSTANCE.toJson();
            ServerConfig.INSTANCE.copyFrom(new ServerConfig()); // the limits a new server has
            ServerConfig.INSTANCE.animateBuilds = false;
            scale[0] = mc().options.guiScale().get();
            mc().getWindow().setWindowed(1920, 1080);
            mc().options.guiScale().set(3);
            distance[0] = mc().options.renderDistance().get();
            mc().options.renderDistance().set(24); // the biggest builds are wider than the usual view
            mc().resizeDisplay();
            mc().getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc().getToasts().clear();
            mc().gui.getChat().clearMessages(false);
            BuildSettings.CLIENT.setReplaceMode(BuildSettings.ReplaceMode.ONLY_AIR);
            KitTheme.setMode(KitThemeMode.DARK);
        }).onServerRun(p -> {
            var rules = p.serverLevel().getGameRules();
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, p.server);
            ticking[0] = rules.getInt(GameRules.RULE_RANDOMTICKING);
            spawning[0] = rules.getBoolean(GameRules.RULE_DOMOBSPAWNING);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server); // no grass creeping over the hill's bare sides
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, p.server);
            p.serverLevel().setDayTime(5000);
        });
    }

    private static void hill(SelfTest.Seq seq) {
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
            p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
            var level = p.serverLevel();
            var pos = new BlockPos.MutableBlockPos();
            for (int x = X - RX; x <= X + RX; x++) for (int z = Z - RZ; z <= Z + RZ; z++)
                for (int y = -62; y <= TOP; y++)
                    level.setBlock(pos.set(x, y, z), ground(y), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            p.teleportTo(level, X + 0.5, TOP + 60, Z + 0.5, 0, 90);
            p.setNoGravity(true);
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
        }).waitTicks(60);
    }

    private static final String MACHINE = "create:mechanical_press";
    private static BlockPos spot;

    /** Stands in the open next to a machine's spot and looks at it. */
    private static void goToSpot() {
        RoomGuide.Entry entry = RoomGuide.of(room).entries().stream().filter(e -> MACHINE.equals(e.id())).findFirst().orElseThrow();
        for (int i = 0; i < entry.boxes(); i++) {
            int[] b = entry.box(i);
            BlockPos at = corner.offset(b[0], b[1], b[2]);
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                boolean open = true;
                for (int d = 1; d <= 3; d++) open &= !expected.containsKey(at.relative(side, d));
                if (!open) continue;
                spot = at;
                BlockPos stand = at.relative(side, 3);
                SelfTest.onServer(p -> {
                    p.teleportTo(p.serverLevel(), stand.getX() + 0.5, stand.getY() + 0.5 - p.getEyeHeight(), stand.getZ() + 0.5, side.getOpposite().toYRot(), 0);
                    return null;
                });
                return;
            }
        }
        throw new IllegalStateException("no open place beside any " + MACHINE);
    }

    private static String atSpot() {
        for (RoomGuides.Spot s : RoomGuides.near()) {
            int[] b = s.box();
            if (spot.getX() >= b[0] && spot.getX() <= b[3] && spot.getY() >= b[1] && spot.getY() <= b[4] && spot.getZ() >= b[2] && spot.getZ() <= b[5]) return s.entry().id();
        }
        return null;
    }

    private static void fillSpot(Block block) {
        SelfTest.onServer(p -> p.serverLevel().setBlock(spot, block.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
    }

    /** The machine guide in the built room: every spot it names is one of the world's markers, and a spot goes when it is filled. */
    private static void guide(SelfTest.Seq seq) {
        seq.run(() -> mc().options.hideGui = false)
                .check("guide-spots", () -> SelfTest.onServer(p -> {
                    int cells = 0, wrong = 0;
                    for (RoomGuide.Entry e : RoomGuide.of(room).entries()) for (int i = 0; i < e.boxes(); i++) {
                        int[] b = e.box(i);
                        for (BlockPos at : BlockPos.betweenClosed(corner.offset(b[0], b[1], b[2]), corner.offset(b[3], b[4], b[5]))) {
                            cells++;
                            BlockState now = p.serverLevel().getBlockState(at);
                            if (!now.is(Blocks.YELLOW_STAINED_GLASS) && !now.is(Blocks.WHITE_STAINED_GLASS) && !now.is(Blocks.ORANGE_STAINED_GLASS)) wrong++;
                        }
                    }
                    SelfTest.log("themed-rooms: " + cells + " machine spots asked in the world");
                    return wrong == 0 && cells == room.spots() ? List.of() : List.of(wrong + " of " + cells + " spots have no marker, the index says " + room.spots());
                }))
                .run(ThemedRoomsTest::goToSpot).waitTicks(40)
                .check("guide-looked", () -> {
                    List<String> f = new ArrayList<>();
                    var looked = RoomGuides.looked();
                    if (looked == null || !MACHINE.equals(looked.entry().id())) f.add("looking at " + (looked == null ? "nothing" : looked.entry().id()));
                    if (!MACHINE.equals(atSpot())) f.add("the spot is named " + atSpot());
                    if (RoomGuides.count(room) != 1) f.add(RoomGuides.count(room) + " rooms remembered");
                    return f;
                }).screenshotStep("room-guide")
                .run(() -> fillSpot(BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(MACHINE)))).waitTicks(20)
                .check("guide-filled", () -> atSpot() == null ? List.of() : List.of("the spot is still open with a machine in it"))
                .screenshotStep("room-guide-filled")
                .run(() -> fillSpot(Blocks.YELLOW_STAINED_GLASS)).waitTicks(20)
                .check("guide-open-again", () -> MACHINE.equals(atSpot()) ? List.of() : List.of("the emptied spot is named " + atSpot()))
                .run(() -> mc().options.hideGui = true);
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("themed-rooms");
        seq.run(() -> pick(IntStream.range(0, ThemedRooms.all().size()).filter(i -> ThemedRooms.all().get(i).mod().equals("create")).findFirst().orElseThrow()));
        setUp(seq);
        hill(seq);

        // ---- the screen
        seq.run(() -> {
                    mc().setScreen(new ShapeGeneratorScreen());
                    ((ShapeGeneratorScreen) mc().screen).devShowcaseGenerator("starters");
                }).waitTicks(20).run(() -> mc().getToasts().clear()).waitTicks(5).screenshotStep("rooms-card")
                .run(ThemedRoomsTest::openFromCard).waitTicks(40).run(() -> mc().getToasts().clear())
                .check("rooms-open", () -> mc().screen instanceof ThemedRoomsScreen ? List.of() : List.of("on " + mc().screen))
                .run(() -> ((ThemedRoomsScreen) mc().screen).select(ThemedRooms.all().getFirst())).waitTicks(2);
        scrollbar(seq);
        seq.run(() -> ((ThemedRoomsScreen) mc().screen).showFloor(0)).waitTicks(40).screenshotStep("rooms-level-1")
                .run(() -> ((ThemedRoomsScreen) mc().screen).showFloor(1)).waitTicks(40).screenshotStep("rooms-level-2")
                .run(() -> ((ThemedRoomsScreen) mc().screen).select(ThemedRooms.all().getLast())).waitTicks(40).screenshotStep("rooms-last")
                .check("rooms-last-in-view", () -> roomsScroll() >= roomsInt("maxScroll") - 1 ? List.of()
                        : List.of("scroll " + roomsScroll() + " of " + roomsInt("maxScroll")))
                // The warnings (a room of sixteen mods that are not installed, and a server that lets fewer blocks be built
                // than the room has) are read in full at the game's GUI scale and at the biggest the window allows,
                // with the description cut for them
                .run(() -> {
                    ServerConfig.INSTANCE.creativeMaxRoomBlocks = 300_000;
                    ((ThemedRoomsScreen) mc().screen).select(ThemedRooms.all().stream().filter(r -> r.id().equals("nexus_base")).findFirst().orElseThrow());
                }).waitTicks(20).screenshotStep("rooms-warning")
                .run(() -> { mc().options.guiScale().set(4); mc().resizeDisplay(); }).waitTicks(20).screenshotStep("rooms-warning-scale4")
                .run(() -> { mc().options.guiScale().set(3); mc().resizeDisplay(); ServerConfig.INSTANCE.creativeMaxRoomBlocks = ServerConfig.DEFAULT_ROOM_BLOCKS; })
                .waitTicks(20)
                .run(() -> ((ThemedRoomsScreen) mc().screen).select(room)).waitTicks(5)
                .run(() -> ((ThemedRoomsScreen) mc().screen).showMachine(MACHINE)).waitTicks(20).screenshotStep("rooms-machines")
                .run(() -> press("shapewright.themed_rooms.edit")).waitTicks(40)
                .check("rooms-edit", () -> mc().screen instanceof ShapeGeneratorScreen ? List.of() : List.of("on " + mc().screen))
                .run(ThemedRoomsTest::openFromCard).waitTicks(10)
                .run(() -> ((ThemedRoomsScreen) mc().screen).select(room)).waitTicks(5)
                .run(() -> press("shapewright.themed_rooms.place")).waitTicks(5)
                .check("rooms-place", () -> {
                    List<String> f = new ArrayList<>();
                    if (mc().screen != null) f.add("still on " + mc().screen);
                    if (BuildModes.CLIENT.getBuildMode() != BuildModeEnum.SHAPE) f.add("not in Shape mode");
                    if (!ShapeClientState.getActive().schematic().equals(room.schematic(true))) f.add("active: " + ShapeClientState.getActive().schematic());
                    return f;
                });

        build(seq, "rooms");
        guide(seq);
        shot(seq, "room-hall", 29.5, 22, 14, 29.5, 15, 110);
        shot(seq, "room-hall-back", 29.5, 24, 100, 29.5, 10, 10);
        undo(seq, "rooms");
        seq.check("guide-undone", () -> RoomGuides.near().isEmpty() ? List.of() : List.of(RoomGuides.near().size() + " spots are still shown after the undo"));
        tearDown(seq);
        return seq;
    }

    /**
     * Every room (or those named in {@code -Pebrooms=a,b}), one after the other: built, checked block by block, photographed
     * from outside and from the simulator's own cameras ({@code run/themed-cams.json}, written by its export), undone.
     */
    static SelfTest.Seq gallery() {
        SelfTest.Seq seq = new SelfTest.Seq("themed-gallery");
        setUp(seq);
        String only = System.getProperty("eb.selftest.rooms", "");
        JsonObject cams = new JsonObject();
        try {
            cams = JsonParser.parseString(Files.readString(mc().gameDirectory.toPath().resolve("themed-cams.json"))).getAsJsonObject();
        } catch (IOException e) {
            SelfTest.log("themed-gallery: no cameras, only pictures from outside");
        }
        List<ThemedRooms.Room> all = ThemedRooms.all();
        for (int i = 0; i < all.size(); i++) {
            int index = i;
            ThemedRooms.Room r = all.get(i);
            if (!only.isBlank() && !List.of(only.split(",")).contains(r.id())) continue;
            seq.run(() -> pick(index));
            hill(seq);
            seq.run(() -> {
                mc().setScreen(new ThemedRoomsScreen(null, (p, n) -> { }));
                ((ThemedRoomsScreen) mc().screen).select(r);
            }).waitTicks(60).screenshotStep(r.id() + "-card").run(() -> press("shapewright.themed_rooms.place"));
            build(seq, r.id());
            EnergyCoreTest.finish(seq, r.id(), () -> expected);
            int w = r.size()[0], h = r.size()[1], l = r.size()[2], up = h - r.floor();
            double far = Math.max(w, Math.max(up, l * 0.7));
            shot(seq, r.id() + "-front", w / 2.0 - far * 0.75, r.floor() + up * 0.75, -far * 0.6, w / 2.0, r.floor() + up * 0.35, l * 0.3);
            shot(seq, r.id() + "-side", w + far * 0.8, r.floor() + up, l * 0.2, w / 2.0, r.floor() + up * 0.3, l * 0.55);
            if (cams.has(r.id())) fill(seq, r.id(), cams.getAsJsonObject(r.id()).getAsJsonArray("origin"));
            if (cams.has(r.id())) {
                JsonObject c = cams.getAsJsonObject(r.id());
                JsonArray o = c.getAsJsonArray("origin");
                for (var e : c.getAsJsonObject("cams").entrySet()) {
                    JsonArray from = e.getValue().getAsJsonArray().get(0).getAsJsonArray(), to = e.getValue().getAsJsonArray().get(1).getAsJsonArray();
                    double[] v = new double[6];
                    for (int a = 0; a < 3; a++) {
                        v[a] = from.get(a).getAsDouble() - o.get(a).getAsDouble();
                        v[a + 3] = to.get(a).getAsDouble() - o.get(a).getAsDouble();
                    }
                    shot(seq, r.id() + "-" + e.getKey(), v[0], v[1], v[2], v[3], v[4], v[5]);
                }
            }
            EnergyCoreTest.takeApart(seq);
            empty(seq);
            undo(seq, r.id());
        }
        tearDown(seq);
        return seq;
    }

    /** What {@link #fill} put down, with what was there before. */
    private static final Map<BlockPos, BlockState> before = new HashMap<>();

    /**
     * Puts the room's machines in their places for the pictures, if {@code run/themed-fill.json} (written by the simulator's
     * {@code fill.js}) has any: {@code {room: [[x, y, z, id, turn], ...]}}, turn 0 looks north, 1 east, 2 south, 3 west.
     */
    private static void fill(SelfTest.Seq seq, String id, JsonArray origin) {
        Path file = mc().gameDirectory.toPath().resolve("themed-fill.json");
        if (!Files.exists(file)) return;
        seq.onServerRun(p -> {
            JsonArray list;
            try {
                list = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray(id);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            if (list == null) return;
            Set<String> unknown = new java.util.TreeSet<>();
            Direction[] turns = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
            for (var e : list) {
                JsonArray a = e.getAsJsonArray();
                var block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(a.get(3).getAsString()));
                if (block.isEmpty()) {
                    unknown.add(a.get(3).getAsString());
                    continue;
                }
                BlockPos at = corner.offset(a.get(0).getAsInt() - origin.get(0).getAsInt(), a.get(1).getAsInt() - origin.get(1).getAsInt(),
                        a.get(2).getAsInt() - origin.get(2).getAsInt());
                BlockState state = block.get().defaultBlockState();
                for (var property : state.getProperties()) {
                    if (property instanceof DirectionProperty facing && facing.getName().equals("facing")) {
                        state = state.trySetValue(facing, turns[a.get(4).getAsInt()]);
                    }
                }
                before.putIfAbsent(at, p.serverLevel().getBlockState(at));
                p.serverLevel().setBlock(at, state, Block.UPDATE_ALL);
            }
            keepLoaded(p.serverLevel(), true);
            SelfTest.log("themed-gallery: " + before.size() + " machines placed in " + id + (unknown.isEmpty() ? "" : ", not installed: " + unknown));
        }).waitTicks(40).onServerRun(p -> {
            if (ModList.get().isLoaded("extendedae")) MeNetworkProbe.link(p.serverLevel(), before.keySet());
        }).waitTicks(300).onServerRun(p -> {
            if (ModList.get().isLoaded("ae2")) MeNetworkProbe.report(p.serverLevel(), before.keySet());
            // a multiblock that formed says so in its blocks' states: how many of each kind did
            Map<String, int[]> formed = new TreeMap<>();
            for (BlockPos at : before.keySet()) {
                BlockState state = p.serverLevel().getBlockState(at);
                for (var property : state.getProperties()) {
                    if (!property.getName().equals("formed")) continue;
                    int[] n = formed.computeIfAbsent(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), k -> new int[2]);
                    n[1]++;
                    if (Boolean.TRUE.equals(state.getValue(property))) n[0]++;
                }
            }
            formed.forEach((block, n) -> SelfTest.log("themed-gallery: formed " + n[0] + " of " + n[1] + " " + block));
        });
    }

    private static void empty(SelfTest.Seq seq) {
        seq.onServerRun(p -> {
            before.forEach((at, state) -> p.serverLevel().setBlock(at, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
            keepLoaded(p.serverLevel(), false);
            before.clear();
        }).waitTicks(20);
    }

    /** The biggest rooms reach past the simulation distance, and AE2 joins nothing to a network in a chunk that does not tick. */
    private static void keepLoaded(net.minecraft.server.level.ServerLevel level, boolean on) {
        var xs = before.keySet().stream().mapToInt(at -> at.getX() >> 4).summaryStatistics();
        var zs = before.keySet().stream().mapToInt(at -> at.getZ() >> 4).summaryStatistics();
        if (before.isEmpty()) return;
        for (int x = xs.getMin(); x <= xs.getMax(); x++) for (int z = zs.getMin(); z <= zs.getMax(); z++) level.setChunkForced(x, z, on);
    }

    /** Waits for the preview of the active room, locks it, builds it and checks the world. */
    private static void build(SelfTest.Seq seq, String name) {
        seq.waitUntil(() -> BuildPipelineClient.getBigView() != null ? BuildPipelineClient.getBigView().state().model() != null
                                : room.count(true) < BigGhost.THRESHOLD, // a smaller one is there within a frame
                        1200, "the room's preview never appeared")
                .waitTicks(SelfTest.SETTLE)
                .run(BuildPipelineClient::togglePreviewLock).waitTicks(5)
                .check(name + "-locked", () -> {
                    var view = BuildPipelineClient.getBigView();
                    if (!BuildPipelineClient.previewLocked) return List.of("it did not lock");
                    int shown;
                    if (view != null) {
                        corner = view.origin().offset(view.state().model().min());
                        shown = view.state().model().count();
                    } else {
                        var blocks = BuildPipelineClient.getAnchorBlocks();
                        if (blocks == null) return List.of("it locked nothing");
                        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
                        for (BlockPos b : blocks.keySet()) {
                            min[0] = Math.min(min[0], b.getX());
                            min[1] = Math.min(min[1], b.getY());
                            min[2] = Math.min(min[2], b.getZ());
                        }
                        corner = new BlockPos(min[0], min[1], min[2]);
                        shown = blocks.size();
                    }
                    Map<Cell, BlockState> file = ShapeMaterials.of(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(room.schematic(true))
                            .withSubstitutions(ShapeClientState.getActive().substitutions()));
                    int x = Integer.MAX_VALUE, y = x, z = x;
                    for (Cell c : file.keySet()) { x = Math.min(x, c.x()); y = Math.min(y, c.y()); z = Math.min(z, c.z()); }
                    low = new Cell(x, y, z);
                    expected = new HashMap<>();
                    file.forEach((c, s) -> expected.put(corner.offset(c.x() - low.x(), c.y() - low.y(), c.z() - low.z()), s));
                    List<String> f = new ArrayList<>();
                    if (file.size() != room.count(true)) f.add("the file has " + file.size() + " blocks, the index says " + room.count(true));
                    if (file.containsValue(ShapeMaterials.missing())) f.add("a block is missing and has no stand-in");
                    if (shown != file.size()) f.add("the preview has " + shown + " blocks of " + file.size());
                    if (corner.getY() + room.floor() != TOP) f.add("the floor is at " + (corner.getY() + room.floor()) + ", the ground at " + TOP);
                    if (Math.abs(corner.getX() + room.size()[0] / 2 - X) > 1 || Math.abs(corner.getZ() + room.size()[2] / 2 - Z) > 1) f.add("not centered: " + corner);
                    return f;
                });
        seq.onServerRun(p -> p.teleportTo(p.serverLevel(), X - 55, TOP + 45, Z - RZ - 20, -35, 28)).waitTicks(80).screenshotStep(name + "-ghost");
        if (name.equals("rooms")) {
            seq.run(ThemedRoomsTest::goToSpot).waitTicks(30).check("guide-locked", () -> {
                var looked = RoomGuides.looked();
                return looked != null && !looked.built() && MACHINE.equals(looked.entry().id()) && MACHINE.equals(atSpot()) ? List.of()
                        : List.of("in the locked preview: looking at " + (looked == null ? "nothing" : looked.entry().id()) + ", the spot is named " + atSpot());
            }).screenshotStep("room-guide-locked");
        }
        seq.run(BuildPipelineClient::buildAnchor)
                .waitUntil(ThemedRoomsTest::building, 600, "the server never started building")
                .waitUntil(() -> !building(), 2400, "the build never finished")
                .run(BuildPipelineClient::clearAnchor)
                .run(() -> BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED))
                .waitTicks(SelfTest.SETTLE)
                .check(name + "-built", ThemedRoomsTest::worldProblems)
                .run(ThemedRoomsTest::goToMachines).waitTicks(60)
                .run(ThemedRoomsTest::addBlades).waitTicks(40)
                .run(() -> SelfTest.log("themed-rooms: with blades, before a block is touched: " + machineProblems()))
                .run(ThemedRoomsTest::touchValves).waitTicks(40)
                .check(name + "-machines", ThemedRoomsTest::machineProblems);

        seq.run(() -> {
            mc().options.hideGui = true;
            mc().options.fov().set(85);
        });
    }

    private static void undo(SelfTest.Seq seq, String name) {
        seq.run(() -> mc().options.hideGui = false)
                .run(() -> PacketHandler.sendToServer(new UndoPacket()))
                .waitTicks(10)
                .waitUntil(() -> !building(), 2400, "the undo never finished")
                .waitTicks(SelfTest.SETTLE)
                .check(name + "-undone", ThemedRoomsTest::hillProblems);
    }

    private static void tearDown(SelfTest.Seq seq) {
        seq.onServerRun(p -> {
                    var rules = p.serverLevel().getGameRules();
                    rules.getRule(GameRules.RULE_RANDOMTICKING).set(ticking[0], p.server);
                    rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(spawning[0], p.server);
                })
                .run(() -> {
                    ServerConfig.INSTANCE.copyFrom(ServerConfig.fromJson(config[0]));
                    ServerConfig.INSTANCE.animateBuilds = false;
                    BuildPipelineClient.clearAnchor();
                    mc().options.fov().set(70);
                    mc().options.guiScale().set(scale[0]);
                    mc().options.renderDistance().set(distance[0]);
                    mc().resizeDisplay();
                    KitTheme.setMode(KitThemeMode.AUTO);
                });
    }
}
