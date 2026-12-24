package io.github.watdafawx.shapewright.drones.config;

import io.github.watdafawx.shapewright.drones.Drones;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Every gameplay setting a pack maker can tune, in {@code <world>/serverconfig/shapewright-drones-server.toml}
 * (created the first time the world loads; a copy in the {@code defaultconfigs} folder is used for new worlds).
 *
 * <p>It is a SERVER config, so NeoForge sends it to every client that joins: values the client also needs
 * (schematic size limits for the hologram, offset range for the wand, drone speed) always match the server.
 * Values are read live through the getters below, so most changes apply as soon as the file is saved.
 * The getters fall back to the default while the config isn't loaded yet (early start-up, main menu).
 *
 * <p>Client-side visuals live in {@link ClientConfig}.
 */
public final class StationConfig {

    private StationConfig() {}

    public static final ModConfigSpec SPEC;

    // drones
    public static final ModConfigSpec.IntValue LAUNCH_INTERVAL;
    public static final ModConfigSpec.IntValue DRONES_PER_LAUNCH;
    public static final ModConfigSpec.IntValue MAX_DRONES_IN_FLIGHT;
    public static final ModConfigSpec.DoubleValue DRONE_SPEED;
    public static final ModConfigSpec.IntValue DRONE_SYNC_RADIUS;
    public static final ModConfigSpec.DoubleValue TICK_BUDGET_MS;
    public static final ModConfigSpec.IntValue MAX_DRONES_PER_TICK;
    public static final ModConfigSpec.DoubleValue LAG_THRESHOLD_MS;
    public static final ModConfigSpec.DoubleValue LOW_LOAD_MS;
    public static final ModConfigSpec.DoubleValue MEDIUM_LOAD_MS;
    public static final ModConfigSpec.DoubleValue HIGH_LOAD_MS;
    // power
    public static final ModConfigSpec.DoubleValue IDLE_POWER;
    public static final ModConfigSpec.DoubleValue POWER_PER_DRONE;
    // crafting
    public static final ModConfigSpec.BooleanValue AUTO_CRAFT;
    public static final ModConfigSpec.IntValue MAX_CRAFT_JOBS;
    public static final ModConfigSpec.IntValue MAX_NEW_CALCULATIONS;
    public static final ModConfigSpec.IntValue MAX_CRAFT_BATCH;
    public static final ModConfigSpec.IntValue CRAFT_RETRY_TICKS;
    // building
    public static final ModConfigSpec.BooleanValue ALLOW_CLEAR_MODE;
    public static final ModConfigSpec.IntValue MAX_EDGE_WIDTH;
    public static final ModConfigSpec.BooleanValue BREAK_EFFECTS;
    public static final ModConfigSpec.BooleanValue CLEARED_BLOCKS_DROP;
    public static final ModConfigSpec.BooleanValue ALLOW_OP_OVERRIDE;
    public static final ModConfigSpec.IntValue PHYSICS_UPDATES_PER_TICK;
    public static final ModConfigSpec.IntValue SURVEY_CELLS_PER_TICK;
    public static final ModConfigSpec.IntValue SURVEY_LOOKUPS_PER_TICK;
    // schematics
    public static final ModConfigSpec.IntValue MAX_SCHEMATIC_KB;
    public static final ModConfigSpec.IntValue MAX_SCHEMATIC_SIZE;
    public static final ModConfigSpec.IntValue MAX_SCHEMATIC_VOLUME;
    public static final ModConfigSpec.IntValue MAX_SCHEMATIC_BLOCKS;
    public static final ModConfigSpec.IntValue MAX_UNPACKED_MB;
    public static final ModConfigSpec.IntValue UPLOAD_COOLDOWN_TICKS;
    // range
    public static final ModConfigSpec.IntValue MAX_OFFSET_HORIZONTAL;
    public static final ModConfigSpec.IntValue MAX_OFFSET_VERTICAL;
    public static final ModConfigSpec.IntValue MAX_INTERACT_DISTANCE;
    public static final ModConfigSpec.IntValue MAX_WAND_DISTANCE;
    // chunk loading
    public static final ModConfigSpec.BooleanValue KEEP_BUILD_AREA_LOADED;
    public static final ModConfigSpec.IntValue CHUNK_LOADS_PER_TICK;
    public static final ModConfigSpec.IntValue CHUNK_WAIT_TICKS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.comment("How the drones fly. One drone carries one block (or clears one block).").push("drones");
        LAUNCH_INTERVAL = b
            .comment("Game ticks between drone launches (20 ticks = 1 second). Lower is faster. Default 2.")
            .defineInRange("launchInterval", 2, 1, 1200);
        DRONES_PER_LAUNCH = b
            .comment("How many drones a station sends out at each launch. Raise this for faster builds. Default 2.")
            .defineInRange("dronesPerLaunch", 2, 1, 64);
        MAX_DRONES_IN_FLIGHT = b
            .comment("Most drones one station can have in the air at once. 0 means no limit. Default 0.")
            .defineInRange("maxDronesInFlight", 0, 0, 100_000);
        DRONE_SPEED = b
            .comment("Drone speed in blocks per tick. A drone needs distance / speed ticks to reach its block. Default 1.0.")
            .defineInRange("droneSpeed", 1.0, 0.05, 16.0);
        DRONE_SYNC_RADIUS = b
            .comment("Players within this many blocks of a station (plus how far the drone flies) see its drones. Only affects the visuals. Default 160.")
            .defineInRange("droneSyncRadius", 160, 16, 512);
        TICK_BUDGET_MS = b
            .comment("On top of dronesPerLaunch, a building station sends out as many more drones as fit in this many",
                "milliseconds of each server tick (a tick has 50), counting the time their blocks take to land. It backs off",
                "on its own when the server is busy (see lagThresholdMs). 0 turns this off: only dronesPerLaunch go. Default 5.0.")
            .defineInRange("tickBudgetMs", 5.0, 0.0, 40.0);
        MAX_DRONES_PER_TICK = b
            .comment("Most drones one station launches in one tick, however much time is left. Default 128.")
            .defineInRange("maxDronesPerTick", 128, 1, 4096);
        LAG_THRESHOLD_MS = b
            .comment("When the server's average tick takes this long (ms), stations send only dronesPerLaunch; from 10 ms below",
                "it they use less and less of tickBudgetMs. 50 ms is where the server falls under 20 TPS. Default 40.")
            .defineInRange("lagThresholdMs", 40.0, 10.0, 1000.0);
        LOW_LOAD_MS = b
            .comment("A station with acceleration cards may use this many milliseconds of each server tick even when the server is",
                "busy, for \"Load: Low\". Default 5.0.")
            .defineInRange("cardLoadLowMs", 5.0, 0.0, 45.0);
        MEDIUM_LOAD_MS = b
            .comment("The same for \"Load: Medium\". Default 10.0.")
            .defineInRange("cardLoadMediumMs", 10.0, 0.0, 45.0);
        HIGH_LOAD_MS = b
            .comment("The same for \"Load: High\": the server ticks slower while such a station builds. Default 20.0.")
            .defineInRange("cardLoadHighMs", 20.0, 0.0, 45.0);
        b.pop();

