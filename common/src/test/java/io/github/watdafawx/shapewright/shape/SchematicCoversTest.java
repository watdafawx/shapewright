package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The covers of Framed Blocks are read from Sponge schematics, at the offsets their blocks get. */
class SchematicCoversTest {

    private static CompoundTag entry(String id, int x, int y, int z) {
        CompoundTag e = new CompoundTag();
        e.putString("Id", id);
        e.putIntArray("Pos", new int[]{x, y, z});
        return e;
    }

    private static CompoundTag covered(CompoundTag into, String block) {
        CompoundTag state = new CompoundTag(), camo = new CompoundTag();
        state.putString("Name", block);
        camo.putString("type", "framedblocks:block");
        camo.put("state", state);
        into.put("camo", camo);
        return into;
    }

    private static CompoundTag root(ListTag entities) {
        CompoundTag root = new CompoundTag();
        root.putShort("Width", (short) 5);
        root.putShort("Height", (short) 3);
        root.putShort("Length", (short) 4);
        root.put("BlockEntities", entities);
        return root;
    }

    @Test
    void version2KeepsTheDataInTheEntry() {
        ListTag list = new ListTag();
        list.add(covered(entry("framedblocks:framed_tile", 0, 1, 3), "minecraft:smooth_quartz"));
        list.add(covered(entry("minecraft:chest", 1, 1, 1), "minecraft:stone")); // not a framed block
        list.add(entry("framedblocks:framed_tile", 2, 0, 0)); // no cover
        assertEquals(Map.of(new Cell(-2, 1, 1), "minecraft:smooth_quartz"), SchematicLibrary.coversIn(root(list)));
    }

    @Test
    void version3KeepsItUnderData() {
        ListTag list = new ListTag();
        CompoundTag e = entry("framedblocks:framed_tile", 4, 2, 0);
        e.put("Data", covered(new CompoundTag(), "minecraft:stone"));
        list.add(e);
        CompoundTag schematic = root(new ListTag()), blocks = new CompoundTag(), root = new CompoundTag();
        blocks.put("BlockEntities", list);
        schematic.put("Blocks", blocks);
        root.put("Schematic", schematic);
        assertEquals(Map.of(new Cell(2, 2, -2), "minecraft:stone"), SchematicLibrary.coversIn(root));
    }

    @Test
    void cablesAreReadByTheirItem() {
        ListTag list = new ListTag();
        CompoundTag e = entry("ae2:cable_bus", 1, 0, 2), cable = new CompoundTag();
        cable.putString("id", "ae2:orange_smart_dense_cable");
        e.put("cable", cable);
        list.add(e);
        list.add(entry("ae2:cable_bus", 2, 0, 2)); // parts only, no cable
        CompoundTag odd = entry("ae2:cable_bus", 3, 0, 2), part = new CompoundTag();
        part.putString("id", "minecraft:diamond_block"); // a file cannot name any item it likes
        odd.put("cable", part);
        list.add(odd);
        assertEquals(Map.of(new Cell(-1, 0, 0), "ae2:orange_smart_dense_cable"), SchematicLibrary.coversIn(root(list)));
    }
}
