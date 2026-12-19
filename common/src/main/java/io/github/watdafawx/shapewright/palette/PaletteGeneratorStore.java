package io.github.watdafawx.shapewright.palette;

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
import java.util.List;
import java.util.Locale;

/**
 * What the palette generator keeps between sessions: its settings, the favourites (a card starred) and the saved
 * presets (a card under a name). Client-side, saved to {@code config/shapewright-palette-generator.json}.
 * Blocks are kept as ids, so an entry whose mod is gone is still there when the mod comes back. Pure (no game classes).
 */
public final class PaletteGeneratorStore {

    /** Most favourites and most saved presets kept. */
    public static final int MAX_ENTRIES = 60;

    /** A saved palette: a name, the purpose it was made for and one block id per {@link GenRole}. */
    public record Entry(String name, PalettePurpose purpose, List<String> blocks) {
        public Entry {
            List<String> padded = new ArrayList<>(blocks);
            while (padded.size() < GenRole.COUNT) padded.add("");
            blocks = List.copyOf(padded.subList(0, GenRole.COUNT));
        }
    }

    /** Where blocks may come from in Basic view. */
    public enum Source {
        BUILDING, CRAFTABLE, INVENTORY;

        public static Source byName(String name) {
            try {
                return valueOf(name.toUpperCase(Locale.ROOT));
            } catch (RuntimeException e) {
                return BUILDING;
            }
        }
    }

    private static final Path FILE = Path.of("config", Constants.MOD_ID + "-palette-generator.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static PaletteGeneratorStore instance;

    private final Path file;
    private boolean advanced = false;
    private PalettePurpose purpose = PalettePurpose.MEDIEVAL;
    private boolean survival = false;
    private int need = 64;
    private Source source = Source.BUILDING;
    private final List<Entry> favorites = new ArrayList<>();
    private final List<Entry> presets = new ArrayList<>();

    public PaletteGeneratorStore(Path file) {
        this.file = file;
    }

    /** The player's store (read from disk on first use). */
    public static synchronized PaletteGeneratorStore get() {
        if (instance == null) {
            instance = new PaletteGeneratorStore(FILE);
            if (System.getProperty("eb.selftest") == null) instance.load();
        }
        return instance;
    }

    // ---- settings ----

    public boolean advanced() { return advanced; }
    public PalettePurpose purpose() { return purpose; }
    public boolean survival() { return survival; }
    public int need() { return need; }
    public Source source() { return source; }

    public void setAdvanced(boolean value) { advanced = value; save(); }
    public void setPurpose(PalettePurpose value) { purpose = value; save(); }
    public void setSurvival(boolean value) { survival = value; save(); }
    public void setNeed(int value) { need = Math.max(1, Math.min(4096, value)); save(); }
    public void setSource(Source value) { source = value; save(); }

    // ---- favourites ----

    public List<Entry> favorites() { return List.copyOf(favorites); }

    public boolean isFavorite(List<String> blocks) {
        return indexOfFavorite(blocks) >= 0;
    }

    private int indexOfFavorite(List<String> blocks) {
        for (int i = 0; i < favorites.size(); i++) if (favorites.get(i).blocks().equals(new Entry("", PalettePurpose.CASTLE, blocks).blocks())) return i;
        return -1;
    }

    /** Stars a palette, or un-stars it when it already is; returns true when it is a favourite now. */
    public boolean toggleFavorite(String name, PalettePurpose forPurpose, List<String> blocks) {
        int at = indexOfFavorite(blocks);
        if (at >= 0) {
            favorites.remove(at);
            save();
            return false;
        }
        favorites.addFirst(new Entry(name, forPurpose, blocks));
        while (favorites.size() > MAX_ENTRIES) favorites.removeLast();
        save();
        return true;
    }

    public void deleteFavorite(int index) {
        if (index >= 0 && index < favorites.size()) {
            favorites.remove(index);
            save();
        }
    }

    // ---- saved presets ----

    public List<Entry> presets() { return List.copyOf(presets); }

    /** Saves under the name, replacing a preset with the same name (ignoring case). */
    public void savePreset(String name, PalettePurpose forPurpose, List<String> blocks) {
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty()) return;
        presets.removeIf(p -> p.name().equalsIgnoreCase(clean));
        presets.addFirst(new Entry(clean, forPurpose, blocks));
        while (presets.size() > MAX_ENTRIES) presets.removeLast();
        save();
    }

    public void deletePreset(int index) {
        if (index >= 0 && index < presets.size()) {
            presets.remove(index);
            save();
        }
    }

    // ---- file ----

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("advanced", advanced);
        o.addProperty("purpose", purpose.name());
        o.addProperty("survival", survival);
        o.addProperty("need", need);
        o.addProperty("source", source.name());
        o.add("favorites", entries(favorites));
        o.add("presets", entries(presets));
        return o;
    }

    private static JsonArray entries(List<Entry> list) {
        JsonArray out = new JsonArray();
        for (Entry e : list) {
            JsonObject o = new JsonObject();
            o.addProperty("name", e.name());
            o.addProperty("purpose", e.purpose().name());
            JsonArray blocks = new JsonArray();
            for (String b : e.blocks()) blocks.add(b);
            o.add("blocks", blocks);
            out.add(o);
        }
        return out;
    }

    /** Replaces the state from JSON; anything missing or unreadable keeps its default. */
    public void fromJson(JsonObject o) {
        advanced = o.has("advanced") && o.get("advanced").getAsBoolean();
        purpose = PalettePurpose.byName(o.has("purpose") ? o.get("purpose").getAsString() : null, PalettePurpose.MEDIEVAL);
        survival = o.has("survival") && o.get("survival").getAsBoolean();
        need = o.has("need") ? Math.max(1, Math.min(4096, o.get("need").getAsInt())) : 64;
        source = Source.byName(o.has("source") ? o.get("source").getAsString() : "");
        favorites.clear();
        presets.clear();
        read(o, "favorites", favorites);
        read(o, "presets", presets);
    }

    private static void read(JsonObject o, String key, List<Entry> into) {
        if (!o.has(key)) return;
        for (JsonElement e : o.getAsJsonArray(key)) {
            try {
                JsonObject eo = e.getAsJsonObject();
                List<String> blocks = new ArrayList<>();
                for (JsonElement b : eo.getAsJsonArray("blocks")) blocks.add(b.getAsString());
                into.add(new Entry(eo.get("name").getAsString(), PalettePurpose.byName(eo.get("purpose").getAsString(), PalettePurpose.CASTLE), blocks));
            } catch (RuntimeException ignored) {
                // One broken entry does not lose the others
            }
        }
    }

    public void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            fromJson(GSON.fromJson(Files.readString(file), JsonObject.class));
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("[Shapewright] Cannot read palette generator state from {}", file, e);
        }
    }

    public void save() {
        if (System.getProperty("eb.selftest") != null) return;
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(toJson()));
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot save palette generator state to {}", file, e);
        }
    }
}
