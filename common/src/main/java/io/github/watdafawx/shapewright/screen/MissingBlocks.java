package io.github.watdafawx.shapewright.screen;

/** Naming a block this game doesn't have, and finding one to build instead. */
public final class MissingBlocks {

    private MissingBlocks() {}

    /** "minecraft:pale_oak_trapdoor" as "Pale Oak Trapdoor": this game has no name for it. */
    public static String name(String id) {
        StringBuilder name = new StringBuilder();
        for (String word : id.substring(id.indexOf(':') + 1).split("[_ ]")) {
            if (word.isEmpty()) continue;
            if (!name.isEmpty()) name.append(' ');
            name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return name.toString();
    }

    /** The block picker's first search: the same shape of block (every trapdoor for a missing one), else everything. */
    public static String search(String id) {
        for (String shape : new String[]{"stairs", "slab", "fence_gate", "fence", "wall_hanging_sign", "hanging_sign", "wall_sign",
                "sign", "trapdoor", "door", "button", "pressure_plate", "log", "wood", "planks", "leaves", "sapling", "carpet", "wall"}) {
            if (id.endsWith("_" + shape)) return shape.replace("wall_", "");
        }
        return "";
    }
}
