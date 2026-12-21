package io.github.watdafawx.shapewright.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import io.github.watdafawx.shapewright.Constants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Client-only configuration saved locally (not synced to the server).
 * Access from anywhere via {@link #INSTANCE}.
 */
public class ClientConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Global singleton — always available on the client. */
    public static final ClientConfig INSTANCE = new ClientConfig();

    // --- Defaults ---
    public static final float DEFAULT_PREVIEW_BLOCK_SIZE = 1.0f;
    public static final float DEFAULT_PREVIEW_BLOCK_TRANSPARENCY = 1.0f;
    public static final boolean DEFAULT_PROTECT_TILE_ENTITIES = true;
    public static final int DEFAULT_MAX_BLOCK_PREVIEWS = 30_000;

    /** Written to the file, so settings saved before the solid preview can be told apart. */
    private static final int PREVIEW_STYLE = 2;

    // --- Bounds ---
    public static final float MIN_PREVIEW_BLOCK_SIZE = 0.10f;
    public static final float MAX_PREVIEW_BLOCK_SIZE = 1.0f;
    public static final float MIN_PREVIEW_BLOCK_TRANSPARENCY = 0.0f;
    public static final float MAX_PREVIEW_BLOCK_TRANSPARENCY = 1.0f;
    public static final int MIN_MAX_BLOCK_PREVIEWS = 50;
    public static final int MAX_MAX_BLOCK_PREVIEWS = 100_000;

    // --- Settings ---
    private float previewBlockSize = DEFAULT_PREVIEW_BLOCK_SIZE;
    private float previewBlockTransparency = DEFAULT_PREVIEW_BLOCK_TRANSPARENCY;
    private boolean protectTileEntities = DEFAULT_PROTECT_TILE_ENTITIES;
    private int maxBlockPreviews = DEFAULT_MAX_BLOCK_PREVIEWS;
    private boolean showGizmo = true;
    /** Boxes and names on the empty machine spots of themed rooms. */
    private boolean showRoomGuide = true;
    /** Which look the Wright's Hammer HUD wears, by id. */
    private String hudLook = "vanilla";
    /** The look every screen wears (the display cog): auto, light or dark. */
    private String guiTheme = "auto";
    /** Frosted Glass: every screen's surfaces drawn as translucent glass (the display cog). */
    private boolean guiGlass = false;

    // --- Web bridge (local HTTP server the Shapewright web app talks to) ---
    public static final boolean DEFAULT_WEB_BRIDGE_ENABLED = true;
    public static final int DEFAULT_WEB_BRIDGE_PORT = 47863;
    private boolean webBridgeEnabled = DEFAULT_WEB_BRIDGE_ENABLED;
    private int webBridgePort = DEFAULT_WEB_BRIDGE_PORT;
    private String webBridgeToken = "";
    /** Websites allowed to upload (with the token). "lan" = any page served from the local network. */
    private List<String> webBridgeOrigins = new ArrayList<>(List.of("lan"));
    /** Extra schematic library folders (absolute, or relative to the game directory), on top of the built-in ones. */
    private List<String> schematicFolders = new ArrayList<>();
    /** Last folder filter picked in {@link io.github.watdafawx.shapewright.screen.SchematicLibraryScreen} (null = all, "" = loose). */
    private String lastSchematicFolder = null;

    // --- Schematic library ---

    public String getLastSchematicFolder() {
        return lastSchematicFolder;
    }

    public void setLastSchematicFolder(String folder) {
        this.lastSchematicFolder = folder;
    }

    public List<String> getSchematicFolders() {
        return List.copyOf(schematicFolders);
    }

    /** Sets the extra library folders and hands them to {@link io.github.watdafawx.shapewright.shape.SchematicLibrary}. */
    public void setSchematicFolders(List<String> folders) {
        this.schematicFolders = new ArrayList<>(folders.stream().map(String::strip).filter(s -> !s.isEmpty()).toList());
        List<Path> paths = new ArrayList<>();
        for (String f : schematicFolders) {
            try {
                paths.add(Path.of(f));
            } catch (RuntimeException e) {
                Constants.LOG.warn("[Shapewright] Ignoring schematic folder '{}': {}", f, e.getMessage());
            }
        }
        io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(paths);
    }

    // --- Web bridge ---

    public boolean isWebBridgeEnabled() {
        return webBridgeEnabled;
    }

    public void setWebBridgeEnabled(boolean value) {
        this.webBridgeEnabled = value;
    }

    public int getWebBridgePort() {
        return webBridgePort;
    }

    public void setWebBridgePort(int value) {
        this.webBridgePort = Math.clamp(value, 1024, 65530);
    }

    /** The secret the web app must send to upload schematics; generated once, never empty after {@link #load()}. */
    public String getWebBridgeToken() {
        return webBridgeToken;
    }

    /** Extra browser origins (e.g. {@code https://shapewright.example}) allowed to upload schematics. */
    public List<String> getWebBridgeOrigins() {
        return List.copyOf(webBridgeOrigins);
    }

    public void setWebBridgeOrigins(List<String> origins) {
        this.webBridgeOrigins = new ArrayList<>(origins);
    }

    /** Makes a token when there is none yet; returns true when it changed (so the caller saves). */
    public boolean ensureWebBridgeToken() {
        if (webBridgeToken != null && webBridgeToken.length() >= 8) return false;
        webBridgeToken = io.github.watdafawx.shapewright.webbridge.BridgeUtil.generateToken();
        return true;
    }

    // --- Getters ---

    public io.github.watdafawx.shapewright.client.kit.KitThemeMode getGuiTheme() {
        return io.github.watdafawx.shapewright.client.kit.KitThemeMode.parse(guiTheme);
    }

    public void setGuiTheme(io.github.watdafawx.shapewright.client.kit.KitThemeMode mode) {
        this.guiTheme = mode.name().toLowerCase(java.util.Locale.ROOT);
    }

    public boolean getGuiGlass() {
        return guiGlass;
    }

    public void setGuiGlass(boolean glass) {
        this.guiGlass = glass;
    }

    public String getHudLook() {
        return hudLook;
    }

    public void setHudLook(String value) {
        this.hudLook = value;
    }

    /** Whether the axis gizmo shows at a shape's anchor, in the shape screen's preview and in the world. */
    public boolean shouldShowGizmo() {
        return showGizmo;
    }

    public void setShowGizmo(boolean value) {
        this.showGizmo = value;
    }

    public boolean shouldShowRoomGuide() {
        return showRoomGuide;
    }

    public void setShowRoomGuide(boolean value) {
        this.showRoomGuide = value;
    }

    /** Preview block size as a fraction (0.10 – 1.0). */
    public float getPreviewBlockSize() {
        return previewBlockSize;
    }

    /** Preview block transparency as a fraction (0.0 – 1.0). 0 = opaque, 1 = fully transparent. */
    public float getPreviewBlockTransparency() {
        return previewBlockTransparency;
    }

    public boolean shouldProtectTileEntities() {
        return protectTileEntities;
    }

    /** Maximum number of block previews to render (50 – 100000). */
    public int getMaxBlockPreviews() {
        return maxBlockPreviews;
    }

    // --- Setters (clamped) ---

    public void setPreviewBlockSize(float value) {
        this.previewBlockSize = Math.clamp(value, MIN_PREVIEW_BLOCK_SIZE, MAX_PREVIEW_BLOCK_SIZE);
    }

    public void setPreviewBlockTransparency(float value) {
        this.previewBlockTransparency = Math.clamp(value, MIN_PREVIEW_BLOCK_TRANSPARENCY, MAX_PREVIEW_BLOCK_TRANSPARENCY);
    }

    public void setProtectTileEntities(boolean value) {
        this.protectTileEntities = value;
    }

    public void setMaxBlockPreviews(int value) {
        this.maxBlockPreviews = Math.clamp(value, MIN_MAX_BLOCK_PREVIEWS, MAX_MAX_BLOCK_PREVIEWS);
    }

    // --- Serialization ---

    public String toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty("previewStyle", PREVIEW_STYLE);
        obj.addProperty("previewBlockSize", previewBlockSize);
        obj.addProperty("previewBlockTransparency", previewBlockTransparency);
        obj.addProperty("protectTileEntities", protectTileEntities);
        obj.addProperty("maxBlockPreviews", maxBlockPreviews);
        obj.addProperty("showGizmo", showGizmo);
        obj.addProperty("showRoomGuide", showRoomGuide);
        obj.addProperty("hudLook", hudLook);
        obj.addProperty("guiTheme", guiTheme);
        obj.addProperty("guiGlass", guiGlass);
        obj.addProperty("webBridgeEnabled", webBridgeEnabled);
        obj.addProperty("webBridgePort", webBridgePort);
        obj.addProperty("webBridgeToken", webBridgeToken);
        com.google.gson.JsonArray origins = new com.google.gson.JsonArray();
        for (String o : webBridgeOrigins) origins.add(o);
        obj.add("webBridgeOrigins", origins);
        com.google.gson.JsonArray folders = new com.google.gson.JsonArray();
        for (String f : schematicFolders) folders.add(f);
        obj.add("schematicFolders", folders);
        if (lastSchematicFolder != null) obj.addProperty("lastSchematicFolder", lastSchematicFolder);
        return GSON.toJson(obj);
    }

    public void loadFromJson(String json) {
        try {
            JsonObject obj = GSON.fromJson(json, JsonObject.class);
            if (obj.has("previewBlockSize")) setPreviewBlockSize(obj.get("previewBlockSize").getAsFloat());
            if (obj.has("previewBlockTransparency")) setPreviewBlockTransparency(obj.get("previewBlockTransparency").getAsFloat());
            if (obj.has("protectTileEntities")) setProtectTileEntities(obj.get("protectTileEntities").getAsBoolean());
            if (obj.has("maxBlockPreviews")) setMaxBlockPreviews(obj.get("maxBlockPreviews").getAsInt());
            if (obj.has("showGizmo")) setShowGizmo(obj.get("showGizmo").getAsBoolean());
            if (obj.has("showRoomGuide")) setShowRoomGuide(obj.get("showRoomGuide").getAsBoolean());
            if (obj.has("hudLook")) setHudLook(obj.get("hudLook").getAsString());
            if (obj.has("guiTheme")) guiTheme = obj.get("guiTheme").getAsString();
            if (obj.has("guiGlass")) guiGlass = obj.get("guiGlass").getAsBoolean();
            if (!obj.has("previewStyle")) dropOldPreviewDefaults();
            if (obj.has("webBridgeEnabled")) setWebBridgeEnabled(obj.get("webBridgeEnabled").getAsBoolean());
            if (obj.has("webBridgePort")) setWebBridgePort(obj.get("webBridgePort").getAsInt());
            if (obj.has("webBridgeToken")) webBridgeToken = obj.get("webBridgeToken").getAsString();
            if (obj.has("webBridgeOrigins") && obj.get("webBridgeOrigins").isJsonArray()) {
                List<String> origins = new ArrayList<>();
                for (var e : obj.getAsJsonArray("webBridgeOrigins")) origins.add(e.getAsString());
                setWebBridgeOrigins(origins);
            }
            if (obj.has("schematicFolders") && obj.get("schematicFolders").isJsonArray()) {
                List<String> folders = new ArrayList<>();
                for (var e : obj.getAsJsonArray("schematicFolders")) folders.add(e.getAsString());
                setSchematicFolders(folders);
            }
            lastSchematicFolder = obj.has("lastSchematicFolder") && !obj.get("lastSchematicFolder").isJsonNull()
                    ? obj.get("lastSchematicFolder").getAsString()
                    : null;
        } catch (Exception ignored) {
            // Keep current / default values on parse failure
        }
    }

    /** A file from before the solid preview holds the old defaults for anyone who never changed them. */
    private void dropOldPreviewDefaults() {
        if (previewBlockSize == 0.5f) previewBlockSize = DEFAULT_PREVIEW_BLOCK_SIZE;
        if (previewBlockTransparency == 0.8f) previewBlockTransparency = DEFAULT_PREVIEW_BLOCK_TRANSPARENCY;
        if (maxBlockPreviews == 1000) maxBlockPreviews = DEFAULT_MAX_BLOCK_PREVIEWS;
    }

    // --- File persistence ---

    private static Path configPath() {
        // Stored next to other Minecraft config files: <gameDir>/config/shapewright-client.json
        return Path.of("config", Constants.MOD_ID + "-client.json");
    }

    /** Load from disk. Call once during client init. */
    public void load() {
        Path path = configPath();
        if (Files.exists(path)) {
            try {
                String json = Files.readString(path);
                loadFromJson(json);
            } catch (IOException e) {
                Constants.LOG.warn("Failed to load client config: {}", e.getMessage());
            }
        }
        if (ensureWebBridgeToken()) save();
    }

    /** Save to disk. Call after the user changes settings. */
    public void save() {
        Path path = configPath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, toJson());
        } catch (IOException e) {
                Constants.LOG.warn("Failed to save client config: {}", e.getMessage());
        }
    }

}
