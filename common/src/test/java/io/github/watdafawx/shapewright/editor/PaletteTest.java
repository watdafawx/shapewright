package io.github.watdafawx.shapewright.editor;

import org.junit.jupiter.api.Test;
import io.github.watdafawx.shapewright.network.EditorEditC2SPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import java.util.Collections;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaletteTest {
    @Test
    void namesIncludeModdedFamiliesAndTheirParts() {
        assertEquals("oak", Palette.familyName("stripped_oak_log"));
        assertEquals("dark_oak", Palette.familyName("dark_oak_wall_hanging_sign"));
        assertEquals("maple", Palette.familyName("maple_planks"));
        assertEquals("limestone", Palette.familyName("limestone_brick_stairs"));
        assertEquals("limestone", Palette.familyName("limestone_bricks"));
        assertEquals("granite", Palette.familyName("granite"));
    }

    @Test
    void paletteSurvivesRequestCopiesAndPacket() {
        Palette palette = new Palette(List.of(new Palette.Pair(ResourceLocation.parse("example:maple_stairs"),
                ResourceLocation.parse("other:walnut_stairs"))));
        EditRequest request = EditRequest.palette(new BlockBox(BlockPos.ZERO, new BlockPos(3, 4, 5)), palette)
                .withSelection(8).withMix(Mix.NONE).withMask(Mask.NONE);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            EditorEditC2SPacket.STREAM_CODEC.encode(buf, new EditorEditC2SPacket(request));
            assertEquals(request, EditorEditC2SPacket.STREAM_CODEC.decode(buf).request());
        } finally { buf.release(); }
    }

    @Test
    void oversizedPaletteIsRejectedBeforeReadingItsEntries() {
        Palette.Pair pair = new Palette.Pair(ResourceLocation.parse("minecraft:stone"), ResourceLocation.parse("minecraft:dirt"));
        assertThrows(IllegalArgumentException.class, () -> new Palette(Collections.nCopies(Palette.MOST + 1, pair)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(Palette.MOST + 1);
            assertThrows(IllegalArgumentException.class, () -> Palette.read(buf));
        } finally { buf.release(); }
    }
}