        b.comment("AE power use. Drawn from the ME network the station is connected to.").push("power");
        IDLE_POWER = b
            .comment("AE per tick a connected station always uses. Applies to stations placed or loaded after a change. Default 1.0.")
            .defineInRange("idlePower", 1.0, 0.0, 1000.0);
        POWER_PER_DRONE = b
            .comment("AE per tick for every drone in the air. If the network can't pay, the station waits. Default 1.0.")
            .defineInRange("powerPerDrone", 1.0, 0.0, 100_000.0);
        b.pop();

        b.comment("Auto-crafting of missing materials through the ME network's patterns.").push("crafting");
        AUTO_CRAFT = b
            .comment("Request crafting jobs for materials the build is missing. If false, the station only waits for",
                "items to show up in storage. Default true.")
            .define("autoCraft", true);
        MAX_CRAFT_JOBS = b
            .comment("Most crafting jobs (running and being planned) one station keeps at once. Default 4.")
            .defineInRange("maxCraftJobs", 4, 1, 64);
        MAX_NEW_CALCULATIONS = b
            .comment("Most new crafting jobs a station plans per pass (once a second). Default 2.")
            .defineInRange("maxNewCalculationsPerPass", 2, 1, 64);
        MAX_CRAFT_BATCH = b
            .comment("Largest amount of one item a single crafting job asks for. Default 1024.")
            .defineInRange("maxCraftBatch", 1024, 1, 1_000_000);
        CRAFT_RETRY_TICKS = b
            .comment("Ticks to wait after a crafting job couldn't be planned or started before trying again. Default 200.")
            .defineInRange("craftRetryTicks", 200, 20, 12_000);
        b.pop();

