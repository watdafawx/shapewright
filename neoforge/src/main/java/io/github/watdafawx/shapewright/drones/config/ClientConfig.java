package io.github.watdafawx.shapewright.drones.config;

import io.github.watdafawx.shapewright.drones.Drones;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Visual settings for one player, in {@code config/shapewright-drones-client.toml}. None of these change gameplay;
 * they only decide what this client draws (drones, the floating status text, the hologram's detail).
 */
public final class ClientConfig {

    private ClientConfig() {}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue SHOW_DRONES;
    public static final ModConfigSpec.IntValue MAX_VISIBLE_DRONES;
    public static final ModConfigSpec.IntValue MAX_VISIBLE_CARGO;
    public static final ModConfigSpec.BooleanValue SHOW_STATUS_TEXT;
    public static final ModConfigSpec.IntValue STATUS_TEXT_RANGE;
    public static final ModConfigSpec.IntValue HOLOGRAM_MAX_LINES;
    public static final ModConfigSpec.BooleanValue HOLOGRAM_GPU_BUFFERS;
    public static final ModConfigSpec.BooleanValue GHOST_BLOCKS;
    public static final ModConfigSpec.DoubleValue PREVIEW_OPACITY;
    public static final ModConfigSpec.IntValue HOLOGRAM_RANGE;
    public static final ModConfigSpec.IntValue DRONE_RANGE;
    public static final ModConfigSpec.IntValue CARGO_RANGE;
    public static final ModConfigSpec.EnumValue<io.github.watdafawx.shapewright.drones.construction.ObstacleMode> OBSTACLE_MODE;
    public static final ModConfigSpec.BooleanValue DRAIN_FLUIDS;
    public static final ModConfigSpec.BooleanValue MOVE_MOBS;
    public static final ModConfigSpec.IntValue EDGE_WIDTH;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("visuals");
        SHOW_DRONES = b
            .comment("Draw the flying drones and the blocks they carry. Turn off to save frames on big builds. Default true.")
            .define("showDrones", true);
        MAX_VISIBLE_DRONES = b
            .comment("Most drones drawn per station at once; the oldest are dropped first. Default 1024.")
            .defineInRange("maxVisibleDrones", 1024, 16, 16_384);
        MAX_VISIBLE_CARGO = b
            .comment("Maximum carried block models per station. Set to 0 for drones only.")
            .defineInRange("maxVisibleCargo", 32, 0, 16_384);
        DRONE_RANGE = b
            .comment("Drones are drawn up to this many blocks from you (the server sends them to players near the station",
                "or its build). Default 256.")
            .defineInRange("droneRange", 256, 16, 1024);
        CARGO_RANGE = b
            .comment("The block a drone carries is drawn within this many blocks; further away just the drone. Drawing",
                "every carried block costs the most frames on big builds. Default 48.")
            .defineInRange("cargoRange", 48, 0, 1024);
        SHOW_STATUS_TEXT = b
            .comment("Show the floating status text in front of a Drone Station. Default true.")
            .define("showStatusText", true);
        STATUS_TEXT_RANGE = b
            .comment("Status text is drawn when you are within this many blocks of the station. Default 32.")
            .defineInRange("statusTextRange", 32, 4, 256);
        HOLOGRAM_MAX_LINES = b
            .comment("Line budget for the schematic hologram. Bigger builds than this get a simpler outline.",
                "The outline is uploaded to the GPU once, so drawing it costs almost nothing per frame; this mostly",
                "bounds video memory (~40 MB per million lines). Default 1000000.")
            .defineInRange("hologramLineBudget", 1_000_000, 10_000, 4_000_000);
        HOLOGRAM_GPU_BUFFERS = b
            .comment("Keep the hologram outline in GPU buffers. Turn off only if the outline doesn't show (some shader",
                "packs); it's then re-sent every frame and capped at 250000 lines. Default true.")
            .define("hologramGpuBuffers", true);
        GHOST_BLOCKS = b
            .comment("Show a station's schematic as Shapewright's ghost blocks (moving and turning smoothly), as an anchored",
                "shape is shown; during a build each one disappears as its block is placed. Off: the cyan outline instead.",
                "Default true.")
            .define("ghostBlocks", true);
        PREVIEW_OPACITY = b
            .comment("Opacity of the Drone Station ghost preview (0.10 = faint, 1.0 = solid). Default 1.0.")
            .defineInRange("previewOpacity", 1.0, 0.10, 1.0);
        HOLOGRAM_RANGE = b
            .comment("A station's preview is drawn up to this many blocks from you (to its nearest edge), or your render",
                "distance if that is further. Default 512.")
            .defineInRange("hologramRange", 512, 32, 4096);
        b.pop();
        b.comment("The Drone Station screen's build options, remembered between sessions.").push("build");
        OBSTACLE_MODE = b
            .comment("Blocks in the way: STOP (don't build), BUILD_AROUND, CLEAR or CLEAR_CONFLICTS. Default BUILD_AROUND.")
            .defineEnum("obstacleMode", io.github.watdafawx.shapewright.drones.construction.ObstacleMode.BUILD_AROUND);
        DRAIN_FLUIDS = b
            .comment("Drain water, lava, oil... from the build area into the ME network. Off: fluids stay. Default true.")
            .define("drainFluids", true);
        MOVE_MOBS = b
            .comment("Move animals and mobs out of the way before a block lands on them. Off: they may suffocate. Default true.")
            .define("moveMobs", true);
        EDGE_WIDTH = b
            .comment("Edges: shape the natural ground this many blocks round a cleared build into a slope; 0 leaves it sharp.",
                "Only with \"Blocks in the way: Clear everything\". Default 8.")
            .defineInRange("edgeWidth", 8, 0, 64);
        b.pop();
        SPEC = b.build();
    }

    /** Called once from the mod constructor (client configs are only ever loaded on a client). */
    public static void register() {
        ModList.get().getModContainerById(Drones.MODID)
            .ifPresent(container -> container.registerConfig(ModConfig.Type.CLIENT, SPEC, "shapewright-drones-client.toml"));
    }

    public static boolean showDrones() { return StationConfig.get(SHOW_DRONES); }
    public static int maxVisibleDrones() { return StationConfig.get(MAX_VISIBLE_DRONES); }
    public static boolean showStatusText() { return StationConfig.get(SHOW_STATUS_TEXT); }
    public static int statusTextRange() { return StationConfig.get(STATUS_TEXT_RANGE); }
    public static int hologramMaxLines() {
        int budget = StationConfig.get(HOLOGRAM_MAX_LINES);
        return hologramGpuBuffers() ? budget : Math.min(budget, 250_000);
    }
    public static boolean ghostBlocks() { return StationConfig.get(GHOST_BLOCKS); }
    public static float previewOpacity() { return (float) StationConfig.get(PREVIEW_OPACITY).doubleValue(); }
    public static int hologramRange() { return StationConfig.get(HOLOGRAM_RANGE); }
    public static int droneRange() { return StationConfig.get(DRONE_RANGE); }
    public static int maxVisibleCargo() { return StationConfig.get(MAX_VISIBLE_CARGO); }
    public static int cargoRange() { return StationConfig.get(CARGO_RANGE); }
    public static boolean hologramGpuBuffers() { return StationConfig.get(HOLOGRAM_GPU_BUFFERS); }

    /** Stores a screen choice; NeoForge writes the file on save. */
    public static <T> void remember(ModConfigSpec.ConfigValue<T> value, T choice) {
        try {
            value.set(choice);
            SPEC.save();
        } catch (RuntimeException ignored) { // config not loaded yet: just keep it for this session
        }
    }

    public static <T> T read(ModConfigSpec.ConfigValue<T> value, T fallback) {
        try {
            return value.get();
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
