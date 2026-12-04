package io.github.watdafawx.shapewright.webbridge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/** Real loopback HTTP against {@link BridgeServer} with a fake game backend. */
class BridgeServerTest {

    private static final String TOKEN = "tok-123456789";
    private static final Map<String, byte[]> saved = new ConcurrentHashMap<>();
    private static BridgeServer server;
    private static String base;
    private static final HttpClient http = HttpClient.newHttpClient();

    private static final CatalogData DATA = new CatalogData(List.of(
            new CatalogData.Entry("mymod:thing", "Thing", 0x123456, true, true, false, true, false, 0, 0, 0, Map.of(), "mymod:thing")),
            List.of(new int[256]));

    private static final BridgeServer.Backend BACKEND = new BridgeServer.Backend() {
        @Override public String statusJson() { return "{\"bridge\":1,\"mod\":\"shapewright\"}"; }
        @Override public CatalogData.View blocks(boolean all) throws BridgeServer.BridgeException {
            if (System.getProperty("bridge.test.busy") != null) throw new BridgeServer.BridgeException(503, "game busy");
            return DATA.view(all);
        }
        @Override public String token() { return TOKEN; }
        @Override public Collection<String> extraOrigins() { return Set.of("https://web.example"); }
        @Override public String saveSchematic(String name, byte[] body, boolean overwrite) throws BridgeServer.BridgeException {
            if (saved.containsKey(name) && !overwrite) throw new BridgeServer.BridgeException(409, "exists");
            saved.put(name, body);
            return "config/shapewright/schematics/" + name + ".nbt";
        }
        @Override public void log(String message, Throwable error) {}
    };

    @BeforeAll
    static void start() throws Exception {
        server = BridgeServer.start(BACKEND, 47900, 20);
        base = "http://127.0.0.1:" + server.port();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static HttpResponse<byte[]> send(HttpRequest.Builder b) throws Exception {
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static JsonObject json(HttpResponse<byte[]> r) {
        return JsonParser.parseString(new String(r.body(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void statusHasCorsAndJsonContentType() throws Exception {
        var r = send(HttpRequest.newBuilder(URI.create(base + "/api/status")).header("Origin", "https://anywhere.example"));
        assertEquals(200, r.statusCode());
        assertEquals("application/json; charset=utf-8", r.headers().firstValue("Content-Type").orElse(""));
        assertEquals("https://anywhere.example", r.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertEquals("true", r.headers().firstValue("Access-Control-Allow-Private-Network").orElse(""));
        assertEquals("Origin", r.headers().firstValue("Vary").orElse(""));
        assertEquals(1, json(r).get("bridge").getAsInt());
    }

    @Test
    void preflightIs204WithPrivateNetworkHeader() throws Exception {
        var r = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=x"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://web.example")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Private-Network", "true"));
        assertEquals(204, r.statusCode());
        assertEquals("true", r.headers().firstValue("Access-Control-Allow-Private-Network").orElse(""));
        assertEquals("https://web.example", r.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertEquals("600", r.headers().firstValue("Access-Control-Max-Age").orElse(""));
        assertTrue(r.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("X-Shapewright-Token"));
    }

    @Test
    void blocksAndAtlasEndpoints() throws Exception {
        var blocks = send(HttpRequest.newBuilder(URI.create(base + "/api/blocks?all=1")));
        assertEquals(200, blocks.statusCode());
        assertEquals(1, json(blocks).getAsJsonArray("blocks").size());
        var atlas = send(HttpRequest.newBuilder(URI.create(base + "/api/atlas.png?all=1")));
        assertEquals(200, atlas.statusCode());
        assertEquals("image/png", atlas.headers().firstValue("Content-Type").orElse(""));
        assertEquals("16", atlas.headers().firstValue("X-Atlas-Tile").orElse(""));
        assertEquals("32", atlas.headers().firstValue("X-Atlas-Cols").orElse(""));
        assertEquals((byte) 0x89, atlas.body()[0]);
    }

    @Test
    void unknownPathsAre404Json() throws Exception {
        var r = send(HttpRequest.newBuilder(URI.create(base + "/nope")));
        assertEquals(404, r.statusCode());
        assertTrue(json(r).has("error"));
        assertEquals(404, send(HttpRequest.newBuilder(URI.create(base + "/api/status")).POST(HttpRequest.BodyPublishers.noBody())).statusCode());
    }

    @Test
    void postNeedsTokenAndAllowedOrigin() throws Exception {
        byte[] body = {1, 2, 3};
        var noToken = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=a")).POST(HttpRequest.BodyPublishers.ofByteArray(body)));
        assertEquals(401, noToken.statusCode());
        var wrongToken = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=a")).header("X-Shapewright-Token", "nope")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)));
        assertEquals(401, wrongToken.statusCode());
        var badOrigin = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=a")).header("X-Shapewright-Token", TOKEN)
                .header("Origin", "https://evil.example").POST(HttpRequest.BodyPublishers.ofByteArray(body)));
        assertEquals(403, badOrigin.statusCode());
        assertEquals("https://evil.example", badOrigin.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertFalse(saved.containsKey("a"));
    }

    @Test
    void postSavesSanitizedNameAndRefusesOverwrite() throws Exception {
        var ok = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=My%20Tower%2F..%2Fx.nbt")).header("X-Shapewright-Token", TOKEN)
                .header("Origin", "https://web.example").POST(HttpRequest.BodyPublishers.ofByteArray(new byte[]{9, 9})));
        assertEquals(200, ok.statusCode());
        JsonObject o = json(ok);
        assertEquals("config/shapewright/schematics/x.nbt", o.get("saved").getAsString());
        assertTrue(o.get("reloaded").getAsBoolean());
        assertArrayEquals(new byte[]{9, 9}, saved.get("x"));

        var again = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=x")).header("X-Shapewright-Token", TOKEN)
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[]{7})));
        assertEquals(409, again.statusCode());
        assertArrayEquals(new byte[]{9, 9}, saved.get("x"));

        var replace = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=x&overwrite=1")).header("X-Shapewright-Token", TOKEN)
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[]{7})));
        assertEquals(200, replace.statusCode());
        assertArrayEquals(new byte[]{7}, saved.get("x"));
    }

