package io.github.watdafawx.shapewright.webbridge;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The bridge's HTTP server: loopback only, JDK {@code HttpServer}, daemon threads. Knows nothing about
 * Minecraft; everything game-specific comes from a {@link Backend}.
 */
public final class BridgeServer {

    public static final int MAX_BODY = 32 * 1024 * 1024;

    /** An error that becomes a JSON response with this status. */
    public static final class BridgeException extends Exception {
        public final int status;

        public BridgeException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** What the server needs from the game. Methods may block (the server calls them off the game thread). */
    public interface Backend {
        /** The {@code /api/status} JSON. */
        String statusJson();

        /** Blocks + atlas for the flag; throws 503 when the game is busy. */
        CatalogData.View blocks(boolean all) throws BridgeException;

        String token();

        Collection<String> extraOrigins();

        /** Saves a structure file; returns the path relative to the game directory. */
        String saveSchematic(String baseName, byte[] body, boolean overwrite) throws BridgeException;

        void log(String message, Throwable error);
    }

    private final HttpServer http;
    private final ExecutorService pool;
    private final Backend backend;
    private final int port;
    private final AtomicBoolean loggedError = new AtomicBoolean();

    private BridgeServer(HttpServer http, ExecutorService pool, Backend backend, int port) {
        this.http = http;
        this.pool = pool;
        this.backend = backend;
        this.port = port;
    }

    public int port() {
        return port;
    }

    /**
     * Binds 127.0.0.1 on {@code preferredPort}, or one of the next {@code fallbacks} ports when busy.
     * Throws when none is free.
     */
    public static BridgeServer start(Backend backend, int preferredPort, int fallbacks) throws IOException {
        InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        IOException last = null;
        for (int i = 0; i <= fallbacks; i++) {
            int p = preferredPort + i;
            if (p > 65535) break;
            try {
                HttpServer http = HttpServer.create(new InetSocketAddress(loopback, p), 0);
                AtomicInteger n = new AtomicInteger();
                ThreadFactory tf = r -> {
                    Thread t = new Thread(r, "Shapewright-WebBridge-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                };
                ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 6, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64), tf);
                pool.allowCoreThreadTimeOut(true);
                BridgeServer server = new BridgeServer(http, pool, backend, p);
                http.createContext("/", server::handle);
                http.setExecutor(pool);
                http.start();
                return server;
            } catch (BindException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("no free port from " + preferredPort);
    }

    public void stop() {
        try {
            http.stop(0);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- request handling ----------------------------------------------------------------------

    private void handle(HttpExchange ex) throws IOException {
        try {
            String origin = ex.getRequestHeaders().getFirst("Origin");
            for (Map.Entry<String, String> h : BridgeUtil.corsHeaders(origin).entrySet())
                ex.getResponseHeaders().set(h.getKey(), h.getValue());

            if (!BridgeUtil.hostAllowed(ex.getRequestHeaders().getFirst("Host"))) {
                json(ex, 403, error("bad Host header"));
                return;
            }
            String method = ex.getRequestMethod();
            if (method.equals("OPTIONS")) {
                ex.sendResponseHeaders(204, -1);
                return;
            }
            String path = ex.getRequestURI().getPath();
            Map<String, String> query = BridgeUtil.parseQuery(ex.getRequestURI().getRawQuery());

            if (method.equals("GET") && path.equals("/api/status")) {
                json(ex, 200, backend.statusJson());
            } else if (method.equals("GET") && path.equals("/api/blocks")) {
                CatalogData.View view = backend.blocks(BridgeUtil.flag(query, "all"));
                send(ex, 200, "application/json; charset=utf-8", view.blocksJson);
            } else if (method.equals("GET") && path.equals("/api/atlas.png")) {
                CatalogData.View view = backend.blocks(BridgeUtil.flag(query, "all"));
                ex.getResponseHeaders().set("X-Atlas-Tile", String.valueOf(TilePacker.TILE));
                ex.getResponseHeaders().set("X-Atlas-Cols", String.valueOf(TilePacker.COLS));
                send(ex, 200, "image/png", view.atlasPng());
            } else if (method.equals("POST") && path.equals("/api/schematic")) {
                postSchematic(ex, origin, query);
            } else {
                json(ex, 404, error("not found"));
            }
        } catch (BridgeException e) {
            json(ex, e.status, error(e.getMessage()));
        } catch (Throwable t) {
            if (loggedError.compareAndSet(false, true)) backend.log("web bridge request failed", t);
            try {
                json(ex, 500, error("internal error"));
            } catch (Throwable ignored) {
                // response already started or connection gone
            }
        } finally {
            ex.close();
        }
    }

    private void postSchematic(HttpExchange ex, String origin, Map<String, String> query) throws IOException, BridgeException {
        if (!BridgeUtil.originAllowedForPost(origin, backend.extraOrigins()))
            throw new BridgeException(403, "origin not allowed; add it to webBridgeOrigins in the client config, or keep \"lan\" in that list for local-network pages");
        if (!BridgeUtil.tokenMatches(backend.token(), ex.getRequestHeaders().getFirst("X-Shapewright-Token")))
            throw new BridgeException(401, "missing or wrong X-Shapewright-Token");
        String name = BridgeUtil.sanitizeName(query.get("name"));
        if (name == null) throw new BridgeException(400, "missing or invalid name");
        String len = ex.getRequestHeaders().getFirst("Content-Length");
        if (len != null) {
            try {
                if (Long.parseLong(len.trim()) > MAX_BODY) throw new BridgeException(413, "body over 32 MB");
            } catch (NumberFormatException e) {
                throw new BridgeException(400, "bad Content-Length");
            }
        }
        byte[] body = readBody(ex.getRequestBody());
        if (body.length == 0) throw new BridgeException(400, "empty body");
        String saved = backend.saveSchematic(name, body, BridgeUtil.flag(query, "overwrite"));
        json(ex, 200, "{\"saved\":" + quote(saved) + ",\"reloaded\":true}");
    }

    private static byte[] readBody(InputStream in) throws IOException, BridgeException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BODY) throw new BridgeException(413, "body over 32 MB");
        }
        return out.toByteArray();
    }

    private static void json(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        }
    }

    static String error(String message) {
        return "{\"error\":" + quote(message) + "}";
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}
