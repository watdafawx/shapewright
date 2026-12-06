package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.network.ShapeParamsCodec;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SchematicConvertAndSubstituteTest {

    @Test
    void substitutionsNormalizeAndRoundTripThroughJsonAndWireCodec() {
        ShapeParams params = ShapeParams.defaults(ShapeType.SCHEMATIC)
                .withSchematic("houses/cabin")
                .withSubstitution("minecraft:oak_planks", "minecraft:spruce_planks")
                .withSubstitution("minecraft:cobblestone", "minecraft:stone_bricks")
                .withSubstitution("minecraft:stone", "minecraft:stone"); // identity dropped

        assertEquals(Map.of(
                "minecraft:cobblestone", "minecraft:stone_bricks",
                "minecraft:oak_planks", "minecraft:spruce_planks"),
                params.substitutions());

        // Removing a substitution via null or empty string
        ShapeParams removed = params.withSubstitution("minecraft:cobblestone", null);
        assertEquals(Map.of("minecraft:oak_planks", "minecraft:spruce_planks"), removed.substitutions());

        ShapeParams fromJson = ShapeTemplateStorage.fromJson(ShapeTemplateStorage.toJson(params));
        assertNotNull(fromJson);
        assertEquals(params.substitutions(), fromJson.substitutions());

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShapeParamsCodec.write(buf, params);
        ShapeParams fromWire = ShapeParamsCodec.read(buf);
        assertNotNull(fromWire);
        assertEquals(params.substitutions(), fromWire.substitutions());
    }

    @Test
    void emptySubstitutionsOmittedFromJsonAndWire() {
        ShapeParams plain = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("tower");
        assertTrue(plain.substitutions().isEmpty());
        assertFalse(ShapeTemplateStorage.toJson(plain).has("substitutions"));

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShapeParamsCodec.write(buf, plain);
        ShapeParams fromWire = ShapeParamsCodec.read(buf);
        assertNotNull(fromWire);
        assertTrue(fromWire.substitutions().isEmpty());
    }
}
