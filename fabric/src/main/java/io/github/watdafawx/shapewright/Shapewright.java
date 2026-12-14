package io.github.watdafawx.shapewright;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import io.github.watdafawx.shapewright.menu.ModMenus;
import net.minecraft.server.level.ServerPlayer;
import io.github.watdafawx.shapewright.modifier.ModifierServerStorage;
import io.github.watdafawx.shapewright.network.BreakBuildModePacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.PlaceBuildModePacket;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.network.RedoPacket;
import io.github.watdafawx.shapewright.network.UpdateModifiersC2SPacket;
import io.github.watdafawx.shapewright.network.SyncModifiersS2CPacket;
import io.github.watdafawx.shapewright.network.UpdateServerConfigC2SPacket;
import io.github.watdafawx.shapewright.network.SyncServerConfigS2CPacket;
import io.github.watdafawx.shapewright.network.QueryAE2CountC2SPacket;
import io.github.watdafawx.shapewright.network.SyncAE2CountS2CPacket;
import io.github.watdafawx.shapewright.network.BuildModeHintC2SPacket;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.config.ServerConfigStorage;
import io.github.watdafawx.shapewright.config.WelcomeMessageStorage;
import io.github.watdafawx.shapewright.config.BuildModeHintStorage;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import io.github.watdafawx.shapewright.item.RandomizerToolItem;
import io.github.watdafawx.shapewright.item.WrightHammerItem;
import io.github.watdafawx.shapewright.living.net.LivingActionC2S;
import io.github.watdafawx.shapewright.living.net.LivingCrumbleS2C;
import io.github.watdafawx.shapewright.living.net.LivingStatusS2C;
import io.github.watdafawx.shapewright.living.net.LivingStockS2C;
import io.github.watdafawx.shapewright.living.net.LivingSyncS2C;
import io.github.watdafawx.shapewright.living.server.LivingServer;

public class Shapewright implements ModInitializer {

