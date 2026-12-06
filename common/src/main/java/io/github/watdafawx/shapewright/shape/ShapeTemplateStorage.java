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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Saves the player's shape templates (and the active shape) to
 * {@code <gameDir>/config/shapewright-shapes.json}. Client-side.
 */
public final class ShapeTemplateStorage {

    private static final Path FILE = Path.of("config", Constants.MOD_ID + "-shapes.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private ShapeTemplateStorage() {}

    public static void load() {
        if (!Files.isRegularFile(FILE)) return;
        try {
            JsonObject root = GSON.fromJson(Files.readString(FILE), JsonObject.class);
            List<ShapeClientState.Template> templates = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray("templates")) {
                JsonObject t = e.getAsJsonObject();
                ShapeParams params = fromJson(t.getAsJsonObject("shape"));
                if (params != null) templates.add(new ShapeClientState.Template(t.get("name").getAsString(), params));
            }
            ShapeClientState.setTemplates(templates);
            if (root.has("active")) {
                ShapeParams active = fromJson(root.getAsJsonObject("active"));
                if (active != null) ShapeClientState.setActive(active);
            }
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("[Shapewright] Cannot read shape templates from {}", FILE, e);
        }
    }

    public static void save() {
        JsonObject root = new JsonObject();
        root.add("active", toJson(ShapeClientState.getActive()));
        JsonArray list = new JsonArray();
        for (ShapeClientState.Template t : ShapeClientState.getTemplates()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", t.name());
            o.add("shape", toJson(t.params()));
            list.add(o);
        }
        root.add("templates", list);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(root));
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot save shape templates to {}", FILE, e);
        }
    }

    public static JsonObject toJson(ShapeParams p) {
        JsonObject o = new JsonObject();
        o.addProperty("type", p.type().name());
        o.addProperty("size", p.size());
        o.addProperty("orientation", p.orientation().name());
        o.addProperty("hollow", p.hollow());
        o.addProperty("sizing", p.sizing().name());
        o.addProperty("schematic", p.schematic());
        if (!p.centerBlock().isEmpty()) o.addProperty("center_block", p.centerBlock());
        if (!p.mods().isEmpty()) o.add("mods", modsJson(p.mods()));
        if (p.type() == ShapeType.SCULPT) o.addProperty("sculpt", p.sculpt());
        if (!p.name().isEmpty()) o.addProperty("name", p.name());
        if (p.hidden()) o.addProperty("hidden", true);
        if (!p.mirror().isEmpty()) o.add("mirror", mirrorJson(p.mirror()));
        if (!p.substitutions().isEmpty()) {
            JsonObject subs = new JsonObject();
            p.substitutions().forEach(subs::addProperty);
            o.add("substitutions", subs);
        }
        JsonObject values = new JsonObject();
        p.values().forEach(values::addProperty);
        o.add("values", values);
        if (!p.parts().isEmpty()) {
            JsonArray parts = new JsonArray();
            for (ShapeParams.Part part : p.parts()) {
                JsonObject po = new JsonObject();
                po.add("shape", toJson(part.shape()));
                po.addProperty("operation", part.operation().name());
                po.addProperty("x", part.x());
                po.addProperty("y", part.y());
                po.addProperty("z", part.z());
                if (!part.block().isEmpty()) po.addProperty("block", part.block());
                if (part.repeat() > 1) po.addProperty("repeat", part.repeat());
                if (!part.camo().isEmpty()) po.addProperty("camo", part.camo());
                if (!part.group().isEmpty()) po.addProperty("group", part.group());
                parts.add(po);
            }
            o.add("parts", parts);
        }
        if (!p.groups().isEmpty()) {
            JsonArray groups = new JsonArray();
            for (ShapeParams.Group g : p.groups()) {
                JsonObject go = new JsonObject();
                go.addProperty("id", g.id());
                go.addProperty("operation", g.operation().name());
                go.addProperty("x", g.x());
                go.addProperty("y", g.y());
                go.addProperty("z", g.z());
                if (!g.name().isEmpty()) go.addProperty("name", g.name());
                if (g.repeat() > 1) go.addProperty("repeat", g.repeat());
                if (g.hidden()) go.addProperty("hidden", true);
                if (!g.mirror().isEmpty()) go.add("mirror", mirrorJson(g.mirror()));
                if (!g.mods().isEmpty()) go.add("mods", modsJson(g.mods()));
                groups.add(go);
            }
            o.add("groups", groups);
        }
        return o;
    }

    private static JsonObject mirrorJson(ShapeParams.Mirror mirror) {
        JsonObject m = new JsonObject();
        if (mirror.x() != null) m.addProperty("x", mirror.x());
        if (mirror.y() != null) m.addProperty("y", mirror.y());
        if (mirror.z() != null) m.addProperty("z", mirror.z());
        return m;
    }

    /** The web editor's modifier objects: {@code {"kind": "twist", "on": true, "v": {...}}}. */
    private static JsonArray modsJson(List<ShapeMods.Modifier> mods) {
        JsonArray out = new JsonArray();
        for (ShapeMods.Modifier m : mods) {
            JsonObject mo = new JsonObject();
            mo.addProperty("kind", m.kind().id);
            mo.addProperty("on", m.on());
            JsonObject v = new JsonObject();
            m.values().forEach(v::addProperty);
            mo.add("v", v);
            out.add(mo);
        }
        return out;
    }

    /** Lenient like the web editor: entries with an unknown kind and non-numeric values are dropped. */
    private static List<ShapeMods.Modifier> modsFrom(JsonElement e) {
        List<ShapeMods.Modifier> out = new ArrayList<>();
        if (e == null || !e.isJsonArray()) return out;
        for (JsonElement me : e.getAsJsonArray()) {
            if (!me.isJsonObject()) continue;
            JsonObject mo = me.getAsJsonObject();
            ShapeMods.Kind kind = mo.has("kind") && mo.get("kind").isJsonPrimitive() && mo.get("kind").getAsJsonPrimitive().isString()
                    ? ShapeMods.Kind.byId(mo.get("kind").getAsString()) : null;
            if (kind == null) continue;
            Map<String, Double> values = new HashMap<>();
            if (mo.has("v") && mo.get("v").isJsonObject()) {
                for (var v : mo.getAsJsonObject("v").entrySet()) {
                    if (!v.getValue().isJsonPrimitive() || !v.getValue().getAsJsonPrimitive().isNumber()) continue;
                    double d = v.getValue().getAsDouble();
                    if (Double.isFinite(d)) values.put(v.getKey(), d);
                }
            }
            boolean on = !(mo.has("on") && mo.get("on").isJsonPrimitive() && mo.get("on").getAsJsonPrimitive().isBoolean()
                    && !mo.get("on").getAsBoolean());
            out.add(new ShapeMods.Modifier(kind, on, values));
        }
        return out;
    }

    private static ShapeParams.Mirror mirrorFrom(JsonObject o) {
        if (!o.has("mirror") || !o.get("mirror").isJsonObject()) return ShapeParams.Mirror.NONE;
        JsonObject m = o.getAsJsonObject("mirror");
        return new ShapeParams.Mirror(plane(m, "x"), plane(m, "y"), plane(m, "z"));
    }

    private static String string(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isString() ? o.get(key).getAsString() : null;
    }

    private static int integer(JsonObject o, String key, int fallback) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.get(key).getAsJsonPrimitive().isNumber()) return fallback;
        double d = o.get(key).getAsDouble();
        if (!Double.isFinite(d)) return fallback;
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, d < 0 ? Math.ceil(d) : Math.floor(d)));
    }

    /** Returns null for entries this version cannot read (e.g. a shape type from a newer version). */
    public static ShapeParams fromJson(JsonObject o) {
        try {
            Map<String, Double> values = new HashMap<>();
            if (o.has("values")) {
                for (var e : o.getAsJsonObject("values").entrySet()) values.put(e.getKey(), e.getValue().getAsDouble());
            }
            List<ShapeParams.Part> parts = new ArrayList<>();
            if (o.has("parts")) {
                for (JsonElement e : o.getAsJsonArray("parts")) {
                    JsonObject po = e.getAsJsonObject();
                    ShapeParams shape = fromJson(po.getAsJsonObject("shape"));
                    if (shape == null) continue;
                    parts.add(new ShapeParams.Part(shape, ShapeParams.Operation.valueOf(po.get("operation").getAsString()),
                            po.get("x").getAsInt(), po.get("y").getAsInt(), po.get("z").getAsInt(),
                            po.has("block") ? po.get("block").getAsString() : "",
                            po.has("repeat") ? po.get("repeat").getAsInt() : 1,
                            po.has("camo") ? po.get("camo").getAsString() : "",
                            string(po, "group")));
                }
            }
            List<ShapeParams.Group> groups = new ArrayList<>();
            if (o.has("groups") && o.get("groups").isJsonArray()) {
                for (JsonElement e : o.getAsJsonArray("groups")) {
                    if (groups.size() >= ShapeParams.MAX_GROUPS) break; // the web editor reads the first 8 only
                    if (!e.isJsonObject()) continue;
                    JsonObject go = e.getAsJsonObject();
                    String id = string(go, "id");
                    String op = string(go, "operation");
                    groups.add(new ShapeParams.Group(id == null ? "" : id, string(go, "name"),
                            op == null ? ShapeParams.Operation.UNITE : ShapeParams.Operation.valueOf(op),
                            integer(go, "x", 0), integer(go, "y", 0), integer(go, "z", 0), integer(go, "repeat", 1),
                            go.has("hidden") && go.get("hidden").isJsonPrimitive() && go.get("hidden").getAsBoolean(),
                            mirrorFrom(go), modsFrom(go.get("mods"))));
                }
            }
            String centerBlock = string(o, "center_block");
            if (centerBlock == null) centerBlock = string(o, "centerBlock");
            String name = string(o, "name");
            String sculpt = string(o, "sculpt");
            Map<String, String> subs = new java.util.LinkedHashMap<>();
            if (o.has("substitutions") && o.get("substitutions").isJsonObject()) {
                for (var e : o.getAsJsonObject("substitutions").entrySet()) {
                    if (e.getValue().isJsonPrimitive()) subs.put(e.getKey(), e.getValue().getAsString());
                }
            }
            return new ShapeParams(
                    ShapeType.valueOf(o.get("type").getAsString()),
                    o.get("size").getAsInt(),
                    values,
                    ShapeParams.Orientation.valueOf(o.get("orientation").getAsString()),
                    o.get("hollow").getAsBoolean(),
                    ShapeParams.Sizing.valueOf(o.get("sizing").getAsString()),
                    o.has("schematic") ? o.get("schematic").getAsString() : "",
                    parts,
                    centerBlock == null ? "" : centerBlock,
                    List.of(),
                    o.has("hidden") && o.get("hidden").isJsonPrimitive() && o.get("hidden").getAsBoolean(),
                    mirrorFrom(o),
                    name == null ? "" : name,
                    modsFrom(o.get("mods")),
                    groups,
                    sculpt == null ? "" : sculpt,
                    subs);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Integer plane(JsonObject m, String axis) {
        if (!m.has(axis) || !m.get(axis).isJsonPrimitive()) return null;
        double v = m.get(axis).getAsDouble();
        return Double.isFinite(v) ? (int) Math.round(v) : null;
    }
}
