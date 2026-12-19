package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.Constants;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Saved Surface Designer work: next to the schematic {@code <name>.schem} that gets built lies {@code <name>.surface.json}, the
 * {@link SurfaceRecipe} it was made from, so the design can be opened and changed again.
 */
public final class SurfaceDesigns {

    public static final String EXT = ".surface.json";
    public static final String SCHEMATIC_EXT = ".schem";

    /** Designs that were closed or replaced without saving. */
    public static final Path HISTORY = Path.of("config", Constants.MOD_ID, "surface_history");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    private SurfaceDesigns() {}

    /** The folder the designer saves in. */
    public static Path folder() {
        return SchematicLibrary.FOLDERS.getFirst();
    }

    private static Path file(Path folder, String name) {
        return folder.resolve(name + EXT);
    }

    /** Whether the schematic called {@code name} has an editable design next to it. */
    public static boolean exists(@Nullable String name) {
        return name != null && !name.isEmpty() && SchematicWriter.safeName(name).equals(name) && Files.isRegularFile(file(folder(), name));
    }

    /** A saved design, for lists. */
    public record Saved(String name, boolean favorite, long modified) {}

    /** The saved designs: favorites first, then the ones changed last. */
    public static List<Saved> list(Path folder) {
        if (!Files.isDirectory(folder)) return List.of();
        List<Saved> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path p : files.toList()) {
                String n = p.getFileName().toString();
                if (!n.endsWith(EXT)) continue;
                String name = n.substring(0, n.length() - EXT.length());
                try {
                    out.add(new Saved(name, load(folder, name).favorite, Files.getLastModifiedTime(p).toMillis()));
                } catch (IOException e) {
                    Constants.LOG.warn("[Shapewright] Skipping unreadable surface design {}", p, e);
                }
            }
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot list surface designs in {}", folder, e);
        }
        out.sort(Comparator.comparing((Saved s) -> !s.favorite()).thenComparing(s -> -s.modified()).thenComparing(Saved::name));
        return out;
    }

    /** Keeps a design that was left without saving, as {@code <time>_<name>}; only the newest {@code max} stay. */
    public static void remember(Path folder, String name, SurfaceRecipe recipe, int max) throws IOException {
        List<String> had = history(folder);
        for (String h : had) {
            try {
                if (load(folder, h).equals(recipe)) return;
            } catch (IOException ignored) {
                // Unreadable: pruned like any other when it is old
            }
        }
        save(folder, LocalDateTime.now().format(STAMP) + "_" + name, recipe);
        List<String> now = history(folder);
        for (int i = max; i < now.size(); i++) Files.deleteIfExists(file(folder, now.get(i)));
    }

    /** Names of the remembered designs, newest first. */
    public static List<String> history(Path folder) {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(EXT))
                    .map(n -> n.substring(0, n.length() - EXT.length())).sorted(Comparator.reverseOrder()).toList();
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot list surface designs in {}", folder, e);
            return List.of();
        }
    }

    /** Reads a saved design; throws {@link IOException} when it is missing or damaged. */
    public static SurfaceRecipe load(Path folder, String name) throws IOException {
        String json = Files.readString(file(folder, name));
        try {
            return SurfaceRecipe.fromJson(json);
        } catch (RuntimeException e) {
            throw new IOException("Cannot read " + name + EXT, e);
        }
    }

    /** Writes the recipe whole or not at all, so a crash cannot leave half a design. */
    public static void save(Path folder, String name, SurfaceRecipe recipe) throws IOException {
        Files.createDirectories(folder);
        Path tmp = folder.resolve(name + EXT + ".tmp");
        Files.writeString(tmp, recipe.toJson());
        Files.move(tmp, file(folder, name), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * The name to save under without replacing other work: {@code wanted} when it is free, is the design being edited
     * ({@code own}) or already holds this very recipe; else {@code wanted_2}, {@code wanted_3}...
     */
    public static String freeName(Path folder, String wanted, @Nullable String own, SurfaceRecipe recipe) {
        for (int n = 1; ; n++) {
            String name = n == 1 ? wanted : wanted + "_" + n;
            if (name.equals(own)) return name;
            boolean saved = Files.exists(file(folder, name));
            if (!saved && !Files.exists(folder.resolve(name + SCHEMATIC_EXT))) return name;
            if (saved) {
                try {
                    if (load(folder, name).equals(recipe)) return name;
                } catch (IOException ignored) {
                    // Damaged: not ours to replace
                }
            }
        }
    }
}
