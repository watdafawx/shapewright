package io.github.watdafawx.shapewright.living;

/**
 * A door or window cut into a wall. It is stored as a distance along the wall's path, so it moves with
 * the wall when the wall is bent or stretched.
 *
 * @param at blocks along {@link LivingPath} to the opening's middle
 */
public record Opening(Type type, float at) {

    /** Saved by name; order is free. {@code width}/{@code height} in blocks, {@code sill} = blocks above the base. */
    public enum Type {
        WINDOW(1, 2, 1),
        ARCHED_WINDOW(3, 3, 1),
        ROUND_WINDOW(3, 3, 1),
        DOOR(1, 2, 0),
        ARCHWAY(3, 3, 0);

        public final int width, height, sill;

        Type(int width, int height, int sill) {
            this.width = width;
            this.height = height;
            this.sill = sill;
        }

        public String translationKey() {
            return "shapewright.living.opening." + name().toLowerCase(java.util.Locale.ROOT);
        }

        public static Type byName(String name) {
            for (Type t : values()) if (t.name().equals(name)) return t;
            return WINDOW;
        }
    }
}
