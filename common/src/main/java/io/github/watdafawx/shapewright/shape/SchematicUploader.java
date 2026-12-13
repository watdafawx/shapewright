package io.github.watdafawx.shapewright.shape;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import io.github.watdafawx.shapewright.network.SchematicUploadC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;

import java.util.*;

/**
 * Client side: before a build that uses schematics, sends the ones this server has not got yet
 * (or that changed since), so it can build from files that only exist on this computer.
 * Singleplayer reads the same folders, so nothing is sent there.
 */
public final class SchematicUploader {

    private static Object connection;
    /** Per schematic name: the local file version already sent on this connection. */
    private static final Map<String, Long> sent = new HashMap<>();

    private SchematicUploader() {}

    /**
     * False (and a chat message) when the shape's sculpt cells are too long for one build packet. Checked for
     * singleplayer too: the packet codec refuses such a string.
     */
    public static boolean fitsPacket(ShapeParams params) {
        if (io.github.watdafawx.shapewright.network.ShapeParamsCodec.sculptChars(params)
                <= io.github.watdafawx.shapewright.network.ShapeParamsCodec.MAX_WIRE_SCULPT) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.translatable("shapewright.message.sculpt_too_big"), true);
        return false;
    }

    public static void ensure(ShapeParams params) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.hasSingleplayerServer() || mc.getConnection() == null) return;
        if (mc.getConnection() != connection) {
            connection = mc.getConnection();
            sent.clear();
        }
        for (String name : SchematicLibrary.namesIn(params)) {
            long version = SchematicLibrary.version(name);
            if (version == -1 || Objects.equals(sent.get(name), version)) continue;
            Map<Cell, String> blocks = SchematicLibrary.blocks(name);
            if (blocks == null) continue;
            byte[] data = SchematicTransfer.encode(blocks);
            if (data.length > SchematicTransfer.MAX_BYTES || blocks.size() > SchematicTransfer.MAX_BLOCKS) {
                if (mc.player != null) mc.player.displayClientMessage(
                        Component.translatable("shapewright.message.schematic_too_big", name), false);
                sent.put(name, version); // don't retry every click
                continue;
            }
            send(name, data);
            sent.put(name, version);
        }
    }

    /**
     * Sends packed blocks ({@link SchematicTransfer#encode}) to the server in pieces, under a name.
     *
     * @return their fingerprint
     */
    public static long send(String name, byte[] data) {
        long hash = SchematicTransfer.hash(data);
        int total = Math.max(1, (data.length + SchematicTransfer.CHUNK - 1) / SchematicTransfer.CHUNK);
        for (int i = 0; i < total; i++) {
            int from = i * SchematicTransfer.CHUNK;
            byte[] piece = Arrays.copyOfRange(data, from, Math.min(data.length, from + SchematicTransfer.CHUNK));
            Services.NETWORK.sendPayloadToServer(new SchematicUploadC2SPacket(name, hash, i, total, piece));
        }
        return hash;
    }
}
