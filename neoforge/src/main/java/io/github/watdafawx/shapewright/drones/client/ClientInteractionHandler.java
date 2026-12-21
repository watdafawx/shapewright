package io.github.watdafawx.shapewright.drones.client;

import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Client: right-clicking a Drone Station (without sneaking) opens its screen. The server side of the same click,
 * {@link io.github.watdafawx.shapewright.drones.network.ServerInteractionHandler}, grants the station session the screen's packets
 * need. Sneak-clicks are left to the Architect's Wand, which links to the station instead.
 */
public class ClientInteractionHandler {

    @SubscribeEvent
    public static void onUse(net.neoforged.neoforge.client.event.InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || net.minecraft.client.gui.screens.Screen.hasShiftDown()) return;
        boolean handled = WandControls.personal() ? WandControls.rightClick()
            : WandControls.INSTANCE.active() && (net.minecraft.client.gui.screens.Screen.hasAltDown()
                || WandControls.stationSelected()) && WandControls.openLinked();
        if (handled) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBlockRightClick(PlayerInteractEvent.RightClickBlock event) {
        
        // Check if the block being clicked is our Drone Station
        if (event.getLevel().getBlockState(event.getPos()).getBlock() == DroneBlocks.DRONE_STATION.get()) {
            
            // If the player is holding SHIFT, do nothing. 
            // This allows the Architect's Wand to link to the block without the GUI interrupting!
            if (event.getEntity().isShiftKeyDown()) {
                return;
            }

            // Open the custom Screen
            if (event.getLevel().isClientSide()) {
                Minecraft.getInstance().setScreen(new DroneStationScreen(event.getPos()));
                
                // Cancel the default game logic so it doesn't try to place an item or swing your hand
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
        }
    }
}