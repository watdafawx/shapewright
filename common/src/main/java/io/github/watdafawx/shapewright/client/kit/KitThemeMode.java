package io.github.watdafawx.shapewright.client.kit;

/** Which look the kit wears. {@code AUTO} follows the AE2 resource pack (dark when AE2 is absent). */
public enum KitThemeMode {
    AUTO,
    LIGHT,
    DARK;

    public static KitThemeMode parse(String id) {
        if (id != null) {
            for (KitThemeMode m : values()) if (m.name().equalsIgnoreCase(id.strip())) return m;
        }
        return AUTO;
    }
}