        b.comment("What builds may do and how much work they do per tick.").push("building");
        ALLOW_CLEAR_MODE = b
            .comment("Allow \"Blocks in the way: Clear everything\" and \"Clear conflicts\", which break blocks inside the build area. Default true.")
            .define("allowClearMode", true);
        MAX_EDGE_WIDTH = b
            .comment("Widest \"Edges: Slope\" a build may ask for: the natural ground this many blocks round a cleared build",
                "is cut or filled into a slope. 0 turns edge shaping off. Default 32.")
            .defineInRange("maxEdgeWidth", 32, 0, 64);
        BREAK_EFFECTS = b
            .comment("Blocks the drones break show the usual breaking particles and sound. Off saves players' frames on big",
                "clears (the drones still carry each block home). Default false.")
            .define("breakEffects", false);
        CLEARED_BLOCKS_DROP = b
            .comment("Blocks the drones clear drop their items into ME storage (also needs the doTileDrops game rule).",
                "If false, cleared blocks are deleted. Container contents always spill into storage. Default true.")
            .define("clearedBlocksDrop", true);
        ALLOW_OP_OVERRIDE = b
            .comment("Allow \"OP override\": operators and creative players build from nothing, without a network. Default true.")
            .define("allowOpOverride", true);
        PHYSICS_UPDATES_PER_TICK = b
            .comment("Blocks given their neighbour update per tick after placing (torches, sand, redstone). Default 500.")
            .defineInRange("physicsUpdatesPerTick", 500, 1, 100_000);
        SURVEY_CELLS_PER_TICK = b
            .comment("Schematic cells checked per tick while a build surveys its area. Default 65536.")
            .defineInRange("surveyCellsPerTick", 65_536, 256, 8_388_608);
        SURVEY_LOOKUPS_PER_TICK = b
            .comment("World blocks read per tick while surveying. Lower it if big builds cause a lag spike. Default 32768.")
            .defineInRange("surveyLookupsPerTick", 32_768, 256, 8_388_608);
        b.pop();

