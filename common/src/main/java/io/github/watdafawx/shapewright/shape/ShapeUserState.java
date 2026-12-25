package io.github.watdafawx.shapewright.shape;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.watdafawx.shapewright.Constants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the Shape Generator remembers about its player between sessions, client side, in
 * {@code <gameDir>/config/shapewright-shape-library.json}: the shapes, designs and templates they starred, the last ones
 * they picked, the presets they saved for a shape, the block swaps they made in each schematic and whether they work in Basic or Advanced mode.
 * <p>
 * Entries are named by a key: {@code type:TOWER}, {@code design:lighthouse}, {@code starter:tower}, {@code template:My name}.
 */
public final class ShapeUserState {

    /** A named group of settings the player saved for one kind of shape. */
    public record Preset(String name, ShapeParams shape) {}

    private static final Path FILE = Path.of("config", Constants.MOD_ID + "-shape-library.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** How many recent picks are kept. */
    public static final int MAX_RECENT = 12;
    /** How many presets one player can keep. */
    public static final int MAX_PRESETS = 64;
    /** How many schematics keep their block swaps; the one swapped longest ago goes first. */
    public static final int MAX_SWAPPED = 256;

    private static final LinkedHashSet<String> favourites = new LinkedHashSet<>();
    private static final List<String> recents = new ArrayList<>();
    private static final List<Preset> presets = new ArrayList<>();
    private static final LinkedHashMap<String, Map<String, String>> swaps = new LinkedHashMap<>();
    private static boolean advanced;
    private static boolean loaded;
    private static boolean persist = true;

    private ShapeUserState() {}

    // ---- keys ----

    public static String typeKey(ShapeType type) {
        return "type:" + type.name();
    }

    public static String designKey(String id) {
        return "design:" + id;
    }

    public static String starterKey(String id) {
        return "starter:" + id;
    }

    public static String templateKey(String name) {
        return "template:" + name;
    }

    // ---- favourites ----

    public static synchronized boolean isFavourite(String key) {
        ensureLoaded();
        return favourites.contains(key);
    }

    /** Stars or un-stars an entry. @return whether it is now a favourite */
    public static synchronized boolean toggleFavourite(String key) {
        ensureLoaded();
        boolean now = favourites.add(key);
        if (!now) favourites.remove(key);
        save();
        return now;
    }

    /** The favourites in the order they were starred. */
    public static synchronized List<String> favourites() {
        ensureLoaded();
        return List.copyOf(favourites);
    }

    // ---- recents ----

    /** Notes that an entry was picked: it moves to the front of the recent list. */
    public static synchronized void noteRecent(String key) {
        ensureLoaded();
        recents.remove(key);
        recents.addFirst(key);
        while (recents.size() > MAX_RECENT) recents.removeLast();
        save();
    }

    /** The recent picks, newest first. */
    public static synchronized List<String> recents() {
        ensureLoaded();
        return List.copyOf(recents);
    }

    // ---- presets ----

    /** The presets saved for a kind of shape, in the order they were saved. */
    public static synchronized List<Preset> presets(ShapeType type) {
        ensureLoaded();
        List<Preset> out = new ArrayList<>();
        for (Preset p : presets) if (p.shape().type() == type) out.add(p);
        return out;
    }

    /** Saves or replaces (by name, for the same kind of shape) a preset: the shape without its parts, so it can be put on any design. */
    public static synchronized void savePreset(String name, ShapeParams shape) {
        ensureLoaded();
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return;
        ShapeParams plain = shape.withParts(List.of());
        presets.removeIf(p -> p.name().equalsIgnoreCase(clean) && p.shape().type() == plain.type());
        presets.add(new Preset(clean, plain));
        while (presets.size() > MAX_PRESETS) presets.removeFirst();
        save();
    }

    public static synchronized void deletePreset(String name, ShapeType type) {
        ensureLoaded();
        presets.removeIf(p -> p.name().equals(name) && p.shape().type() == type);
        save();
    }

    // ---- block swaps ----

    /** Keeps the swaps made in a schematic; none forgets it. */
    public static synchronized void rememberSwaps(String schematic, Map<String, String> chosen) {
        ensureLoaded();
        if (schematic.isEmpty()) return;
        swaps.remove(schematic);
        if (!chosen.isEmpty()) swaps.put(schematic, Map.copyOf(chosen));
        while (swaps.size() > MAX_SWAPPED) swaps.pollFirstEntry();
        save();
    }

    public static synchronized Map<String, String> swaps(String schematic) {
        ensureLoaded();
        return swaps.getOrDefault(schematic, Map.of());
    }

    /** The design pointed at another schematic: the last one's remembered swaps are taken off, the new one's put on. */
    public static ShapeParams switchSchematic(ShapeParams design, String schematic) {
        TreeMap<String, String> next = new TreeMap<>(design.substitutions());
        swaps(design.schematic()).forEach(next::remove);
        next.putAll(swaps(schematic));
        return design.withSchematic(schematic).withSubstitutions(next);
    }

    /** The design with its schematic's remembered swaps on top of its own. */
    public static ShapeParams withSwaps(ShapeParams design) {
        if (design.type() != ShapeType.SCHEMATIC) return design;
        TreeMap<String, String> next = new TreeMap<>(design.substitutions());
        next.putAll(swaps(design.schematic()));
        return design.withSubstitutions(next);
    }

    // ---- mode ----

    public static synchronized boolean advanced() {
        ensureLoaded();
        return advanced;
    }

    public static synchronized void setAdvanced(boolean on) {
        ensureLoaded();
        advanced = on;
        save();
    }

    // ---- file ----

    /**
     * Whether changes are written to disk. A showcase or a test switches this off so it leaves the player's file alone (and starts
     * from nothing: nothing is read either).
     */
    public static synchronized void setPersist(boolean on) {
        persist = on;
        if (!on) {
            loaded = true;
            favourites.clear();
            recents.clear();
            presets.clear();
            swaps.clear();
        }
    }

    /** Forgets everything in memory and reads the file again next time. */
    static synchronized void reset() {
        favourites.clear();
        recents.clear();
        presets.clear();
        swaps.clear();
        advanced = false;
        loaded = false;
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!persist || !Files.isRegularFile(FILE)) return;
        try {
            JsonObject root = GSON.fromJson(Files.readString(FILE), JsonObject.class);
            if (root == null) return;
            if (root.has("favourites")) for (JsonElement e : root.getAsJsonArray("favourites")) favourites.add(e.getAsString());
            if (root.has("recent")) for (JsonElement e : root.getAsJsonArray("recent")) recents.add(e.getAsString());
            if (root.has("advanced")) advanced = root.get("advanced").getAsBoolean();
            if (root.has("presets")) {
                for (JsonElement e : root.getAsJsonArray("presets")) {
                    JsonObject o = e.getAsJsonObject();
                    ShapeParams shape = ShapeTemplateStorage.fromJson(o.getAsJsonObject("shape"));
                    if (shape != null) presets.add(new Preset(o.get("name").getAsString(), shape));
                }
            }
            if (root.has("swaps")) {
                for (var e : root.getAsJsonObject("swaps").entrySet()) {
                    Map<String, String> chosen = new TreeMap<>();
                    for (var s : e.getValue().getAsJsonObject().entrySet()) chosen.put(s.getKey(), s.getValue().getAsString());
                    swaps.put(e.getKey(), chosen);
                }
            }
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("[Shapewright] Cannot read the shape library settings from {}", FILE, e);
        }
    }

    private static void save() {
        if (!persist) return;
        JsonObject root = new JsonObject();
        JsonArray fav = new JsonArray();
        favourites.forEach(fav::add);
        root.add("favourites", fav);
        JsonArray recent = new JsonArray();
        recents.forEach(recent::add);
        root.add("recent", recent);
        root.addProperty("advanced", advanced);
        JsonArray list = new JsonArray();
        for (Preset p : presets) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.name());
            o.add("shape", ShapeTemplateStorage.toJson(p.shape()));
            list.add(o);
        }
        root.add("presets", list);
        JsonObject swapped = new JsonObject();
        swaps.forEach((schematic, chosen) -> {
            JsonObject o = new JsonObject();
            chosen.forEach(o::addProperty);
            swapped.add(schematic, o);
        });
        root.add("swaps", swapped);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(root));
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot save the shape library settings to {}", FILE, e);
        }
    }
}
