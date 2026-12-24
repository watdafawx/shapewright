package io.github.watdafawx.shapewright.config;

import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.shape.ThemedRooms;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.player.Player;
import io.github.watdafawx.shapewright.utilities.ArrayBuild;
import org.jetbrains.annotations.Nullable;

/**
 * Server-authoritative configuration.
 * The {@link #INSTANCE} is populated on both client (via sync packet) and server (via storage).
 */
public class ServerConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int DEFAULT_ROOM_BLOCKS = 1_000_000;
    /** The default up to 5.19.52, which every file saved before then holds whether anyone chose it or not. */
    private static final int OLD_DEFAULT_ROOM_BLOCKS = 500_000;

    /** Shared instance — on the server it's loaded from disk, on the client it's synced via packet. */
    public static final ServerConfig INSTANCE = new ServerConfig();

    // --- Survival settings ---
    /** Most blocks one Personal Drone Array build takes in survival; 0 turns those builds off. */
    public int arrayMaxBlocks = 1_048_576;
    public int survivalReach = 32;
    public int survivalMaxBlocksPlaced = 2000;
    /** The same limit for the {@link ThemedRooms} in survival, where every block of one is still paid for. */
    public int survivalMaxRoomBlocks = DEFAULT_ROOM_BLOCKS;
    public int survivalMaxBlocksPerAxis = 64;
    public int survivalMaxMirrorSize = 256;
    public int survivalMaxArrayCount = 64;
    public int survivalMaxArrayOffset = 64;
    public boolean survivalAllowBreaking = true;
    public boolean survivalOnlyPlacedBlocks = true;
    public float survivalMaxHardness = -1f; // -1 = no limit
    public boolean survivalRequireTools = false;
    public boolean survivalUseDurability = false;

    // --- General settings ---
    /** Show each player the welcome message once for this world. */
    public boolean showWelcomeMessage = true;
    /** Show each player the build-mode usage hint once for this world. */
    public boolean showBuildModeHint = true;

    /** Blocks placed per server tick; bigger builds finish over several ticks. 0 = all at once. */
    public int blocksPerTick = 1000;
    /** Blocks grow into place before they are set. */
    public boolean animateBuilds = true;

    // --- World editor ---
    /** Whether creative players and operators may use the world editor. */
    public boolean editorEnabled = true;
    /** The most blocks one editor edit may cover, air included. */
    public int editorMaxBlocks = 2_000_000;
    /** Blocks an editor edit changes per server tick. */
    public int editorBlocksPerTick = 32_768;

    // --- Creative settings ---
    public int creativeReach = 200;
    public int creativeMaxBlocksPlaced = 50000;
    /** The same limit for the {@link ThemedRooms}, which are far bigger than what players draw themselves. */
    public int creativeMaxRoomBlocks = DEFAULT_ROOM_BLOCKS;
    public int creativeMaxBlocksPerAxis = 1000;
    public int creativeMaxMirrorSize = 256;
    public int creativeMaxArrayCount = 256;
    public int creativeMaxArrayOffset = 256;

    // --- Player-aware convenience accessors ---

    public int getReach(Player player) {
        return player.isCreative() ? creativeReach : survivalReach;
    }

    public int getMaxBlocksPlaced(Player player) {
        return player.isCreative() ? creativeMaxBlocksPlaced : survivalMaxBlocksPlaced;
    }

    /** The limit for building {@code shape} (null for anything that is not a shape). */
    public int getMaxBlocksPlaced(Player player, @Nullable ShapeParams shape) {
        int max = getMaxBlocksPlaced(player.isCreative(), shape);
        // A Drone Array build is paid for as it goes, so the survival cap on one click doesn't apply
        return shape != null && ArrayBuild.Holder.active(player) ? Math.max(max, arrayMaxBlocks) : max;
    }

    public int getMaxBlocksPlaced(boolean creative, @Nullable ShapeParams shape) {
        int max = creative ? creativeMaxBlocksPlaced : survivalMaxBlocksPlaced;
        if (!isRoom(shape)) return max;
        return Math.max(max, creative ? creativeMaxRoomBlocks : survivalMaxRoomBlocks);
    }

    public int getMaxBlocksPerAxis(Player player) {
        return player.isCreative() ? creativeMaxBlocksPerAxis : survivalMaxBlocksPerAxis;
    }

    /**
     * The longest side for {@code shape}. A shipped room is cut off at the side limit like any shape, and most are
     * wider than the survival one, so in survival they get the creative side limit (what a survival player pays
     * for in blocks is not limited by it).
     */
    public int getMaxBlocksPerAxis(Player player, @Nullable ShapeParams shape) {
        int max = getMaxBlocksPerAxis(player.isCreative(), shape);
        return shape != null && ArrayBuild.Holder.active(player) ? Math.max(max, creativeMaxBlocksPerAxis) : max;
    }

    public int getMaxBlocksPerAxis(boolean creative, @Nullable ShapeParams shape) {
        int max = creative ? creativeMaxBlocksPerAxis : survivalMaxBlocksPerAxis;
        return isRoom(shape) ? Math.max(max, creativeMaxBlocksPerAxis) : max;
    }

    /** Whether {@code shape} is one of the shipped {@link ThemedRooms}. */
    public static boolean isRoom(@Nullable ShapeParams shape) {
        return shape != null && shape.type() == ShapeType.SCHEMATIC && ThemedRooms.has(shape.schematic());
    }

    public int getMaxMirrorSize(Player player) {
        return player.isCreative() ? creativeMaxMirrorSize : survivalMaxMirrorSize;
    }

    public int getMaxArrayCount(Player player) {
        return player.isCreative() ? creativeMaxArrayCount : survivalMaxArrayCount;
    }

    public int getMaxArrayOffset(Player player) {
        return player.isCreative() ? creativeMaxArrayOffset : survivalMaxArrayOffset;
    }

    // --- Mutators (with clamping) ---

    public void clampAll() {
        arrayMaxBlocks = Math.clamp(arrayMaxBlocks, 0, (int) SchematicLibrary.MAX_BLOCKS);
        survivalReach = Math.clamp(survivalReach, 1, 1000);
        survivalMaxBlocksPlaced = Math.clamp(survivalMaxBlocksPlaced, 1, (int) SchematicLibrary.MAX_BLOCKS);
        survivalMaxRoomBlocks = Math.clamp(survivalMaxRoomBlocks, 1, (int) SchematicLibrary.MAX_BLOCKS);
        survivalMaxBlocksPerAxis = Math.clamp(survivalMaxBlocksPerAxis, 1, 1000);
        survivalMaxMirrorSize = Math.clamp(survivalMaxMirrorSize, 1, 1000);
        survivalMaxArrayCount = Math.clamp(survivalMaxArrayCount, 1, 1000);
        survivalMaxArrayOffset = Math.clamp(survivalMaxArrayOffset, 1, 1000);

        creativeReach = Math.clamp(creativeReach, 1, 1000);
        creativeMaxBlocksPlaced = Math.clamp(creativeMaxBlocksPlaced, 1, (int) SchematicLibrary.MAX_BLOCKS);
        creativeMaxRoomBlocks = Math.clamp(creativeMaxRoomBlocks, 1, (int) SchematicLibrary.MAX_BLOCKS);
        blocksPerTick = Math.clamp(blocksPerTick, 0, 100000);
        creativeMaxBlocksPerAxis = Math.clamp(creativeMaxBlocksPerAxis, 1, 1000);
        creativeMaxMirrorSize = Math.clamp(creativeMaxMirrorSize, 1, 1000);
        creativeMaxArrayCount = Math.clamp(creativeMaxArrayCount, 1, 1000);
        creativeMaxArrayOffset = Math.clamp(creativeMaxArrayOffset, 1, 1000);
        editorMaxBlocks = Math.clamp(editorMaxBlocks, 1, 4_000_000);
        editorBlocksPerTick = Math.clamp(editorBlocksPerTick, 256, 1_000_000);
    }

    public void copyFrom(ServerConfig other) {
        this.arrayMaxBlocks = other.arrayMaxBlocks;
        this.survivalReach = other.survivalReach;
        this.survivalMaxBlocksPlaced = other.survivalMaxBlocksPlaced;
        this.survivalMaxRoomBlocks = other.survivalMaxRoomBlocks;
        this.survivalMaxBlocksPerAxis = other.survivalMaxBlocksPerAxis;
        this.survivalMaxMirrorSize = other.survivalMaxMirrorSize;
        this.survivalMaxArrayCount = other.survivalMaxArrayCount;
        this.survivalMaxArrayOffset = other.survivalMaxArrayOffset;
        this.survivalAllowBreaking = other.survivalAllowBreaking;
        this.survivalOnlyPlacedBlocks = other.survivalOnlyPlacedBlocks;
        this.survivalMaxHardness = other.survivalMaxHardness;
        this.survivalRequireTools = other.survivalRequireTools;
        this.survivalUseDurability = other.survivalUseDurability;
        this.showWelcomeMessage = other.showWelcomeMessage;
        this.showBuildModeHint = other.showBuildModeHint;
        this.blocksPerTick = other.blocksPerTick;
        this.animateBuilds = other.animateBuilds;
        this.editorEnabled = other.editorEnabled;
        this.editorMaxBlocks = other.editorMaxBlocks;
        this.editorBlocksPerTick = other.editorBlocksPerTick;

        this.creativeReach = other.creativeReach;
        this.creativeMaxBlocksPlaced = other.creativeMaxBlocksPlaced;
        this.creativeMaxRoomBlocks = other.creativeMaxRoomBlocks;
        this.creativeMaxBlocksPerAxis = other.creativeMaxBlocksPerAxis;
        this.creativeMaxMirrorSize = other.creativeMaxMirrorSize;
        this.creativeMaxArrayCount = other.creativeMaxArrayCount;
        this.creativeMaxArrayOffset = other.creativeMaxArrayOffset;
    }

    public void reset() {
        copyFrom(new ServerConfig());
    }

    // --- Serialization ---

    public String toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty("survivalReach", survivalReach);
        obj.addProperty("survivalMaxBlocksPlaced", survivalMaxBlocksPlaced);
        obj.addProperty("survivalMaxRoomBlocks", survivalMaxRoomBlocks);
        obj.addProperty("survivalMaxBlocksPerAxis", survivalMaxBlocksPerAxis);
        obj.addProperty("survivalMaxMirrorSize", survivalMaxMirrorSize);
        obj.addProperty("survivalMaxArrayCount", survivalMaxArrayCount);
        obj.addProperty("survivalMaxArrayOffset", survivalMaxArrayOffset);
        obj.addProperty("survivalAllowBreaking", survivalAllowBreaking);
        obj.addProperty("survivalOnlyPlacedBlocks", survivalOnlyPlacedBlocks);
        obj.addProperty("survivalMaxHardness", survivalMaxHardness);
        obj.addProperty("survivalRequireTools", survivalRequireTools);
        obj.addProperty("survivalUseDurability", survivalUseDurability);
        obj.addProperty("showWelcomeMessage", showWelcomeMessage);
        obj.addProperty("showBuildModeHint", showBuildModeHint);
        obj.addProperty("blocksPerTick", blocksPerTick);
        obj.addProperty("animateBuilds", animateBuilds);
        obj.addProperty("editorEnabled", editorEnabled);
        obj.addProperty("arrayMaxBlocks", arrayMaxBlocks);
        obj.addProperty("editorMaxBlocks", editorMaxBlocks);
        obj.addProperty("editorBlocksPerTick", editorBlocksPerTick);

        obj.addProperty("creativeReach", creativeReach);
        obj.addProperty("creativeMaxBlocksPlaced", creativeMaxBlocksPlaced);
        obj.addProperty("creativeMaxRoomBlocks", creativeMaxRoomBlocks);
        obj.addProperty("roomLimitRaised", true); // tells a chosen 500,000 from the old default
        obj.addProperty("creativeMaxBlocksPerAxis", creativeMaxBlocksPerAxis);
        obj.addProperty("creativeMaxMirrorSize", creativeMaxMirrorSize);
        obj.addProperty("creativeMaxArrayCount", creativeMaxArrayCount);
        obj.addProperty("creativeMaxArrayOffset", creativeMaxArrayOffset);
        return GSON.toJson(obj);
    }

    public static ServerConfig fromJson(String json) {
        ServerConfig config = new ServerConfig();
        try {
            JsonObject obj = GSON.fromJson(json, JsonObject.class);
            if (obj.has("survivalReach")) config.survivalReach = obj.get("survivalReach").getAsInt();
            if (obj.has("survivalMaxBlocksPlaced")) config.survivalMaxBlocksPlaced = obj.get("survivalMaxBlocksPlaced").getAsInt();
            if (obj.has("survivalMaxRoomBlocks")) config.survivalMaxRoomBlocks = obj.get("survivalMaxRoomBlocks").getAsInt();
            if (obj.has("survivalMaxBlocksPerAxis")) config.survivalMaxBlocksPerAxis = obj.get("survivalMaxBlocksPerAxis").getAsInt();
            if (obj.has("survivalMaxMirrorSize")) config.survivalMaxMirrorSize = obj.get("survivalMaxMirrorSize").getAsInt();
            if (obj.has("survivalMaxArrayCount")) config.survivalMaxArrayCount = obj.get("survivalMaxArrayCount").getAsInt();
            if (obj.has("survivalMaxArrayOffset")) config.survivalMaxArrayOffset = obj.get("survivalMaxArrayOffset").getAsInt();
            if (obj.has("survivalAllowBreaking")) config.survivalAllowBreaking = obj.get("survivalAllowBreaking").getAsBoolean();
            if (obj.has("survivalOnlyPlacedBlocks")) config.survivalOnlyPlacedBlocks = obj.get("survivalOnlyPlacedBlocks").getAsBoolean();
            if (obj.has("survivalMaxHardness")) config.survivalMaxHardness = obj.get("survivalMaxHardness").getAsFloat();
            if (obj.has("survivalRequireTools")) config.survivalRequireTools = obj.get("survivalRequireTools").getAsBoolean();
            if (obj.has("survivalUseDurability")) config.survivalUseDurability = obj.get("survivalUseDurability").getAsBoolean();
            if (obj.has("showWelcomeMessage")) config.showWelcomeMessage = obj.get("showWelcomeMessage").getAsBoolean();
            if (obj.has("showBuildModeHint")) config.showBuildModeHint = obj.get("showBuildModeHint").getAsBoolean();
            if (obj.has("blocksPerTick")) config.blocksPerTick = obj.get("blocksPerTick").getAsInt();
            if (obj.has("animateBuilds")) config.animateBuilds = obj.get("animateBuilds").getAsBoolean();
            if (obj.has("editorEnabled")) config.editorEnabled = obj.get("editorEnabled").getAsBoolean();
            if (obj.has("arrayMaxBlocks")) config.arrayMaxBlocks = obj.get("arrayMaxBlocks").getAsInt();
            if (obj.has("editorMaxBlocks")) config.editorMaxBlocks = obj.get("editorMaxBlocks").getAsInt();
            if (obj.has("editorBlocksPerTick")) config.editorBlocksPerTick = obj.get("editorBlocksPerTick").getAsInt();

            if (obj.has("creativeReach")) config.creativeReach = obj.get("creativeReach").getAsInt();
            if (obj.has("creativeMaxBlocksPlaced")) config.creativeMaxBlocksPlaced = obj.get("creativeMaxBlocksPlaced").getAsInt();
            if (obj.has("creativeMaxRoomBlocks")) config.creativeMaxRoomBlocks = obj.get("creativeMaxRoomBlocks").getAsInt();
            if (!obj.has("roomLimitRaised") && config.creativeMaxRoomBlocks == OLD_DEFAULT_ROOM_BLOCKS) config.creativeMaxRoomBlocks = DEFAULT_ROOM_BLOCKS;
            if (obj.has("creativeMaxBlocksPerAxis")) config.creativeMaxBlocksPerAxis = obj.get("creativeMaxBlocksPerAxis").getAsInt();
            if (obj.has("creativeMaxMirrorSize")) config.creativeMaxMirrorSize = obj.get("creativeMaxMirrorSize").getAsInt();
            if (obj.has("creativeMaxArrayCount")) config.creativeMaxArrayCount = obj.get("creativeMaxArrayCount").getAsInt();
            if (obj.has("creativeMaxArrayOffset")) config.creativeMaxArrayOffset = obj.get("creativeMaxArrayOffset").getAsInt();
        } catch (Exception ignored) {}
        config.clampAll();
        return config;
    }
}
