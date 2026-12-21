package io.github.watdafawx.shapewright.drones.network;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public class DroneNetwork {

    @SubscribeEvent
    public static void register(final RegisterPayloadHandlersEvent event) {
        // Bump when any payload format changes, so mismatched client/server versions are refused at login.
        final PayloadRegistrar registrar = event.registrar("15");
        registrar.playToServer(CraftMaterialPacket.TYPE, CraftMaterialPacket.CODEC, CraftMaterialPacket::handle);
        registrar.playToClient(ArrayFlightPacket.TYPE, ArrayFlightPacket.CODEC, ArrayFlightPacket::handle);
        registrar.playToServer(RemoteStation.TYPE, RemoteStation.CODEC, RemoteStation::handle);
        registrar.playToClient(RemoteStation.View.TYPE, RemoteStation.View.CODEC, RemoteStation.View::handle);

        // Client -> Server: build another block where the schematic wants one this game doesn't have
        registrar.playToServer(
            ReplaceBlockPacket.TYPE,
            ReplaceBlockPacket.CODEC,
            ReplaceBlockPacket::handle
        );

        // Client -> Server: build without a missing material
        registrar.playToServer(
            SkipMaterialPacket.TYPE,
            SkipMaterialPacket.CODEC,
            SkipMaterialPacket::handle
        );

        // Client -> Server: an acceleration card in or out of a station
        registrar.playToServer(
            StationCardPacket.TYPE,
            StationCardPacket.CODEC,
            StationCardPacket::handle
        );

        // Client -> Server: stop build / change access / request the materials list
        registrar.playToServer(
            StationActionPacket.TYPE,
            StationActionPacket.CODEC,
            StationActionPacket::handle
        );

        // Server -> Client: materials list for the station GUI
        registrar.playToClient(
            MaterialsPacket.TYPE,
            MaterialsPacket.CODEC,
            MaterialsPacket::handle
        );

        // Client -> Server: a schematic upload, in pieces
        registrar.playToServer(
            BlueprintUploadPacket.TYPE,
            BlueprintUploadPacket.CODEC,
            BlueprintTransfers::handleUpload
        );

        // Server -> Client: a station's schematic fingerprint; the client asks for the file only if it doesn't have it
        registrar.playToClient(
            BlueprintOfferPacket.TYPE,
            BlueprintOfferPacket.CODEC,
            BlueprintOfferPacket::handle
        );

        // Client -> Server: please send the schematic you offered
        registrar.playToServer(
            BlueprintRequestPacket.TYPE,
            BlueprintRequestPacket.CODEC,
            BlueprintRequestPacket::handle
        );

        // Server -> Client: a station's schematic, in pieces
        registrar.playToClient(
            BlueprintDataPacket.TYPE,
            BlueprintDataPacket.CODEC,
            BlueprintDataPacket::handle
        );

        // Client -> Server: start a build, or resume a paused one
        registrar.playToServer(
            StartBuildPacket.TYPE,
            StartBuildPacket.CODEC,
            StartBuildHandler::handle
        );

        // Client -> Server: show/hide the shared preview wireframe
        registrar.playToServer(
            SetPreviewPacket.TYPE,
            SetPreviewPacket.CODEC,
            SetPreviewPacket::handle
        );

        // Client -> Server: move/turn the schematic (Architect's Wand tool bar)
        registrar.playToServer(
            PlaceBlueprintPacket.TYPE,
            PlaceBlueprintPacket.CODEC,
            PlaceBlueprintPacket::handle
        );

        // Server -> Client: one tiny packet per drone launch; clients animate the flight themselves
        registrar.playToClient(
            DroneLaunchPacket.TYPE,
            DroneLaunchPacket.CODEC,
            DroneLaunchPacket::handle
        );
    }
}