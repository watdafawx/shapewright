package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.shape.SchematicLibrary.Entry;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The pure search, folder filter and text formatting of the schematic library screen (no Minecraft classes). */
public final class SchematicLibraryFilter {

    /** Folder filter value: every folder. */
    public static final String ALL = null;
    /** Folder filter value: files directly in a library folder. */
    public static final String LOOSE = "";

    private SchematicLibraryFilter() {}

    /** A folder with the number of schematics in it ({@link #LOOSE} for loose files). */
    public record FolderCount(String folder, int count) {}

    /** Lower case without accents, so "Café" is found by "cafe". */
    static String fold(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
    }

    /**
     * Entries whose name, folder and extension contain every word of {@code query} (any order,
     * case and accents ignored), limited to {@code folder} ({@link #ALL}, {@link #LOOSE} or a
     * folder name). The order is kept.
     */
    public static List<Entry> filter(List<Entry> entries, String query, String folder) {
        List<String> terms = new ArrayList<>();
        for (String w : fold(query == null ? "" : query).split("[\\s_]+")) if (!w.isEmpty()) terms.add(w);
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (folder != ALL && !e.folder().equals(folder)) continue;
            if (!terms.isEmpty()) {
                String hay = fold(e.name() + " " + e.folder() + " " + e.ext());
                boolean all = true;
                for (String t : terms) {
                    if (!hay.contains(t)) { all = false; break; }
                }
                if (!all) continue;
            }
            out.add(e);
        }
        return out;
    }

    /** Folders with their counts in the order they first appear (the library is sorted, loose files last). */
    public static List<FolderCount> folderCounts(List<Entry> entries) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Entry e : entries) counts.merge(e.folder(), 1, Integer::sum);
        List<FolderCount> out = new ArrayList<>();
        counts.forEach((f, c) -> out.add(new FolderCount(f, c)));
        return out;
    }

    /** The last part of a schematic's name: {@code Cabin.litematic} for {@code JP/Cabin pack/Cabin.litematic}. */
    public static String leafName(String name) {
        return name.substring(name.lastIndexOf('/') + 1);
    }

    /** File size like the web editor: {@code 812 B}, {@code 4.2 KB}, {@code 120 KB}, {@code 3.5 MB}. */
    public static String formatBytes(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024) return String.format(Locale.ROOT, "%." + (n < 10 * 1024 ? 1 : 0) + "f KB", n / 1024.0);
        return String.format(Locale.ROOT, "%." + (n < 10L * 1048576 ? 1 : 0) + "f MB", n / 1048576.0);
    }

    /** A count with thousands separators: {@code 1,234}. */
    public static String count(int n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    /** Index of the entry named {@code name} (case-insensitive, like the library), or -1. */
    public static int indexOf(List<Entry> entries, String name) {
        if (name == null || name.isEmpty()) return -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }
}
