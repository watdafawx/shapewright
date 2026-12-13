package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.api.event.DroneStationEvent;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A Drone Station build (OP override, so no ME network) into a box flooded with water, with one chest in the way
 * whose break a listener refuses, the way Lootr refuses to let anyone but a sneaking player break its chests.
 * The build must finish (not halt on the chest), leave the chest, and leave no water where the schematic has air.
 * Runs only with AE2 in the run's mods.
 */
final class DroneFluidsTest {

    private DroneFluidsTest() {}

    private static final BlockPos STATION = new BlockPos(9500, -60, 9500);
    private static final BlockPos OFFSET = new BlockPos(0, 1, 4);

    private static volatile DroneStationEvent.BuildFinished finished;
    private static volatile BlockPos refuseAt;
    private static boolean listening;

    private static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPos().equals(refuseAt)) event.setCanceled(true);
    }

    private static void onFinished(DroneStationEvent.BuildFinished event) {
        if (event.getStation().getBlockPos().equals(STATION)) finished = event;
    }

    private static DroneStationBlockEntity serverStation(ServerLevel level) {
        return level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    static SelfTest.Seq scenario() {
        Path[] dir = {null};
        List<BlockPos> airCells = new ArrayList<>();
        int[] water = {0};
        return new SelfTest.Seq("drone-fluids")
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    dir[0] = mc.gameDirectory.toPath().resolve("eb-drone-fluids-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    if (!listening) {
                        NeoForge.EVENT_BUS.addListener(DroneFluidsTest::onBreak);
                        NeoForge.EVENT_BUS.addListener(DroneFluidsTest::onFinished);
                        listening = true;
                    }
                    finished = null;
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 0.5, STATION.getY() + 6, STATION.getZ() - 10.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = serverStation(level);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> serverStation(p.serverLevel()).getBlueprint() != null), 200,
                        "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = serverStation(level);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    airCells.clear();
                    for (int cell = 0; cell < bp.volume(); cell++) {
                        short pal = bp.get(cell);
                        BlockPos at = placement.world(bp, cell, STATION);
                        // Flood the whole box, without updates so it stays as placed
                        level.setBlock(at, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                        if (pal < 0 || bp.palette()[pal].isAir()) airCells.add(at);
                    }
                    // A "Lootr chest" in the middle of the air: its break is refused
                    BlockPos chest = airCells.get(airCells.size() / 2);
                    level.setBlock(chest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
                    refuseAt = chest;
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    SelfTest.log("drone-fluids: " + bp.volume() + " cells flooded, " + airCells.size() + " air, chest at " + chest.toShortString());
                })
                .waitUntil(() -> finished != null, 6000, "the build never finished")
                // Water flowing round the refused chest can fill the chest itself, which the drones may not touch: it then
                // feeds its neighbours for good. Take that one source away and let what it fed drain off
                .onServerRun(p -> {
                    var chest = p.serverLevel().getBlockState(refuseAt);
                    if (chest.is(Blocks.CHEST)) {
                        SelfTest.log("drone-fluids: chest waterlogged " + chest.getValue(ChestBlock.WATERLOGGED));
                        p.serverLevel().setBlockAndUpdate(refuseAt, chest.setValue(ChestBlock.WATERLOGGED, false));
                    }
                })
                .waitTicks(60)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    water[0] = 0;
                    for (BlockPos at : airCells) {
                        if (level.getFluidState(at).isEmpty() || at.equals(refuseAt)) continue; // the kept chest may be waterlogged
                        water[0]++;
                        SelfTest.log("drone-fluids: water left at " + at.toShortString() + ": " + level.getBlockState(at));
                    }
                })
                .check("drone-fluids", () -> {
                    List<String> f = new ArrayList<>();
                    var done = finished;
                    SelfTest.log("drone-fluids: outcome " + done.getOutcome() + ", message " + done.getMessage()
                            + ", skipped by events/refusals " + done.getSkippedByEvents() + ", water left in air cells " + water[0]);
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (done.getSkippedByEvents() < 1) f.add("the refused chest was not counted as skipped");
                    if (water[0] > 0) f.add(water[0] + " air cell(s) still hold water");
                    boolean chestKept = SelfTest.onServer(p -> p.serverLevel().getBlockState(refuseAt).is(Blocks.CHEST));
                    if (!chestKept) f.add("the refused chest was broken");
                    return f;
                })
                .onServerRun(p -> {
                    refuseAt = null;
                    var level = p.serverLevel();
                    level.removeBlock(STATION, false);
                    for (BlockPos at : airCells) level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-fluids: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static final BlockPos STATION2 = new BlockPos(9600, -60, 9600);
    private static volatile DroneStationEvent.BuildFinished finished2;

    /** A sheep and an armor stand standing where the hut's walls go: both must end up alive outside the build. */
    static SelfTest.Seq entities() {
        Path[] dir = {null};
        net.minecraft.world.entity.Entity[] mobs = {null, null};
        net.minecraft.world.phys.AABB[] box = {null};
        return new SelfTest.Seq("drone-entities")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-entities-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    finished2 = null;
                    NeoForge.EVENT_BUS.addListener((DroneStationEvent.BuildFinished e) -> {
                        if (e.getStation().getBlockPos().equals(STATION2)) finished2 = e;
                    });
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION2.getX() + 0.5, STATION2.getY() + 6, STATION2.getZ() - 10.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION2, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION2);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION2)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION2);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    BlockPos origin = STATION2.offset(be.getPreviewOffset());
                    box[0] = new net.minecraft.world.phys.AABB(origin.getX(), origin.getY(), origin.getZ(),
                            origin.getX() + bp.sizeX(), origin.getY() + bp.sizeY(), origin.getZ() + bp.sizeZ());
                    // Two solid cells one above the ground layer: where walls go
                    List<BlockPos> solid = new ArrayList<>();
                    for (int cell = 0; cell < bp.volume() && solid.size() < 40; cell++) {
                        short pal = bp.get(cell);
                        if (pal < 0 || bp.yOf(cell) != 1) continue;
                        var st = bp.palette()[pal];
                        if (st.isAir() || !st.isCollisionShapeFullBlock(level, BlockPos.ZERO)) continue;
                        solid.add(placement.world(bp, cell, STATION2));
                    }
                    var sheep = net.minecraft.world.entity.EntityType.SHEEP.create(level);
                    var stand = net.minecraft.world.entity.EntityType.ARMOR_STAND.create(level);
                    BlockPos a = solid.get(0), b = solid.get(solid.size() - 1);
                    sheep.moveTo(a.getX() + 0.5, a.getY(), a.getZ() + 0.5, 0, 0);
                    sheep.setNoAi(true); // stays put until the drones arrive
                    stand.moveTo(b.getX() + 0.5, b.getY(), b.getZ() + 0.5, 0, 0);
                    level.addFreshEntity(sheep);
                    level.addFreshEntity(stand);
                    mobs[0] = sheep;
                    mobs[1] = stand;
                    SelfTest.log("drone-entities: sheep at " + a.toShortString() + ", armor stand at " + b.toShortString());
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                })
                .waitUntil(() -> finished2 != null, 6000, "the build never finished")
                .check("drone-entities", () -> SelfTest.onServer(p -> {
                    List<String> f = new ArrayList<>();
                    var done = finished2;
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    for (var e : mobs) {
                        String what = e.getType().getDescription().getString();
                        SelfTest.log("drone-entities: " + what + " at " + e.position() + ", alive " + e.isAlive()
                                + ", in a wall " + e.isInWall());
                        if (!e.isAlive()) f.add(what + " died");
                        else if (box[0].contains(e.position())) f.add(what + " is still inside the build at " + e.blockPosition().toShortString());
                        else if (e.isInWall()) f.add(what + " is stuck in a block");
                    }
                    return f;
                }))
                .onServerRun(p -> {
                    for (var e : mobs) if (e != null) e.discard();
                    p.serverLevel().removeBlock(STATION2, false);
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-entities: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static final BlockPos STATION3 = new BlockPos(9700, -60, 9700);
    private static volatile DroneStationEvent.BuildFinished finished3;

    /**
     * The station screen's other choices: Fluids "Keep" and Mobs "Leave". The flooded box keeps its water in the
     * schematic's air, and a sheep in a wall is not moved out. Also the ghost preview during the build: its blocks
     * go as the real ones land.
     */
    static SelfTest.Seq keep() {
        Path[] dir = {null};
        List<BlockPos> airCells = new ArrayList<>();
        net.minecraft.world.entity.Entity[] sheep = {null};
        BlockPos[] sheepAt = {null};
        int[] water = {0};
        int[] ghost = {0, Integer.MAX_VALUE, 0}; // most drawn, fewest drawn after the most, frames seen
        String[] hide = {null}; // "Hide Preview" across a chunk reload: null = not tried, "" = kept, else what went wrong
        return new SelfTest.Seq("drone-keep")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-keep-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    finished3 = null;
                    NeoForge.EVENT_BUS.addListener((DroneStationEvent.BuildFinished e) -> {
                        if (e.getStation().getBlockPos().equals(STATION3)) finished3 = e;
                    });
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION3.getX() + 0.5, STATION3.getY() + 8, STATION3.getZ() - 12.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION3, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION3);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION3)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION3);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    airCells.clear();
                    BlockPos wall = null;
                    for (int cell = 0; cell < bp.volume(); cell++) {
                        short pal = bp.get(cell);
                        BlockPos at = placement.world(bp, cell, STATION3);
                        level.setBlock(at, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                        if (pal < 0 || bp.palette()[pal].isAir()) airCells.add(at);
                        else if (wall == null && bp.yOf(cell) == 1 && bp.palette()[pal].isCollisionShapeFullBlock(level, BlockPos.ZERO)) wall = at;
                    }
                    var s = net.minecraft.world.entity.EntityType.SHEEP.create(level);
                    s.moveTo(wall.getX() + 0.5, wall.getY(), wall.getZ() + 0.5, 0, 0);
                    s.setNoAi(true);
                    s.setInvulnerable(true); // so "not moved" can be told from "died in the wall"
                    level.addFreshEntity(s);
                    sheep[0] = s;
                    sheepAt[0] = wall;
                    be.setBuildOptions(false, false, 0);
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    SelfTest.log("drone-keep: " + airCells.size() + " air cells flooded, sheep at " + wall.toShortString());
                })
                .waitUntil(() -> {
                    // The ghost preview, drawn every frame from the client's station
                    var mc = Minecraft.getInstance();
                    if (mc.level != null && mc.level.getBlockEntity(STATION3) instanceof DroneStationBlockEntity cs && cs.isBuilding) {
                        if (hide[0] == null) {
                            // Walking away unloads the chunk; coming back makes a new client block entity from the
                            // station's sync tag. "Hide Preview" must survive that.
                            cs.setClientHideHologram(true);
                            var regs = mc.level.registryAccess();
                            var reloaded = new DroneStationBlockEntity(STATION3, cs.getBlockState());
                            reloaded.setLevel(mc.level);
                            reloaded.handleUpdateTag(cs.getUpdateTag(regs), regs);
                            hide[0] = !cs.isClientHideHologram() ? "hiding didn't take"
                                    : !reloaded.isClientHideHologram() ? "a reloaded station showed the preview again" : "";
                            cs.setClientHideHologram(false);
                            if (hide[0].isEmpty() && reloaded.isClientHideHologram()) hide[0] = "Show Preview didn't take";
                        }
                        var preview = io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts.preview(cs);
                        int[] stats = preview == null ? null : preview.stats();
                        if (stats != null) {
                            ghost[2]++;
                            if (stats[0] > ghost[0]) ghost[0] = stats[0];
                            else if (ghost[0] > 0) ghost[1] = Math.min(ghost[1], stats[0]);
                        }
                    }
                    return finished3 != null;
                }, 6000, "the build never finished")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    water[0] = 0;
                    for (BlockPos at : airCells) if (!level.getFluidState(at).isEmpty()) water[0]++;
                })
                .check("drone-keep", () -> SelfTest.onServer(p -> {
                    List<String> f = new ArrayList<>();
                    var done = finished3;
                    SelfTest.log("drone-keep: outcome " + done.getOutcome() + ", water kept in " + water[0] + "/" + airCells.size()
                            + " air cells, sheep at " + sheep[0].position() + ", ghost blocks drawn: most " + ghost[0]
                            + ", fewest after " + ghost[1] + " over " + ghost[2] + " frames");
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (water[0] < airCells.size() / 2) f.add("only " + water[0] + "/" + airCells.size() + " air cells kept their water");
                    if (sheep[0].blockPosition().distManhattan(sheepAt[0]) > 1) f.add("the sheep was moved to " + sheep[0].blockPosition().toShortString());
                    if (hide[0] == null) f.add("Hide Preview was never tried");
                    else if (!hide[0].isEmpty()) f.add("Hide Preview: " + hide[0]);
                    if (ghost[2] == 0 || ghost[0] == 0) f.add("no ghost preview was drawn during the build");
                    else if (ghost[1] > ghost[0] / 2) f.add("the ghost blocks didn't go as the build went up (" + ghost[0] + " -> " + ghost[1] + ")");
                    return f;
                }))
                .onServerRun(p -> {
                    if (sheep[0] != null) sheep[0].discard();
                    var level = p.serverLevel();
                    level.removeBlock(STATION3, false);
                    for (BlockPos at : airCells) level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-keep: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static final BlockPos STATION6 = new BlockPos(10000, -60, 10000);
    private static volatile DroneStationEvent.BuildFinished finished6;

    /**
     * Build speed: a 32x16x32 cube (16384 blocks, op override) while a pretend time wand ticks the station 10 times per
     * game tick. The adaptive launcher should build hundreds of blocks a second and keep the server's tick in budget.
     */
    static SelfTest.Seq speed() {
        Path[] dir = {null};
        long[] t = {0, 0}; // game time at start, at finish
        double[] mspt = {0, 0, 0}; // sum, samples, worst
        return new SelfTest.Seq("drone-speed")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-speed-test");
                    var cube = new java.util.HashMap<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell, net.minecraft.world.level.block.state.BlockState>();
                    var palette = List.of(Blocks.STONE, Blocks.OAK_PLANKS, Blocks.COBBLESTONE, Blocks.GLASS, Blocks.BRICKS);
                    for (int x = 0; x < 32; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 32; z++) {
                        cube.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(x, y, z), palette.get((x + y * 3 + z * 7) % palette.size()).defaultBlockState());
                    }
                    try {
                        Files.createDirectories(dir[0]);
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir[0].resolve("Cube.schem"), cube);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    finished6 = null;
                    NeoForge.EVENT_BUS.addListener((DroneStationEvent.BuildFinished e) -> {
                        if (e.getStation().getBlockPos().equals(STATION6)) finished6 = e;
                    });
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION6.getX() + 0.5, STATION6.getY() + 20, STATION6.getZ() - 20.5, 0, 30);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION6, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION6);
                    try {
                        be.replaceBlueprint("Cube.schem", Files.readAllBytes(dir[0].resolve("Cube.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(new BlockPos(-16, 4, 4));
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION6)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var be = (DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION6);
                    be.setBuildOptions(false, false, 0);
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    t[0] = p.serverLevel().getGameTime();
                })
                .waitUntil(() -> SelfTest.onServer(p -> {
                    if (finished6 != null) {
                        if (t[1] == 0) t[1] = p.serverLevel().getGameTime();
                        return true;
                    }
                    double ms = p.getServer().getAverageTickTimeNanos() / 1_000_000.0;
                    mspt[0] += ms;
                    mspt[1]++;
                    mspt[2] = Math.max(mspt[2], ms);
                    // A time wand: the station ticks 9 more times this game tick
                    if (p.serverLevel().getBlockEntity(STATION6) instanceof DroneStationBlockEntity be) {
                        for (int i = 0; i < 9; i++) be.tick();
                    }
                    return false;
                }), 12000, "the build never finished")
                .check("drone-speed", () -> SelfTest.onServer(p -> {
                    List<String> f = new ArrayList<>();
                    var done = finished6;
                    long ticks = Math.max(1, t[1] - t[0]);
                    double perSecond = 16384 * 20.0 / ticks;
                    double mean = mspt[1] == 0 ? 0 : mspt[0] / mspt[1];
                    SelfTest.log(String.format(java.util.Locale.ROOT,
                            "drone-speed: %s, 16384 blocks in %d ticks = %.0f blocks/s; server tick average %.1f ms, worst %.1f ms",
                            done.getOutcome(), ticks, perSecond, mean, mspt[2]));
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (perSecond < 200) f.add(String.format(java.util.Locale.ROOT, "only %.0f blocks/s", perSecond));
                    if (mspt[2] > 50) f.add(String.format(java.util.Locale.ROOT, "the server tick reached %.1f ms", mspt[2]));
                    return f;
                }))
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.removeBlock(STATION6, false);
                    BlockPos from = STATION6.offset(-16, 4, 4);
                    for (BlockPos at : BlockPos.betweenClosed(from, from.offset(31, 15, 31))) level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-speed: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static final BlockPos STATION7 = new BlockPos(10100, -60, 10100);

    /**
     * "Edges" on a schematic whose floor stands a few layers up (air below it, as many schematics are saved): the slope
     * meets the land at the floor, instead of digging down to the bottom of the box and leaving a trench.
     */
    static SelfTest.Seq edgesRaised() {
        Path[] dir = {null};
        int[] r = {Integer.MAX_VALUE, Integer.MIN_VALUE, 0, 0}; // lowest cut, highest fill at d=1, cuts, fills
        final int moundTop = -45, floorY = -57; // offset y 1 from the station at -60: layers 0, 1 air, the floor at layer 2
        return new SelfTest.Seq("drone-edges-raised")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-edges-raised-test");
                    var cells = new java.util.HashMap<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell, net.minecraft.world.level.block.state.BlockState>();
                    for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
                        cells.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(x, 2, z), Blocks.STONE.defaultBlockState());
                    }
                    cells.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(4, 3, 4), Blocks.LANTERN.defaultBlockState());
                    cells.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(8, 0, 4), Blocks.COBBLESTONE.defaultBlockState()); // a "cellar" under the edge, on the mound side
                    try {
                        Files.createDirectories(dir[0]);
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir[0].resolve("Raised.schem"), cells);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION7.getX() + 0.5, STATION7.getY() + 14, STATION7.getZ() - 14.5, 0, 35);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION7, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION7);
                    try {
                        be.replaceBlueprint("Raised.schem", Files.readAllBytes(dir[0].resolve("Raised.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION7)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION7);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    int maxX = Integer.MIN_VALUE, minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
                    for (int lx : new int[]{0, bp.sizeX() - 1}) for (int lz : new int[]{0, bp.sizeZ() - 1}) {
                        int x = STATION7.getX() + placement.relX(lx, lz), z = STATION7.getZ() + placement.relZ(lx, lz);
                        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                        minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
                    }
                    // A mound east of the build up to moundTop; flat ground (-61) on the west
                    for (int x = maxX + 1; x <= maxX + 12; x++) for (int z = minZ - 2; z <= maxZ + 2; z++) {
                        for (int y = -61; y <= moundTop; y++) level.setBlock(new BlockPos(x, y, z), (y == moundTop ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    var plan = io.github.watdafawx.shapewright.drones.construction.EdgeBlend.plan(level, bp, placement, STATION7, 8);
                    for (long c : plan.cuts()) r[0] = Math.min(r[0], BlockPos.getY(c));
                    for (long c : plan.fills()) if (BlockPos.getX(c) == minX - 1) r[1] = Math.max(r[1], BlockPos.getY(c));
                    r[2] = plan.cuts().length;
                    r[3] = plan.fills().length;
                    for (int x = maxX + 1; x <= maxX + 12; x++) for (int z = minZ - 2; z <= maxZ + 2; z++) {
                        for (int y = -61; y <= moundTop; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    level.removeBlock(STATION7, false);
                })
                .check("drone-edges-raised", () -> {
                    List<String> f = new ArrayList<>();
                    SelfTest.log("drone-edges-raised: " + r[2] + " cuts, lowest at y " + r[0] + "; " + r[3] + " fills, top at d=1 " + r[1] + " (floor " + floorY + ")");
                    if (r[2] == 0) f.add("the mound wasn't cut at all");
                    else if (r[0] <= floorY) f.add("the slope digs down to " + r[0] + ", at or below the floor (" + floorY + ")");
                    if (r[3] == 0 || r[1] < floorY - 1) f.add("the fill next to the build stops at " + r[1] + ", short of the floor (" + floorY + ")");
                    return f;
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-edges-raised: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static final BlockPos STATION4 = new BlockPos(9800, -60, 9800);
    private static volatile DroneStationEvent.BuildFinished finished4;

    /**
     * "Edges: Slope 8": a tall mound of earth beside the build (with a chest standing on it) is cut into a slope down
     * to the build, the chest keeps the ground under it, the mound beyond 8 blocks is untouched, and the low ground on
     * the other side is filled up towards the hut's floor.
     */
    static SelfTest.Seq edges() {
        Path[] dir = {null};
        int[] box = new int[4]; // minX, maxX, minZ, maxZ
        BlockPos[] chest = {null};
        int[] result = new int[5]; // mound blocks before, after, top at d=1, top at d=10, fill top at d=1
        final int moundTop = -45, width = 8;
        return new SelfTest.Seq("drone-edges")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-edges-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    finished4 = null;
                    NeoForge.EVENT_BUS.addListener((DroneStationEvent.BuildFinished e) -> {
                        if (e.getStation().getBlockPos().equals(STATION4)) finished4 = e;
                    });
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION4.getX() + 0.5, STATION4.getY() + 14, STATION4.getZ() - 14.5, 0, 35);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION4, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION4);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION4)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION4);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    box[0] = Integer.MAX_VALUE; box[1] = Integer.MIN_VALUE; box[2] = Integer.MAX_VALUE; box[3] = Integer.MIN_VALUE;
                    for (int lx : new int[]{0, bp.sizeX() - 1}) for (int lz : new int[]{0, bp.sizeZ() - 1}) {
                        int x = STATION4.getX() + placement.relX(lx, lz), z = STATION4.getZ() + placement.relZ(lx, lz);
                        box[0] = Math.min(box[0], x); box[1] = Math.max(box[1], x);
                        box[2] = Math.min(box[2], z); box[3] = Math.max(box[3], z);
                    }
                    // The mound: east of the build, 12 blocks deep, up to moundTop, grass on top
                    int count = 0;
                    for (int x = box[1] + 1; x <= box[1] + 12; x++) {
                        for (int z = box[2] - 2; z <= box[3] + 2; z++) {
                            for (int y = -61; y <= moundTop; y++) {
                                level.setBlock(new BlockPos(x, y, z), (y == moundTop ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), Block.UPDATE_CLIENTS);
                                count++;
                            }
                        }
                    }
                    result[0] = count;
                    chest[0] = new BlockPos(box[1] + 4, moundTop + 1, (box[2] + box[3]) / 2);
                    level.setBlock(chest[0], Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
                    be.setBuildOptions(true, true, width);
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    SelfTest.log("drone-edges: box x " + box[0] + ".." + box[1] + " z " + box[2] + ".." + box[3] + ", mound of " + count
                            + " blocks, chest at " + chest[0].toShortString());
                })
                .waitUntil(() -> finished4 != null, 12000, "the build never finished")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    int count = 0;
                    for (int x = box[1] + 1; x <= box[1] + 12; x++) {
                        for (int z = box[2] - 2; z <= box[3] + 2; z++) {
                            for (int y = -61; y <= moundTop; y++) {
                                if (!level.getBlockState(new BlockPos(x, y, z)).isAir()) count++;
                            }
                        }
                    }
                    result[1] = count;
                    int midZ = (box[2] + box[3]) / 2 + 3; // off the chest's column
                    result[2] = top(level, box[1] + 1, midZ);
                    result[3] = top(level, box[1] + 10, midZ);
                    result[4] = top(level, box[0] - 1, midZ);
                })
                .check("drone-edges", () -> SelfTest.onServer(p -> {
                    List<String> f = new ArrayList<>();
                    var level = p.serverLevel();
                    var done = finished4;
                    SelfTest.log("drone-edges: outcome " + done.getOutcome() + ", mound " + result[0] + " -> " + result[1] + " blocks, top at d=1 "
                            + result[2] + ", at d=10 " + result[3] + ", west side top at d=1 " + result[4] + " (flat ground -61)");
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (result[1] > result[0] - 50) f.add("the mound was hardly cut (" + result[0] + " -> " + result[1] + ")");
                    if (result[2] >= moundTop - 2) f.add("next to the build the mound still stands at " + result[2]);
                    if (result[3] != moundTop) f.add("beyond the slope the mound changed: top " + result[3]);
                    if (result[2] > result[3]) f.add("the slope rises the wrong way");
                    if (!level.getBlockState(chest[0]).is(Blocks.CHEST)) f.add("the chest on the mound was removed");
                    else if (level.getBlockState(chest[0].below()).isAir()) f.add("the ground under the chest was cut away");
                    if (result[4] <= -61) f.add("the low ground west of the build wasn't filled");
                    return f;
                }))
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.removeBlock(STATION4, false);
                    for (int x = box[0] - width - 2; x <= box[1] + 14; x++) {
                        for (int z = box[2] - width - 2; z <= box[3] + width + 2; z++) {
                            for (int y = -60; y <= moundTop + 2; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                        }
                    }
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-edges: couldn't delete the fixtures: " + e);
                    }
                });
    }

    private static int top(ServerLevel level, int x, int z) {
        return level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
    }

    private static final BlockPos STATION5 = new BlockPos(9900, -60, 9900);
    private static volatile DroneStationEvent.BuildFinished finished5;

    /**
     * Fluids that turn up while clearing: the box is solid stone hiding a pocket of water sources, some waterlogged
     * stairs (their water stays behind when they're broken), and a layer of water pressing on one side from outside.
     * When the build is done, no cell where the schematic has air may hold any fluid.
     */
    static SelfTest.Seq leaks() {
        Path[] dir = {null};
        List<BlockPos> airCells = new ArrayList<>();
        int[] wet = {0};
        return new SelfTest.Seq("drone-leaks")
                .run(() -> {
                    dir[0] = Minecraft.getInstance().gameDirectory.toPath().resolve("eb-drone-leaks-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    finished5 = null;
                    NeoForge.EVENT_BUS.addListener((DroneStationEvent.BuildFinished e) -> {
                        if (e.getStation().getBlockPos().equals(STATION5)) finished5 = e;
                    });
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION5.getX() + 0.5, STATION5.getY() + 8, STATION5.getZ() - 12.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION5, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION5);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> ((DroneStationBlockEntity) p.serverLevel().getBlockEntity(STATION5)).getBlueprint() != null),
                        200, "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION5);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    airCells.clear();
                    int maxX = Integer.MIN_VALUE;
                    for (int cell = 0; cell < bp.volume(); cell++) {
                        short pal = bp.get(cell);
                        BlockPos at = placement.world(bp, cell, STATION5);
                        maxX = Math.max(maxX, at.getX());
                        level.setBlock(at, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        if (pal < 0 || bp.palette()[pal].isAir()) airCells.add(at);
                    }
                    // A pocket of sources and some waterlogged stairs in the air part of the schematic
                    int pocket = 0, stairs = 0;
                    for (int i = 0; i < airCells.size(); i++) {
                        BlockPos at = airCells.get(i);
                        if (i % 3 == 0 && pocket < 8) {
                            level.setBlock(at, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                            pocket++;
                        } else if (i % 3 == 1 && stairs < 4) {
                            level.setBlock(at, Blocks.OAK_STAIRS.defaultBlockState()
                                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true), Block.UPDATE_CLIENTS);
                            stairs++;
                        }
                    }
                    // Water pressing on the east side, held in by stone
                    int y0 = STATION5.getY() + OFFSET.getY();
                    for (BlockPos at : airCells) {
                        if (at.getX() != maxX) continue;
                        level.setBlock(at.east(), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(at.east(2), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    be.setBuildOptions(true, true, 0);
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    SelfTest.log("drone-leaks: " + airCells.size() + " air cells, " + pocket + " hidden sources, " + stairs
                            + " waterlogged stairs, east wall water at x " + (maxX + 1) + " from y " + y0);
                })
                .waitUntil(() -> finished5 != null, 6000, "the build never finished")
                .waitTicks(40) // let anything that was going to flow, flow
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    wet[0] = 0;
                    for (BlockPos at : airCells) {
                        if (level.getFluidState(at).isEmpty()) continue;
                        wet[0]++;
                        SelfTest.log("drone-leaks: fluid left at " + at.toShortString() + ": " + level.getBlockState(at));
                    }
                })
                .check("drone-leaks", () -> {
                    List<String> f = new ArrayList<>();
                    var done = finished5;
                    SelfTest.log("drone-leaks: outcome " + done.getOutcome() + ", air cells holding fluid " + wet[0]);
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (wet[0] > 0) f.add(wet[0] + " air cell(s) hold fluid after the build");
                    return f;
                })
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.removeBlock(STATION5, false);
                    for (BlockPos at : airCells) {
                        level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(at.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(at.east(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-leaks: couldn't delete the fixtures: " + e);
                    }
                });
    }
}
