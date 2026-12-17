package io.github.watdafawx.shapewright.client.kit;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Where one screen keeps its own GUI scale, so the {@link KitDisplayMenu} slider can read and write it without knowing whether
 * that is the client config (Spawn Ward), a prefs file (Workbench, hologram editors, ...) or the generic
 * {@link KitScalePrefs}. Saved values: {@code 0} = follow the game's scale, {@code -1} = Auto, {@code n >= 1} = fixed.
 */
public interface KitScaleBinding {
    int get();

    void set(int saved);

    /** The scale Auto picks for a window of this framebuffer size (the largest that still fits the screen comfortably). */
    int autoScale(int framebufferW, int framebufferH);

    /** The largest fixed scale the slider offers. */
    default int maxScale() {
        return 6;
    }

    @FunctionalInterface
    interface AutoFit {
        int apply(int framebufferW, int framebufferH);
    }

    static KitScaleBinding of(IntSupplier get, IntConsumer set, AutoFit auto, int max) {
        return new KitScaleBinding() {
            @Override
            public int get() {
                return get.getAsInt();
            }

            @Override
            public void set(int saved) {
                set.accept(saved);
            }

            @Override
            public int autoScale(int fbW, int fbH) {
                return auto.apply(fbW, fbH);
            }

            @Override
            public int maxScale() {
                return max;
            }
        };
    }

    /** A scale kept in {@link KitScalePrefs} under {@code key}; Auto fits a {@code fitW x fitH} GUI-pixel screen. Starts at Game. */
    static KitScaleBinding forScreen(String key, int fitW, int fitH) {
        return of(() -> KitScalePrefs.get(key), v -> KitScalePrefs.set(key, v),
                (w, h) -> io.github.watdafawx.shapewright.client.kit.KitScale.autoScale(w, h, fitW, fitH), 6);
    }
}