        b.comment("Limits for schematic files (.litematic, .schem, .schematic, .nbt). The hard caps are in brackets.",
            "These keys were renamed in 1.1.0.1 so the higher defaults apply to existing worlds too.").push("schematics");
        MAX_SCHEMATIC_KB = b
            .comment("Largest schematic file a player may load, in megabytes. Files are kept in <world>/data/shapewright/schematics,",
                "not in the chunk, and sent to players in pieces. Default 32 [max " + (DroneSecurity.MAX_BLUEPRINT_BYTES >> 20) + "].")
            .defineInRange("maxFileSizeMB", 32, 1, DroneSecurity.MAX_BLUEPRINT_BYTES >> 20);
        MAX_SCHEMATIC_SIZE = b
            .comment("Largest schematic size along any one axis, in blocks. Default 1024 [max " + DroneSecurity.MAX_BLUEPRINT_DIMENSION + "].")
            .defineInRange("maxSideLength", 1024, 1, DroneSecurity.MAX_BLUEPRINT_DIMENSION);
        MAX_SCHEMATIC_VOLUME = b
            .comment("Largest bounding box (x * y * z, air included). Air costs almost nothing (empty 16x16x16 sections are",
                "not stored), so this mainly bounds Clear mode, which visits every cell. Default 268435456 (1024 x 256 x 1024).")
            .defineInRange("maxVolumeCells", 1 << 28, 1, (int) DroneSecurity.MAX_BLUEPRINT_VOLUME);
        MAX_SCHEMATIC_BLOCKS = b
            .comment("Most non-air blocks in one schematic. Default 16777216 [max " + DroneSecurity.MAX_BLUEPRINT_BLOCKS + "].")
            .defineInRange("maxBlocks", 1 << 24, 1, DroneSecurity.MAX_BLUEPRINT_BLOCKS);
        MAX_UNPACKED_MB = b
            .comment("Most memory, in megabytes, a schematic's NBT may unpack to while it's read (guards against zip bombs).",
                "A .schem stores one byte or more per cell, so huge bounding boxes need more. Default 512.")
            .defineInRange("maxUnpackedMB", 512, 16, 4096);
        UPLOAD_COOLDOWN_TICKS = b
            .comment("Shortest wait between two schematic loads on one station, in ticks. Big files wait longer. Default 20.")
            .defineInRange("uploadCooldownTicks", 20, 0, 1200);
        b.pop();

        b.comment("How far things reach.").push("range");
        MAX_OFFSET_HORIZONTAL = b
            .comment("How far (blocks, per axis) the nearest edge of a schematic may be from its station sideways. Default 128.")
            .defineInRange("maxOffsetHorizontal", 128, 0, 4096);
        MAX_OFFSET_VERTICAL = b
            .comment("How far (blocks) the nearest edge of a schematic may be above or below its station. Default 64.")
            .defineInRange("maxOffsetVertical", 64, 0, 4096);
        MAX_INTERACT_DISTANCE = b
            .comment("Most blocks between a player and a station for using its screen. Default 256.")
            .defineInRange("maxInteractDistance", 256, 8, 1024);
        MAX_WAND_DISTANCE = b
            .comment("Most blocks between an Architect's Wand user and the nearest edge of the station's schematic (or station block). Default 256.")
            .defineInRange("maxWandDistance", 256, 8, 2048);
        b.pop();

        b.comment("Keeping the build area loaded while a station works.").push("chunk_loading");
        KEEP_BUILD_AREA_LOADED = b
            .comment("While a Drone Station is building, keep the chunks it's building in (and its own chunk) loaded,",
                "so the build carries on when nobody is nearby. The chunks are released when the build finishes,",
                "is cancelled or pauses. Set to false to only build in chunks that are already loaded: walking away",
                "then pauses the build until someone comes back and resumes it. Default true.")
            .define("keepBuildAreaLoaded", true);
        CHUNK_LOADS_PER_TICK = b
            .comment("Unloaded chunks a station loads per tick when a build starts. Default 4.")
            .defineInRange("chunkLoadsPerTick", 4, 1, 256);
        CHUNK_WAIT_TICKS = b
            .comment("Ticks to wait for a kept-loaded chunk before giving up and pausing the build. Default 200.")
            .defineInRange("chunkWaitTicks", 200, 20, 12_000);
        b.pop();

