package io.github.watdafawx.shapewright;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.webbridge.WebBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Blocks;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Selftest scenario "webbridge": the client's local web bridge answers real HTTP calls (made with
 * java.net.http, async, because the bridge needs the game thread to answer and this runs on it).
 * Run with EB_SELFTEST_ONLY=webbridge.
 */
final class WebBridgeTest {

    private static final String SAVE_NAME = "eb-selftest-bridge";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final int TIMEOUT_TICKS = 1200; // 60 s

    private WebBridgeTest() {}

    private static final Map<String, CompletableFuture<HttpResponse<byte[]>>> CALLS = new HashMap<>();
    private static final Map<String, Long> MILLIS = new HashMap<>();
    private static final Map<String, HttpResponse<byte[]>> DONE = new HashMap<>();
    private static final List<String> TRANSPORT_ERRORS = new ArrayList<>();
    private static String base;
    private static JsonArray blocksAll;
    private static JsonArray blocksMod;

    private static void call(String key, String method, String path, byte[] body, String... headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        for (int i = 0; i + 1 < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        long t0 = System.nanoTime();
        CompletableFuture<HttpResponse<byte[]>> f = HTTP.sendAsync(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        CALLS.put(key, f);
        f.whenComplete((r, e) -> MILLIS.put(key, (System.nanoTime() - t0) / 1_000_000));
    }

    private static boolean allDone() {
        return CALLS.values().stream().allMatch(CompletableFuture::isDone);
    }

    /** Moves finished responses into DONE (once per phase; the check lambdas may run twice). */
    private static void collect() {
        TRANSPORT_ERRORS.clear();
        DONE.clear();
        CALLS.forEach((key, fut) -> {
            if (!fut.isDone()) {
                TRANSPORT_ERRORS.add(key + ": timed out");
                return;
            }
            try {
                DONE.put(key, fut.get());
            } catch (Exception e) {
                TRANSPORT_ERRORS.add(key + ": no response (" + e + ")");
            }
        });
        CALLS.clear();
    }

    private static JsonObject json(String key) {
        return JsonParser.parseString(new String(DONE.get(key).body(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String header(String key, String name) {
        return DONE.get(key).headers().firstValue(name).orElse("");
    }

    /** A phase: start calls, wait for them, collect, then check. */
    private static void phase(SelfTest.Seq seq, String name, Runnable start, Supplier<List<String>> checks) {
        seq.run(start).waitUntil(WebBridgeTest::allDone, TIMEOUT_TICKS, name + ": calls did not finish")
                .run(WebBridgeTest::collect)
                .check(name, () -> {
                    List<String> f = new ArrayList<>(TRANSPORT_ERRORS);
                    if (f.isEmpty()) f.addAll(checks.get());
                    return f;
                });
    }

    private static List<String> expect(String key, int status, String contentType) {
        List<String> f = new ArrayList<>();
        HttpResponse<byte[]> r = DONE.get(key);
        if (r == null) return List.of(key + ": no response");
        if (r.statusCode() != status) f.add(key + ": status " + r.statusCode() + ", wanted " + status + " body=" + new String(r.body(), StandardCharsets.UTF_8));
        if (contentType != null && !header(key, "Content-Type").equals(contentType)) f.add(key + ": content-type " + header(key, "Content-Type"));
        if (header(key, "Access-Control-Allow-Private-Network").isEmpty()) f.add(key + ": no Access-Control-Allow-Private-Network");
        return f;
    }

    private static byte[] structure() {
        CompoundTag root = new CompoundTag();
        ListTag size = new ListTag();
        for (int i = 0; i < 3; i++) size.add(IntTag.valueOf(1));
        root.put("size", size);
        CompoundTag stone = new CompoundTag();
        stone.putString("Name", "minecraft:stone");
        ListTag palette = new ListTag();
        palette.add(stone);
        root.put("palette", palette);
        CompoundTag block = new CompoundTag();
        ListTag pos = new ListTag();
        for (int i = 0; i < 3; i++) pos.add(IntTag.valueOf(0));
        block.put("pos", pos);
        block.putInt("state", 0);
        ListTag blocks = new ListTag();
        blocks.add(block);
        root.put("blocks", blocks);
        root.put("entities", new ListTag());
        root.putInt("DataVersion", 3955);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path saveFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(SchematicLibrary.FOLDERS.get(0)).resolve(SAVE_NAME + ".nbt");
    }

    private static JsonObject block(JsonArray blocks, String id) {
        for (JsonElement e : blocks) if (e.getAsJsonObject().get("id").getAsString().equals(id)) return e.getAsJsonObject();
        return null;
    }

    /** Highest tile index used + 1, and how many distinct indices there are. */
    private static int[] tileStats(JsonArray blocks) {
        Set<Integer> used = new HashSet<>();
        int max = -1;
        for (JsonElement e : blocks) {
            JsonObject b = e.getAsJsonObject();
            for (String k : new String[]{"top", "side", "bottom"}) {
                int t = b.get(k).getAsInt();
                if (t >= 0) {
                    used.add(t);
                    max = Math.max(max, t);
                }
            }
        }
        return new int[]{max + 1, used.size()};
    }

    private static List<String> checkAtlas(String key, JsonArray blocks, boolean pixelOracle) {
        List<String> f = new ArrayList<>(expect(key, 200, "image/png"));
        if (!f.isEmpty()) return f;
        if (!header(key, "X-Atlas-Tile").equals("16")) f.add(key + ": X-Atlas-Tile " + header(key, "X-Atlas-Tile"));
        if (!header(key, "X-Atlas-Cols").equals("32")) f.add(key + ": X-Atlas-Cols " + header(key, "X-Atlas-Cols"));
        byte[] png = DONE.get(key).body();
        if (png.length < 8 || (png[0] & 0xFF) != 0x89 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') return List.of(key + ": not a PNG");
        try (NativeImage atlas = NativeImage.read(new ByteArrayInputStream(png))) {
            int[] stats = tileStats(blocks);
            int tiles = stats[0];
            if (atlas.getWidth() % 16 != 0 || atlas.getHeight() % 16 != 0) f.add(key + ": size " + atlas.getWidth() + "x" + atlas.getHeight() + " not a multiple of 16");
            if (atlas.getWidth() != 512) f.add(key + ": width " + atlas.getWidth() + " != 512 (32 cols)");
            int rows = Math.max(1, (tiles + 31) / 32);
            if (atlas.getHeight() != rows * 16) f.add(key + ": height " + atlas.getHeight() + " != " + rows * 16 + " for " + tiles + " tiles");
            if (stats[1] != tiles) f.add(key + ": tile indices not contiguous (" + stats[1] + " distinct, max+1=" + tiles + ")");
            // every referenced tile has visible pixels (a few legitimately-empty ones are tolerated)
            int empty = 0;
            for (int t = 0; t < tiles; t++) {
                boolean any = false;
                int ox = (t % 32) * 16, oy = (t / 32) * 16;
                for (int y = 0; y < 16 && !any; y++)
                    for (int x = 0; x < 16 && !any; x++) any = (atlas.getPixelRGBA(ox + x, oy + y) >>> 24) != 0;
                if (!any) empty++;
            }
            if (empty > Math.max(2, tiles / 50)) f.add(key + ": " + empty + " of " + tiles + " tiles are fully transparent");
            SelfTest.log("    " + key + ": " + atlas.getWidth() + "x" + atlas.getHeight() + ", " + tiles + " tiles, " + png.length + " bytes, " + MILLIS.get(key) + " ms");

            if (pixelOracle) {
                // Oracle independent of the bridge's code path: each sprite's own pixels vs its tile in the atlas.
                // Coloured blocks too, so a red/blue channel swap cannot hide behind grey stone.
                net.minecraft.world.level.block.Block[] oracle = {Blocks.STONE, Blocks.DIRT, Blocks.REDSTONE_BLOCK, Blocks.LAPIS_BLOCK};
                for (var b : oracle) {
                    String id = BuiltInRegistries.BLOCK.getKey(b).toString();
                    JsonObject entry = block(blocks, id);
                    if (entry == null) {
                        f.add(key + ": no " + id + " entry");
                        continue;
                    }
                    int t = entry.get("top").getAsInt();
                    TextureAtlasSprite sprite = Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(b.defaultBlockState());
                    NativeImage src = sprite.contents().originalImage;
                    int ox = (t % 32) * 16, oy = (t / 32) * 16;
                    int bad = 0;
                    for (int y = 0; y < 16; y++)
                        for (int x = 0; x < 16; x++)
                            if (atlas.getPixelRGBA(ox + x, oy + y) != src.getPixelRGBA(x * sprite.contents().width() / 16, y * sprite.contents().height() / 16)) bad++;
                    if (bad > 0) f.add(key + ": " + id + " tile differs from its sprite in " + bad + " of 256 pixels");
                }
            }
        } catch (IOException e) {
            f.add(key + ": cannot decode PNG: " + e);
        }
        return f;
    }

    private static List<String> checkBlocks(String key, JsonArray blocks, boolean all) {
        List<String> f = new ArrayList<>(expect(key, 200, "application/json; charset=utf-8"));
        if (!f.isEmpty()) return f;
        JsonObject root = json(key);
        if (root.get("bridge").getAsInt() != 1) f.add(key + ": bridge != 1");
        String last = "";
        Set<String> seen = new HashSet<>();
        int tiles = tileStats(blocks)[0];
        for (JsonElement e : blocks) {
            JsonObject b = e.getAsJsonObject();
            String id = b.get("id").getAsString();
            if (id.compareTo(last) <= 0) f.add(key + ": not sorted / duplicate at " + id);
            last = id;
            seen.add(id);
            if (!all && id.startsWith("minecraft:")) f.add(key + ": vanilla block in the modded list: " + id);
            if (!b.get("color").getAsString().matches("#[0-9a-f]{6}")) f.add(key + ": bad colour on " + id + ": " + b.get("color"));
            for (String k : new String[]{"top", "side", "bottom"}) {
                int t = b.get(k).getAsInt();
                if (t < -1 || t >= tiles) f.add(key + ": " + id + " " + k + "=" + t + " outside 0.." + (tiles - 1));
            }
            if (!b.get("default").getAsString().startsWith(id)) f.add(key + ": default of " + id + " is " + b.get("default"));
            if (!b.get("props").isJsonObject()) f.add(key + ": props of " + id);
        }
        if (all) {
            if (blocks.size() <= 800) f.add(key + ": only " + blocks.size() + " blocks (wanted > 800)");
            if (seen.contains("minecraft:air")) f.add(key + ": air is listed");
            JsonObject stone = block(blocks, "minecraft:stone");
            if (stone == null) return List.of(key + ": stone missing");
            if (!stone.get("cube").getAsBoolean()) f.add("stone cube=false");
            if (stone.get("tint").getAsBoolean()) f.add("stone tint=true");
            if (!stone.get("solid").getAsBoolean()) f.add("stone solid=false");
            if (stone.get("top").getAsInt() < 0 || stone.get("side").getAsInt() < 0 || stone.get("bottom").getAsInt() < 0) f.add("stone has no tiles");
            if (!stone.get("name").getAsString().equals("Stone")) f.add("stone name " + stone.get("name"));
            // stone is a neutral grey ~#7d7d7d
            int rgb = Integer.parseInt(stone.get("color").getAsString().substring(1), 16);
            int r = rgb >> 16 & 255, g = rgb >> 8 & 255, bl = rgb & 255;
            if (r < 100 || r > 150 || Math.abs(r - g) > 8 || Math.abs(r - bl) > 8) f.add("stone colour " + stone.get("color") + " is not a neutral grey");
            JsonObject grass = block(blocks, "minecraft:grass_block");
            if (grass == null || !grass.get("tint").getAsBoolean()) f.add("grass_block tint is not true");
            JsonObject leaves = block(blocks, "minecraft:oak_leaves");
            if (leaves == null || !leaves.get("tint").getAsBoolean()) f.add("oak_leaves tint is not true");
            JsonObject slab = block(blocks, "minecraft:oak_slab");
            if (slab == null || slab.get("cube").getAsBoolean()) f.add("oak_slab cube is not false");
            JsonObject stairs = block(blocks, "minecraft:oak_stairs");
            if (stairs == null || stairs.getAsJsonObject("props").getAsJsonArray("facing").size() != 4) f.add("oak_stairs facing values");
            if (stairs != null && !stairs.get("default").getAsString().contains("facing=north")) f.add("oak_stairs default " + stairs.get("default"));
            JsonObject glass = block(blocks, "minecraft:glass");
            if (glass == null || glass.get("cube").getAsBoolean()) f.add("glass cube should be false (not opaque)");
            JsonObject water = block(blocks, "minecraft:water");
            if (water == null || water.get("solid").getAsBoolean()) f.add("water solid should be false");
            if (water != null && !water.get("technical").getAsBoolean()) f.add("water should be technical (no item)");
            JsonObject torch = block(blocks, "minecraft:torch");
            if (torch == null || torch.get("top").getAsInt() < 0) f.add("torch has no tile (particle fallback)");
            JsonObject dirt = block(blocks, "minecraft:dirt");
            if (dirt != null) {
                int d = Integer.parseInt(dirt.get("color").getAsString().substring(1), 16);
                if (!((d >> 16 & 255) > (d >> 8 & 255) && (d >> 8 & 255) > (d & 255))) f.add("dirt colour " + dirt.get("color") + " is not brown");
            }
        }
        return f;
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("webbridge");
        String token = ClientConfig.INSTANCE.getWebBridgeToken();
        byte[] nbt = structure();
        String evil = "https://evil.example";
        String local = "http://localhost:5173";
        String saveUrl = "/api/schematic?name=" + SAVE_NAME;

        seq.run(() -> {
            try {
                Files.deleteIfExists(saveFile());
            } catch (IOException ignored) {
            }
            base = "http://127.0.0.1:" + WebBridge.port();
            SelfTest.log("    bridge at " + base);
        }).check("bridge-running", () -> WebBridge.port() > 0 ? List.of() : List.of("WebBridge is not listening"));

        // status
        phase(seq, "status", () -> call("status", "GET", "/api/status", null, "Origin", "https://app.example"), () -> {
            List<String> f = new ArrayList<>(expect("status", 200, "application/json; charset=utf-8"));
            if (!f.isEmpty()) return f;
            JsonObject s = json("status");
            SelfTest.log("    status: " + s);
            if (s.get("bridge").getAsInt() != 1) f.add("bridge != 1");
            if (!s.get("mod").getAsString().equals("shapewright")) f.add("mod " + s.get("mod"));
            if (!s.get("mc").getAsString().equals("1.21.1")) f.add("mc " + s.get("mc"));
            if (!s.get("loader").getAsString().equals("neoforge")) f.add("loader " + s.get("loader"));
            if (s.get("version").getAsString().isEmpty()) f.add("version empty");
            int registered = BuiltInRegistries.BLOCK.keySet().size();
            if (s.get("blocks").getAsInt() != registered) f.add("blocks " + s.get("blocks") + " != registry " + registered);
            long modded = BuiltInRegistries.BLOCK.keySet().stream().filter(k -> !k.getNamespace().equals("minecraft")).count();
            if (s.get("modded").getAsInt() != modded) f.add("modded " + s.get("modded") + " != " + modded);
            if (s.getAsJsonObject("namespaces").get("minecraft") == null) f.add("namespaces has no minecraft");
            if (!s.get("inWorld").getAsBoolean()) f.add("inWorld false in the scratch world");
            if (!header("status", "Access-Control-Allow-Origin").equals("https://app.example")) f.add("Allow-Origin not reflected: " + header("status", "Access-Control-Allow-Origin"));
            if (!header("status", "Vary").equals("Origin")) f.add("Vary " + header("status", "Vary"));
            return f;
        });

        // blocks?all=1 cold (first call builds the catalog on the game thread)
        phase(seq, "blocks-all", () -> call("blocksAll", "GET", "/api/blocks?all=1", null), () -> {
            if (DONE.get("blocksAll") != null && DONE.get("blocksAll").statusCode() == 200) {
                blocksAll = json("blocksAll").getAsJsonArray("blocks");
                SelfTest.log("    blocks?all=1 first call: " + MILLIS.get("blocksAll") + " ms, " + blocksAll.size() + " blocks, "
                        + DONE.get("blocksAll").body().length + " bytes");
            }
            return blocksAll == null ? List.of("no block list") : checkBlocks("blocksAll", blocksAll, true);
        });

        // atlas?all=1 cold (PNG built off-thread from the cached catalog)
        phase(seq, "atlas-all", () -> call("atlasAll", "GET", "/api/atlas.png?all=1", null),
                () -> blocksAll == null ? List.of("no block list") : checkAtlas("atlasAll", blocksAll, true));

        // modded-only list + atlas, and a warm repeat of the big one
        phase(seq, "modded-and-warm", () -> {
            call("blocksMod", "GET", "/api/blocks", null);
            call("atlasMod", "GET", "/api/atlas.png", null);
            call("blocksAllWarm", "GET", "/api/blocks?all=1", null);
        }, () -> {
            List<String> f = new ArrayList<>();
            if (DONE.get("blocksMod") != null && DONE.get("blocksMod").statusCode() == 200) blocksMod = json("blocksMod").getAsJsonArray("blocks");
            if (blocksMod == null) return List.of("no modded list");
            f.addAll(checkBlocks("blocksMod", blocksMod, false));
            f.addAll(checkAtlas("atlasMod", blocksMod, false));
            long expected = 0;
            for (JsonElement e : blocksAll) if (!e.getAsJsonObject().get("id").getAsString().startsWith("minecraft:")) expected++;
            if (blocksMod.size() != expected) f.add("modded list has " + blocksMod.size() + " blocks, the full list has " + expected + " non-minecraft ones");
            SelfTest.log("    modded blocks: " + blocksMod.size() + " (namespaces: " + json("blocksMod").size() + " keys); warm all=1: " + MILLIS.get("blocksAllWarm") + " ms");
            return f;
        });

        // 404, preflight, rejected uploads
        phase(seq, "errors-and-preflight", () -> {
            call("notFound", "GET", "/nope", null, "Origin", local);
            call("preflight", "OPTIONS", saveUrl, null, "Origin", "https://web.example", "Access-Control-Request-Method", "POST",
                    "Access-Control-Request-Private-Network", "true", "Access-Control-Request-Headers", "x-shapewright-token");
            call("postNoToken", "POST", saveUrl, nbt);
            call("postWrongToken", "POST", saveUrl, nbt, "X-Shapewright-Token", "wrong");
            call("postEvilOrigin", "POST", saveUrl, nbt, "X-Shapewright-Token", token, "Origin", evil);
            call("postGarbage", "POST", saveUrl, new byte[]{1, 2, 3, 4}, "X-Shapewright-Token", token);
            call("postNoName", "POST", "/api/schematic", nbt, "X-Shapewright-Token", token);
        }, () -> {
            List<String> f = new ArrayList<>();
            f.addAll(expect("notFound", 404, "application/json; charset=utf-8"));
            if (DONE.get("notFound") != null && !json("notFound").has("error")) f.add("404 body has no error");
            f.addAll(expect("preflight", 204, null));
            if (!header("preflight", "Access-Control-Allow-Private-Network").equals("true")) f.add("preflight lacks Allow-Private-Network: true");
            if (!header("preflight", "Access-Control-Allow-Origin").equals("https://web.example")) f.add("preflight Allow-Origin " + header("preflight", "Access-Control-Allow-Origin"));
            if (!header("preflight", "Access-Control-Allow-Methods").equals("GET, POST, OPTIONS")) f.add("preflight methods " + header("preflight", "Access-Control-Allow-Methods"));
            if (!header("preflight", "Access-Control-Allow-Headers").equals("Content-Type, X-Shapewright-Token")) f.add("preflight headers " + header("preflight", "Access-Control-Allow-Headers"));
            if (!header("preflight", "Access-Control-Max-Age").equals("600")) f.add("preflight max-age " + header("preflight", "Access-Control-Max-Age"));
            f.addAll(expect("postNoToken", 401, "application/json; charset=utf-8"));
            f.addAll(expect("postWrongToken", 401, "application/json; charset=utf-8"));
            f.addAll(expect("postEvilOrigin", 403, "application/json; charset=utf-8"));
            f.addAll(expect("postGarbage", 400, "application/json; charset=utf-8"));
            f.addAll(expect("postNoName", 400, "application/json; charset=utf-8"));
            if (Files.exists(saveFile())) f.add("a rejected upload still wrote the file");
            return f;
        });

        // accepted upload
        phase(seq, "upload", () -> call("post", "POST", saveUrl, nbt, "X-Shapewright-Token", token, "Origin", local), () -> {
            List<String> f = new ArrayList<>(expect("post", 200, "application/json; charset=utf-8"));
            if (!f.isEmpty()) return f;
            JsonObject o = json("post");
            SelfTest.log("    upload: " + o);
            if (!o.get("reloaded").getAsBoolean()) f.add("reloaded is false");
            String saved = o.get("saved").getAsString();
            if (!saved.endsWith("/" + SAVE_NAME + ".nbt")) f.add("saved path " + saved);
            Path file = Minecraft.getInstance().gameDirectory.toPath().resolve(saved);
            if (!Files.isRegularFile(file)) return List.of("saved file is missing: " + file);
            try {
                CompoundTag read = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                if (read.getList("blocks", 10).size() != 1) f.add("parsed NBT has no block");
                if (!read.contains("size")) f.add("parsed NBT has no size");
            } catch (IOException e) {
                f.add("saved file is not NBT: " + e);
            }
            if (!SchematicLibrary.list().contains(SAVE_NAME + ".nbt")) f.add("Shape Generator list does not contain " + SAVE_NAME + ".nbt: " + SchematicLibrary.list());
            if (SchematicLibrary.cells(SAVE_NAME + ".nbt").size() != 1) f.add("library reads " + SchematicLibrary.cells(SAVE_NAME + ".nbt").size() + " cells, wanted 1");
            return f;
        });

        // overwrite rules
        phase(seq, "overwrite", () -> {
            call("postAgain", "POST", saveUrl, nbt, "X-Shapewright-Token", token);
        }, () -> expect("postAgain", 409, "application/json; charset=utf-8"));
        phase(seq, "overwrite-flag", () -> call("postReplace", "POST", saveUrl + "&overwrite=1", nbt, "X-Shapewright-Token", token),
                () -> expect("postReplace", 200, "application/json; charset=utf-8"));

        seq.run(() -> {
            try {
                Files.deleteIfExists(saveFile());
            } catch (IOException ignored) {
            }
        });
        return seq;
    }
}
