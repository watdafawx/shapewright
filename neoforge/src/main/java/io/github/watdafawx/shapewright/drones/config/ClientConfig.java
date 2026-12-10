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
    public static final ModConfigSpec.BooleanValue SHOW_STATUS_TEXT;
    public static final ModConfigSpec.IntValue STATUS_TEXT_RANGE;
    public static final ModConfigSpec.IntValue HOLOGRAM_MAX_LINES;
    public static final ModConfigSpec.BooleanValue HOLOGRAM_GPU_BUFFERS;
    public static final ModConfigSpec.BooleanValue GHOST_BLOCKS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("visuals");
        SHOW_DRONES = b
            .comment("Draw the flying drones and the blocks they carry. Turn off to save frames on big builds. Default true.")
            .define("showDrones", true);
        MAX_VISIBLE_DRONES = b
            .comment("Most drones drawn per station at once; the oldest are dropped first. Default 1024.")
            .defineInRange("maxVisibleDrones", 1024, 16, 16_384);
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
            .comment("Show a schematic waiting to be built as Shapewright's ghost blocks (moving and turning smoothly), as an",
                "anchored shape is shown. Off: the cyan outline instead. The outline always shows during a build. Default true.")
            .define("ghostBlocks", true);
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
    public static boolean hologramGpuBuffers() { return StationConfig.get(HOLOGRAM_GPU_BUFFERS); }
}