    @Test
    void postRejectsMissingNameAndEmptyBody() throws Exception {
        var noName = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic")).header("X-Shapewright-Token", TOKEN)
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[]{1})));
        assertEquals(400, noName.statusCode());
        var empty = send(HttpRequest.newBuilder(URI.create(base + "/api/schematic?name=e")).header("X-Shapewright-Token", TOKEN)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertEquals(400, empty.statusCode());
    }

    @Test
    void gameBusyIs503Json() throws Exception {
        System.setProperty("bridge.test.busy", "1");
        try {
            var r = send(HttpRequest.newBuilder(URI.create(base + "/api/blocks")));
            assertEquals(503, r.statusCode());
            assertEquals("game busy", json(r).get("error").getAsString());
        } finally {
            System.clearProperty("bridge.test.busy");
        }
    }

    @Test
    void secondServerFallsBackToNextPort() throws Exception {
        BridgeServer other = BridgeServer.start(BACKEND, server.port(), 5);
        try {
            assertTrue(other.port() > server.port() && other.port() <= server.port() + 5);
        } finally {
            other.stop();
        }
    }

    @Test
    void bindsLoopbackOnly() throws Exception {
        // the server must not answer on a non-loopback address of this machine
        for (var nic : java.net.NetworkInterface.networkInterfaces().toList()) {
            for (var addr : nic.inetAddresses().toList()) {
                if (addr.isLoopbackAddress() || addr instanceof java.net.Inet6Address || addr.isLinkLocalAddress()) continue;
                try (var s = new java.net.Socket()) {
                    assertThrows(java.io.IOException.class,
                            () -> s.connect(new java.net.InetSocketAddress(addr, server.port()), 500), "reachable on " + addr);
                }
                return;
            }
        }
    }
}
