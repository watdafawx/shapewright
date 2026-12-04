package io.github.watdafawx.shapewright.webbridge;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.config.ClientConfig;

import java.io.IOException;

/**
 * The client-only web bridge: a loopback HTTP server the Shapewright web app uses to read this game's
 * block registry and send it schematics. Never started on a dedicated server (only the loaders' client
 * init calls {@link #start}).
 */
public final class WebBridge {

    private static final int FALLBACK_PORTS = 5;

    private static BridgeServer server;
    private static String loader = "unknown";
    private static String modVersion = "unknown";
    private static boolean shutdownHook;
    /** The configured port the running server was started for (it may be bound to a fallback). */
    private static int startedFor = -1;

    private WebBridge() {}

    /** Called once from the loader's client init. Starts the server unless the config disables it. */
    public static synchronized void start(String loaderName, String version) {
        loader = loaderName;
        modVersion = version;
        if (!shutdownHook) {
            shutdownHook = true;
            Runtime.getRuntime().addShutdownHook(new Thread(WebBridge::stop, "Shapewright-WebBridge-Shutdown"));
        }
        applyConfig();
    }

    /** Starts, stops or moves the server so it matches the client config. */
    public static synchronized void applyConfig() {
        ClientConfig cfg = ClientConfig.INSTANCE;
        if (!cfg.isWebBridgeEnabled()) {
            stop();
            return;
        }
        if (server != null && startedFor == cfg.getWebBridgePort()) return;
        stop();
        // Created on a daemon thread so the JDK server's dispatcher thread is a daemon too
        BridgeServer[] started = new BridgeServer[1];
        Thread starter = new Thread(() -> {
            try {
                started[0] = BridgeServer.start(new ClientBackend(loader, modVersion), cfg.getWebBridgePort(), FALLBACK_PORTS);
            } catch (IOException | RuntimeException e) {
                Constants.LOG.warn("[WebBridge] could not start on 127.0.0.1:{}: {}", cfg.getWebBridgePort(), e.toString());
            }
        }, "Shapewright-WebBridge-Start");
        starter.setDaemon(true);
        starter.start();
        try {
            starter.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        server = started[0];
        startedFor = cfg.getWebBridgePort();
        if (server != null) {
            Constants.LOG.info("[WebBridge] listening on http://127.0.0.1:{}", server.port());
        }
    }

    public static synchronized void stop() {
        if (server != null) {
            server.stop();
            Constants.LOG.info("[WebBridge] stopped");
            server = null;
        }
    }

    /** The port in use, or -1 when not running. */
    public static synchronized int port() {
        return server == null ? -1 : server.port();
    }

    public static synchronized boolean running() {
        return server != null;
    }
}
