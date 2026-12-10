package io.github.watdafawx.shapewright.compat.jei;

import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Puts the items a build is missing into JEI's bookmarks, so they stay on screen next to inventories and
 * terminals. Holds no JEI classes: {@link ShapewrightJeiPlugin} plugs in when JEI is installed.
 * <p>Only bookmarks added from here are ever removed again; the player's own stay.
 */
public final class JeiBookmarks {

    public interface Backend {
        boolean contains(Item item);
        /** @return false when JEI did not take it */
        boolean add(Item item);
        void remove(Item item);
    }

    /** What a click would do: bookmark {@code add} and drop {@code remove}. */
    public record Change(List<Item> add, List<Item> remove) {
        public boolean isEmpty() {
            return add.isEmpty() && remove.isEmpty();
        }
    }

    private static @Nullable Backend backend;
    private static final Set<Item> ours = new LinkedHashSet<>();

    private JeiBookmarks() {}

    public static void setBackend(@Nullable Backend value) {
        backend = value;
        if (value == null) ours.clear();
    }

    public static boolean isAvailable() {
        return backend != null;
    }

    /** What it takes to make the bookmarks added from here match what is missing now. */
    public static Change pending(List<Item> missing) {
        if (backend == null) return new Change(List.of(), List.of());
        List<Item> add = new ArrayList<>();
        for (Item item : missing) {
            if (!backend.contains(item)) add.add(item);
        }
        Set<Item> stillMissing = Set.copyOf(missing);
        List<Item> remove = new ArrayList<>();
        for (Item item : ours) {
            if (!stillMissing.contains(item) && backend.contains(item)) remove.add(item);
        }
        return new Change(add, remove);
    }

    /** The bookmarks added from here that JEI still has. */
    public static List<Item> added() {
        if (backend == null) return List.of();
        return ours.stream().filter(backend::contains).toList();
    }

    public static void apply(Change change) {
        if (backend == null) return;
        for (Item item : change.remove()) {
            backend.remove(item);
            ours.remove(item);
        }
        for (Item item : change.add()) {
            if (backend.add(item)) ours.add(item);
        }
    }
}
