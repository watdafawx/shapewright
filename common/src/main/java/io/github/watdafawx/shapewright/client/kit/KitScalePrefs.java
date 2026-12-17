package io.github.watdafawx.shapewright.client.kit;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;


/** Per-screen GUI scale for screens without a prefs class of their own: one properties file, one key per screen. Default 0 (Game). */
public final class KitScalePrefs {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Properties PROPS = new Properties();
    private static boolean loaded;

    private KitScalePrefs() {
    }

    private static Path file() {
        return Path.of("config", "shapewright-screen-scale.properties");
    }

    private static void load() {
        if (loaded)
            return;

        loaded = true;
        Path f = file();
        if (!Files.isRegularFile(f))
            return;

        try (Reader r = Files.newBufferedReader(f)) {
            PROPS.load(r);
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Could not read {}", f, ex);
        }
    }

    public static int get(String key) {
        load();
        try {
            return Math.max(-1, Math.min(8, Integer.parseInt(PROPS.getProperty(key, "0").trim())));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    public static void set(String key, int value) {
        load();
        PROPS.setProperty(key, Integer.toString(value));
        try {
            Files.createDirectories(file().getParent());
        } catch (IOException ex) {
            LOG.warn("Could not create {}", file().getParent(), ex);
        }
        try (Writer w = Files.newBufferedWriter(file())) {
            PROPS.store(w, "Shapewright: GUI scale per screen (0 = game, -1 = auto, n = fixed)");
        } catch (IOException ex) {
            LOG.warn("Could not write {}", file(), ex);
        }
    }
}
