package io.github.watdafawx.shapewright.drones.client;

import io.github.watdafawx.shapewright.drones.network.BlueprintUploadPacket;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;

/** Client: sends a schematic file to the server in small pieces (see {@link BlueprintUploadPacket}). */
public final class BlueprintUploader {

    private BlueprintUploader() {}

    public static void upload(BlockPos stationPos, String fileName, byte[] data) {
        // The server answers an accepted upload with this file's fingerprint: remembering it now means no download back.
        io.github.watdafawx.shapewright.drones.network.BlueprintDownloads.remember(data);
        int size = DroneSecurity.UPLOAD_CHUNK_BYTES;
        int count = Math.max(1, (data.length + size - 1) / size);
        int uploadId = ThreadLocalRandom.current().nextInt();
        for (int i = 0; i < count; i++) {
            byte[] piece = Arrays.copyOfRange(data, i * size, Math.min(data.length, (i + 1) * size));
            PacketDistributor.sendToServer(new BlueprintUploadPacket(stationPos, uploadId, i, count, data.length, fileName, piece));
        }
    }
}
