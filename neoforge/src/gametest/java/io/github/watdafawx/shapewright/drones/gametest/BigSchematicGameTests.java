package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.drones.BlueprintParser;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Performance check with a real, huge schematic: {@code ./gradlew :neoforge:runGameTestServer -PbigSchematic=<file>}.
 * Measures parsing, the hologram outline build, and server tick time while a Drone Station surveys, clears and
 * builds it (OP override, fast drone settings), then checks the world against the schematic. Writes
 * {@code run-gametest/swtest-bigschematic.txt}. Without the property it passes at once.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class BigSchematicGameTests {

    /** Far from the other tests, which all run around the origin. */
    private static final BlockPos STATION = new BlockPos(4000, -60, 4000);

    private static final class Phase {
        final String name;
        int ticks;
        long totalNs, maxNs, over50;
        Phase(String name) { this.name = name; }
        void add(long ns) {
            ticks++;
            totalNs += ns;
            maxNs = Math.max(maxNs, ns);
            if (ns > 50_000_000L) over50++;
        }
        String line() {
            return String.format(Locale.ROOT, "%-8s ticks=%6d  avg=%6.2f ms  max=%7.2f ms  ticks>50ms=%d",
                name, ticks, ticks == 0 ? 0 : totalNs / 1e6 / ticks, maxNs / 1e6, over50);
        }
    }

    @GameTest(template = "empty8", timeoutTicks = 72_000)
    public static void bigSchematicBuild(GameTestHelper helper) throws IOException {
        String file = System.getProperty("swtest.bigSchematic");
        if (file == null || file.isBlank()) {
            helper.succeed();
            return;
        }
        Path path = Path.of(file);
        List<String> report = new ArrayList<>();
        report.add("Schematic: " + path.getFileName() + " (" + Files.size(path) + " bytes)");

        // Parse on this thread, timed, before the station does it again in the background.
        byte[] data = Files.readAllBytes(path);
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long memBefore = rt.totalMemory() - rt.freeMemory();
        long t0 = System.nanoTime();
        Blueprint bp = BlueprintParser.parse(data);
        long parseNs = System.nanoTime() - t0;
        System.gc();
        long memAfter = rt.totalMemory() - rt.freeMemory();
        report.add(String.format(Locale.ROOT, "Parse: %.0f ms, format %s, size %s, %d blocks, %d palette entries, %d/%d sections occupied, ~%d MB held",
            parseNs / 1e6, bp.format(), bp.dimensions().toShortString(), bp.blockCount(), bp.palette().length,
            bp.cells().occupiedSections(), ((bp.sizeX() + 15) / 16) * ((bp.sizeY() + 15) / 16) * ((bp.sizeZ() + 15) / 16), Math.max(0, memAfter - memBefore) >> 20));
        report.add("Unknown blocks (newer game version or missing mod): " + bp.unknownCount() + " " + bp.unknownBlocks());

        // The client's hologram outline, built the same way (background thread) and timed.
        Hologram hologram = new Hologram();
        long h0 = System.nanoTime();
        Hologram.Wireframe wire = null;
        while (wire == null && System.nanoTime() - h0 < 120_000_000_000L) {
            wire = hologram.get(bp, new BlockPos(0, 3, 0), Rotation.NONE);
            if (wire == null) Thread.onSpinWait();
        }
        report.add(wire == null ? "Hologram: not ready after 120 s"
            : String.format(Locale.ROOT, "Hologram: %.0f ms, %d lines, detail %s", (System.nanoTime() - h0) / 1e6, wire.edges().length / 6, wire.detail()));

        // Fast drones so the test ends in minutes; the defaults are much slower on purpose.
        StationConfig.DRONES_PER_LAUNCH.set(64);
        StationConfig.LAUNCH_INTERVAL.set(1);
        StationConfig.DRONE_SPEED.set(16.0);
        StationConfig.MAX_DRONES_IN_FLIGHT.set(0);
        report.add("Config: dronesPerLaunch=64 launchInterval=1 droneSpeed=16 surveyCellsPerTick=" + StationConfig.surveyCellsPerTick());

        ServerLevel level = helper.getLevel();
        ChunkPos chunk = new ChunkPos(STATION);
        level.setChunkForced(chunk.x, chunk.z, true);
        level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
        DroneStationBlockEntity station = (DroneStationBlockEntity) level.getBlockEntity(STATION);
        station.setBlueprintDataLocal(path.getFileName().toString(), data);
        station.setPreviewOffset(new BlockPos(0, 3, 0));
        BlockPos base = STATION.offset(station.getPreviewOffset());
        var builder = MeGameTests.player(helper, "bigbuilder");

        Phase wait = new Phase("LOAD"), survey = new Phase("SURVEY"), clear = new Phase("CLEAR"), build = new Phase("BUILD"), physics = new Phase("PHYSICS");
        long[] startTick = {-1};
        long[] wallStart = {0};
        boolean[] done = {false};
        var server = level.getServer();

        helper.onEachTick(() -> {
            if (done[0]) return;
            long[] times = server.getTickTimesNanos();
            long last = times[(server.getTickCount() + times.length - 1) % times.length];
            if (startTick[0] < 0) {
                wait.add(last);
                if (station.getBlueprint() != null) {
                    startTick[0] = helper.getTick();
                    wallStart[0] = System.nanoTime();
                    station.startBuildPhase(ObstacleMode.CLEAR, builder, true);
                }
                return;
            }
            switch (station.getBuildPhase()) {
                case SURVEY -> survey.add(last);
                case CLEAR -> clear.add(last);
                case BUILD -> build.add(last);
                case PHYSICS -> physics.add(last);
                default -> { }
            }
            if (helper.getTick() - startTick[0] > 5 && !station.isBuilding) {
                done[0] = true;
                finish(helper, station, bp, base, report, wallStart[0], List.of(wait, survey, clear, build, physics));
            }
        });
    }

    private static void finish(GameTestHelper helper, DroneStationBlockEntity station, Blueprint bp, BlockPos base,
                               List<String> report, long wallStart, List<Phase> phases) {
        report.add(String.format(Locale.ROOT, "Build finished in %.0f s wall time, status %s", (System.nanoTime() - wallStart) / 1e9, station.getStatus()));
        for (Phase p : phases) report.add(p.line());

        ServerLevel level = helper.getLevel();
        int expected = 0, sameBlock = 0, sameState = 0;
        List<String> misses = new ArrayList<>();
        for (int cell = bp.nextBlock(0); cell >= 0; cell = bp.nextBlock(cell + 1)) {
            BlockState want = bp.stateAt(cell);
            if (want == null) continue;
            expected++;
            BlockState got = level.getBlockState(base.offset(bp.xOf(cell), bp.yOf(cell), bp.zOf(cell)));
            if (got.is(want.getBlock())) sameBlock++;
            if (got == want) sameState++;
            else if (!got.is(want.getBlock()) && misses.size() < 20) misses.add(bp.xOf(cell) + "," + bp.yOf(cell) + "," + bp.zOf(cell) + " want " + want + " got " + got);
        }
        double blockPct = expected == 0 ? 0 : 100.0 * sameBlock / expected;
        report.add(String.format(Locale.ROOT, "World check: %d blocks expected, %d right block (%.2f%%), %d exact state", expected, sameBlock, blockPct, sameState));
        report.addAll(misses.stream().map(s -> "  miss " + s).toList());
        try {
            Files.write(Path.of("swtest-bigschematic.txt"), report);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        report.forEach(io.github.watdafawx.shapewright.drones.Drones.LOGGER::info);
        if (blockPct < 99.0) helper.fail("only " + blockPct + "% of the blocks are right, see swtest-bigschematic.txt");
        else helper.succeed();
    }
}