    @Override
    public void onInitialize() {
        Constants.LOG.info("Hello Fabric world!");

        Item randomizerTool = Registry.register(BuiltInRegistries.ITEM,
                ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "randomizer_tool"),
                new RandomizerToolItem(new Item.Properties().stacksTo(1)));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> entries.accept(randomizerTool));
        Item wrightHammer = Registry.register(BuiltInRegistries.ITEM,
                ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "wright_hammer"),
                new WrightHammerItem(new Item.Properties().stacksTo(1)));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> entries.accept(wrightHammer));
        Registry.register(BuiltInRegistries.MENU,
                ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "randomizer"), ModMenus.RANDOMIZER);

        // Register C2S packets
        PayloadTypeRegistry.playC2S().register(PlaceBuildModePacket.TYPE, PlaceBuildModePacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(BreakBuildModePacket.TYPE, BreakBuildModePacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(UndoPacket.TYPE, UndoPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(RedoPacket.TYPE, RedoPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.SchematicUploadC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.SchematicUploadC2SPacket.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.SchematicUploadC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleSchematicUpload(payload, context.player())));
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.ClipboardC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.ClipboardC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(io.github.watdafawx.shapewright.network.ClipboardResultS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.ClipboardResultS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(io.github.watdafawx.shapewright.network.HudMessageS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.HudMessageS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.UndoHistoryC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.UndoHistoryC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(io.github.watdafawx.shapewright.network.UndoHistoryS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.UndoHistoryS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(UpdateModifiersC2SPacket.TYPE, UpdateModifiersC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(UpdateServerConfigC2SPacket.TYPE, UpdateServerConfigC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(QueryAE2CountC2SPacket.TYPE, QueryAE2CountC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(BuildModeHintC2SPacket.TYPE, BuildModeHintC2SPacket.STREAM_CODEC);

        // World editor
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorEditC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorEditC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorCopyC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorCopyC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorPasteC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorPasteC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorRegenC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorRegenC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorScatterC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorScatterC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorPathC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorPathC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorMoveC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorMoveC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorStopC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorStopC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(io.github.watdafawx.shapewright.network.EditorGotoC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorGotoC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(io.github.watdafawx.shapewright.network.EditorStatusS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.EditorStatusS2CPacket.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorEditC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleEdit(payload.request(), context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleStroke(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorSelectionC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleSelection(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorCopyC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleCopy(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorPasteC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handlePaste(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorRegenC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleRegen(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleBiome(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleBiomeStroke(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorScatterC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleScatter(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorSymmetryC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleSymmetry(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorPathC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handlePath(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorMoveC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleMove(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorStopC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleStop(context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.EditorGotoC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> io.github.watdafawx.shapewright.editor.server.EditorServer.handleGoto(payload, context.player())));

        // Register S2C packets
        PayloadTypeRegistry.playS2C().register(SyncModifiersS2CPacket.TYPE, SyncModifiersS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(SyncServerConfigS2CPacket.TYPE, SyncServerConfigS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(SyncAE2CountS2CPacket.TYPE, SyncAE2CountS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(io.github.watdafawx.shapewright.network.BuildAnimationS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.BuildAnimationS2CPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(
                io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(
                io.github.watdafawx.shapewright.network.WriteClipboardC2SPacket.TYPE,
                io.github.watdafawx.shapewright.network.WriteClipboardC2SPacket.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(
                io.github.watdafawx.shapewright.network.AE2CraftResultS2CPacket.TYPE,
                io.github.watdafawx.shapewright.network.AE2CraftResultS2CPacket.STREAM_CODEC);

        // Living builds (the Wright's Hammer)
        PayloadTypeRegistry.playC2S().register(LivingActionC2S.TYPE, LivingActionC2S.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(LivingSyncS2C.TYPE, LivingSyncS2C.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(LivingStatusS2C.TYPE, LivingStatusS2C.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(LivingStockS2C.TYPE, LivingStockS2C.STREAM_CODEC);
        PayloadTypeRegistry.playS2C().register(LivingCrumbleS2C.TYPE, LivingCrumbleS2C.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(LivingActionC2S.TYPE, (payload, context) ->
                context.server().execute(() -> LivingServer.handle(payload, context.player())));

        // Register server-side handlers
        ServerPlayNetworking.registerGlobalReceiver(PlaceBuildModePacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handlePlaceBuildMode(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(BreakBuildModePacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleBreakBuildMode(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(UndoPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleUndo(context.player(), payload.steps(),
                        io.github.watdafawx.shapewright.utilities.UndoManager.Scope.of(payload.editor()))));
        ServerPlayNetworking.registerGlobalReceiver(RedoPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleRedo(context.player(), payload.steps(),
                        io.github.watdafawx.shapewright.utilities.UndoManager.Scope.of(payload.editor()))));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.ClipboardC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() ->
                        io.github.watdafawx.shapewright.clipboard.ClipboardServer.handle(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.UndoHistoryC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleUndoHistory(context.player(), payload.editor())));
        ServerPlayNetworking.registerGlobalReceiver(UpdateModifiersC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleUpdateModifiers(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(UpdateServerConfigC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleUpdateServerConfig(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(QueryAE2CountC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleQueryAE2Count(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleRequestAE2Craft(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(io.github.watdafawx.shapewright.network.WriteClipboardC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleWriteClipboard(payload, context.player())));
        ServerPlayNetworking.registerGlobalReceiver(BuildModeHintC2SPacket.TYPE, (payload, context) ->
                context.server().execute(() -> PacketHandler.handleBuildModeHint(context.player())));

        // Load + send modifiers and config on player join
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            ModifierServerStorage.loadPlayer(server, player.getUUID());
            PacketHandler.sendToClient(player, new SyncModifiersS2CPacket(
                    ModifierServerStorage.serializePlayer(player.getUUID())));
            PacketHandler.sendToClient(player, new SyncServerConfigS2CPacket(
                    ServerConfig.INSTANCE.toJson()));
            WelcomeMessageStorage.showIfNeeded(player);
        });

        // Save + clean up on player disconnect
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.getPlayer();
            ModifierServerStorage.savePlayer(server, player.getUUID());
            ModifierServerStorage.removePlayer(player.getUUID());
            io.github.watdafawx.shapewright.utilities.BuildQueue.finish(player.getUUID());
            io.github.watdafawx.shapewright.shape.SchematicUploads.clear(player.getUUID());
            UndoManager.clearPlayer(player.getUUID());
            io.github.watdafawx.shapewright.clipboard.ClipboardServer.forget(player.getUUID());
            io.github.watdafawx.shapewright.editor.server.EditorServer.forget(player.getUUID());
            PlacedBlockTracker.clearPlayer(player.getUUID());
        });

        // Gradual building: place queued blocks a batch per tick
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
                io.github.watdafawx.shapewright.utilities.BuildQueue::tick);

        // Queued blocks are already paid for: place them before the world is saved
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                io.github.watdafawx.shapewright.utilities.BuildQueue.finishAll());

        // Clear all cached data when the server stops
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            io.github.watdafawx.shapewright.utilities.BuildQueue.clear();
            io.github.watdafawx.shapewright.living.server.LivingServer.clear();
            ModifierServerStorage.clearAll();
            ServerConfigStorage.clear();
            WelcomeMessageStorage.clear();
            BuildModeHintStorage.clear();
        });

        // Load server config on server start
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerConfigStorage.load(server);
            WelcomeMessageStorage.load(server);
            BuildModeHintStorage.load(server);
        });

        CommonClass.init();
    }
}
