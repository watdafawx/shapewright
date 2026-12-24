package io.github.watdafawx.shapewright.drones;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;

import io.github.watdafawx.shapewright.drones.init.DroneBlockEntities;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.drones.init.DroneItems;
import io.github.watdafawx.shapewright.drones.init.DroneTabs;

/**
 * The Drone Station: an AE2 machine that builds a schematic with drones, pulling materials from the ME network.
 * Merged in from Applied Automata by Travelboy22 (MIT, see {@code THIRD_PARTY_NOTICES.md}).
 *
 * <p>Everything in this package touches AE2 types, so nothing here may load on a pack without AE2: {@link
 * io.github.watdafawx.shapewright.Shapewright} calls {@link #init} only when AE2 is installed, and the event
 * handlers are registered here by hand instead of with {@code @EventBusSubscriber}, which FML would load
 * whether or not AE2 exists.
 */
public final class Drones {
	public static final Logger LOGGER = LogManager.getLogger(Drones.class);
	public static final String MODID = "shapewright";

	private Drones() {
	}

	public static void init(IEventBus modBus) {
		io.github.watdafawx.shapewright.drones.config.StationConfig.register();
		io.github.watdafawx.shapewright.drones.config.ClientConfig.register();
		DroneBlocks.REGISTRY.register(modBus);
		DroneBlockEntities.REGISTRY.register(modBus);
		if (ModList.get().isLoaded("curios")) {
			DroneItems.registerArray();
			io.github.watdafawx.shapewright.utilities.BuildQueue.placementEffect =
				io.github.watdafawx.shapewright.drones.network.ArrayFlightPacket::launch;
			io.github.watdafawx.shapewright.utilities.ArrayBuild.Holder.set(io.github.watdafawx.shapewright.drones.array.ArrayJobs.HOOK);
			net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(io.github.watdafawx.shapewright.drones.array.ArrayJobs::onServerTick);
			net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(io.github.watdafawx.shapewright.drones.array.ArrayJobs::onRegisterCommands);
		}
		DroneItems.REGISTRY.register(modBus);
		// The guide book is a Patchouli book; its recipe (and the class that names Patchouli) only exist with Patchouli.
		if (ModList.get().isLoaded("patchouli"))
			io.github.watdafawx.shapewright.drones.guide.GuideBookRecipe.register(modBus);
		DroneTabs.REGISTRY.register(modBus);

		modBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) -> event.enqueueWork(() ->
				io.github.watdafawx.shapewright.drones.construction.AccelCards.register(DroneBlocks.DRONE_STATION.get())));
		subscribe(modBus, io.github.watdafawx.shapewright.drones.ae2.Ae2CapabilityRegistration.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.ae2.Ae2VersionCheck.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.construction.DropCapture.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.construction.StationChunkLoader.class);
		modBus.addListener((net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent e) ->
				e.register(io.github.watdafawx.shapewright.drones.array.ArrayJobs.CHUNKS));
		subscribe(modBus, io.github.watdafawx.shapewright.drones.network.BlueprintTransfers.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.network.DroneNetwork.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.network.ServerInteractionHandler.class);
		subscribe(modBus, io.github.watdafawx.shapewright.drones.security.StationSessions.class);
		if (FMLEnvironment.dist.isClient()) {
			if (DroneItems.ARRAY != null)
				subscribe(modBus, io.github.watdafawx.shapewright.drones.client.renderer.ArrayRenderer.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.ClientInteractionHandler.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.ClientSessionCleanup.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.renderer.ClientRendererRegistry.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.renderer.HologramMesh.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.renderer.HologramRenderer.class);
			subscribe(modBus, io.github.watdafawx.shapewright.drones.client.WandControls.class);
			io.github.watdafawx.shapewright.drones.client.WandControls.install();
		}
	}

	/**
	 * Registers every static {@code @SubscribeEvent} method of a class on the bus its event belongs to: mod-bus
	 * events (registration, capabilities, renderers) on the mod bus, the rest on the game bus. A class can mix both,
	 * which {@link IEventBus#register} alone would refuse.
	 */
	private static void subscribe(IEventBus modBus, Class<?> type) {
		var lookup = MethodHandles.lookup();
		for (Method method : type.getDeclaredMethods()) {
			SubscribeEvent annotation = method.getAnnotation(SubscribeEvent.class);
			if (annotation == null)
				continue;
			if (!Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 1
					|| !Event.class.isAssignableFrom(method.getParameterTypes()[0]))
				throw new IllegalStateException("Not a static event handler: " + method);
			@SuppressWarnings("unchecked")
			Class<Event> eventType = (Class<Event>) method.getParameterTypes()[0];
			MethodHandle handle;
			try {
				method.setAccessible(true);
				handle = lookup.unreflect(method);
			} catch (IllegalAccessException e) {
				throw new IllegalStateException("Can't reach " + method, e);
			}
			IEventBus bus = IModBusEvent.class.isAssignableFrom(eventType) ? modBus : NeoForge.EVENT_BUS;
			bus.addListener(annotation.priority(), annotation.receiveCanceled(), eventType, event -> {
				try {
					handle.invoke(event);
				} catch (RuntimeException | Error e) {
					throw e;
				} catch (Throwable e) {
					throw new RuntimeException(e);
				}
			});
		}
	}
}
