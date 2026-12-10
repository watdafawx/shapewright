package io.github.watdafawx.shapewright.drones.compat.kubejs;

import dev.latvian.mods.kubejs.event.EventGroupRegistry;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.event.KubeEvent;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingRegistry;
import io.github.watdafawx.shapewright.drones.api.event.DroneStationEvent;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.function.Function;

/**
 * Optional KubeJS support (KubeJS 2101.x). This class is named in {@code kubejs.plugins.txt}, so only KubeJS ever
 * loads it: without KubeJS installed none of the {@code compat.kubejs} classes are touched, and KubeJS is only a
 * compileOnly dependency, never bundled.
 *
 * <p>What it adds:
 * <ul>
 *   <li>The {@code ShapewrightDroneEvents} script event group ({@link DroneKubeEvents}). Each script event
 *       is fed from the matching {@link DroneStationEvent} on the NeoForge bus; {@code event.cancel()} in a script
 *       cancels the Java event.</li>
 *   <li>The {@code ShapewrightDrones} binding ({@link DroneBindings}): small helpers for scripts.</li>
 *   <li>The recipe schema for {@code shapewright:guide_book} is data: {@code data/shapewright/kubejs/recipe_schema}.</li>
 * </ul>
 */
public class DroneKubeJSPlugin implements KubeJSPlugin {

    @Override
    public void init() {
        // Bridge the mod's own events to the script events. Listeners only cost anything when a script listens.
        bridge(DroneStationEvent.BuildStarted.class, DroneKubeEvents.BUILD_STARTED, DroneKubeEvents.BuildStarted::new);
        bridge(DroneStationEvent.BuildFinished.class, DroneKubeEvents.BUILD_FINISHED, DroneKubeEvents.BuildFinished::new);
        bridge(DroneStationEvent.BuildBlocked.class, DroneKubeEvents.BUILD_BLOCKED, DroneKubeEvents.BuildBlocked::new);
        bridge(DroneStationEvent.BlockPlaced.class, DroneKubeEvents.BLOCK_PLACED, DroneKubeEvents.BlockPlaced::new);
        bridge(DroneStationEvent.BlockCleared.class, DroneKubeEvents.BLOCK_CLEARED, DroneKubeEvents.BlockCleared::new);
    }

    /** Posts {@code wrap(event)} to the script handler; a script's {@code event.cancel()} cancels cancellable events. */
    private static <E extends DroneStationEvent> void bridge(Class<E> type, EventHandler handler, Function<E, KubeEvent> wrap) {
        NeoForge.EVENT_BUS.addListener(type, event -> {
            if (!handler.hasListeners()) return;
            var result = handler.post(wrap.apply(event));
            if (event instanceof ICancellableEvent cancellable) result.applyCancel(cancellable);
        });
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        registry.register(DroneKubeEvents.GROUP);
    }

    @Override
    public void registerBindings(BindingRegistry bindings) {
        bindings.add("ShapewrightDrones", DroneBindings.class);
    }
}
