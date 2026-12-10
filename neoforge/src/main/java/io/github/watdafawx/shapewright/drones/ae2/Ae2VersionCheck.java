package io.github.watdafawx.shapewright.drones.ae2;

import io.github.watdafawx.shapewright.drones.Drones;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

import java.util.Set;

/**
 * Shapewright Drones runs with any AE2 19.2.x for Minecraft 1.21.1.
 * This writes to the log which AE2 versions this build was tested with, and warns when the installed one isn't
 * among them, so a crash report makes the cause obvious. It never stops the game.
 */
public final class Ae2VersionCheck {

    private Ae2VersionCheck() {}

    /** AE2 versions this release was tested with. Add to this when you test a new one. */
    public static final Set<String> TESTED_AE2_VERSIONS = Set.of("19.2.20");

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        ModList.get().getModContainerById("ae2").ifPresent(container -> {
            String installed = container.getModInfo().getVersion().toString();
            if (TESTED_AE2_VERSIONS.contains(installed)) {
                Drones.LOGGER.info("Shapewright Drones: running with Applied Energistics 2 {} (tested).", installed);
            } else {
                Drones.LOGGER.warn("Shapewright Drones was tested with Applied Energistics 2 {}, but this game has AE2 {}. "
                    + "It should still work; if something breaks, the AE2 version is the first thing to check.",
                    String.join(", ", TESTED_AE2_VERSIONS), installed);
            }
        });
    }
}