        SPEC = b.build();
    }

    /** Called once from the mod constructor. */
    public static void register() {
        ModList.get().getModContainerById(Drones.MODID)
            .ifPresent(container -> container.registerConfig(ModConfig.Type.SERVER, SPEC, "shapewright-drones-server.toml"));
    }

    /** The value, or its default while the config isn't loaded (start-up, main menu, before a world is joined). */
    static <T> T get(ModConfigSpec.ConfigValue<T> value) {
        try {
            return value.get();
        } catch (RuntimeException e) {
            return value.getDefault();
        }
    }

    public static int launchInterval() { return get(LAUNCH_INTERVAL); }
    public static int dronesPerLaunch() { return get(DRONES_PER_LAUNCH); }
    public static int maxDronesInFlight() { return get(MAX_DRONES_IN_FLIGHT); }
    public static double droneSpeed() { return get(DRONE_SPEED); }
    public static int droneSyncRadius() { return get(DRONE_SYNC_RADIUS); }
    public static double tickBudgetMs() { return get(TICK_BUDGET_MS); }
    public static int maxDronesPerTick() { return get(MAX_DRONES_PER_TICK); }
    public static double lagThresholdMs() { return get(LAG_THRESHOLD_MS); }
    public static double lowLoadMs() { return get(LOW_LOAD_MS); }
    public static double mediumLoadMs() { return get(MEDIUM_LOAD_MS); }
    public static double highLoadMs() { return get(HIGH_LOAD_MS); }

    public static double idlePower() { return get(IDLE_POWER); }
    public static double powerPerDrone() { return get(POWER_PER_DRONE); }

    public static boolean autoCraft() { return get(AUTO_CRAFT); }
    public static int maxCraftJobs() { return get(MAX_CRAFT_JOBS); }
    public static int maxNewCalculations() { return get(MAX_NEW_CALCULATIONS); }
    public static long maxCraftBatch() { return get(MAX_CRAFT_BATCH); }
    public static long craftRetryTicks() { return get(CRAFT_RETRY_TICKS); }

    public static boolean allowClearMode() { return get(ALLOW_CLEAR_MODE); }
    public static int maxEdgeWidth() { return get(MAX_EDGE_WIDTH); }
    public static boolean breakEffects() { return get(BREAK_EFFECTS); }
    public static boolean clearedBlocksDrop() { return get(CLEARED_BLOCKS_DROP); }
    public static boolean allowOpOverride() { return get(ALLOW_OP_OVERRIDE); }
    public static int physicsUpdatesPerTick() { return get(PHYSICS_UPDATES_PER_TICK); }
    public static int surveyCellsPerTick() { return get(SURVEY_CELLS_PER_TICK); }
    public static int surveyLookupsPerTick() { return get(SURVEY_LOOKUPS_PER_TICK); }

    /** Largest schematic file in bytes: the config value, never above the hard cap the network code is sized for. */
    public static int maxSchematicBytes() { return (int) Math.min(DroneSecurity.MAX_BLUEPRINT_BYTES, get(MAX_SCHEMATIC_KB) * 1024L * 1024L); }
    public static int maxSchematicSize() { return Math.min(DroneSecurity.MAX_BLUEPRINT_DIMENSION, get(MAX_SCHEMATIC_SIZE)); }
    public static long maxSchematicVolume() { return Math.min(DroneSecurity.MAX_BLUEPRINT_VOLUME, get(MAX_SCHEMATIC_VOLUME)); }
    public static int maxSchematicBlocks() { return Math.min(DroneSecurity.MAX_BLUEPRINT_BLOCKS, get(MAX_SCHEMATIC_BLOCKS)); }
    /** NBT accounter quota for reading one schematic. */
    public static long maxDecodedBytes() { return get(MAX_UNPACKED_MB) * 1024L * 1024L; }
    public static int uploadCooldownTicks() { return get(UPLOAD_COOLDOWN_TICKS); }

    public static int maxOffsetHorizontal() { return get(MAX_OFFSET_HORIZONTAL); }
    public static int maxOffsetVertical() { return get(MAX_OFFSET_VERTICAL); }
    public static double maxInteractDistance() { return get(MAX_INTERACT_DISTANCE); }
    public static double maxWandDistance() { return get(MAX_WAND_DISTANCE); }

    public static boolean keepBuildAreaLoaded() { return get(KEEP_BUILD_AREA_LOADED); }
    public static int chunkLoadsPerTick() { return get(CHUNK_LOADS_PER_TICK); }
    public static int chunkWaitTicks() { return get(CHUNK_WAIT_TICKS); }
}
