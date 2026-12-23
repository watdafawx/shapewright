package io.github.watdafawx.shapewright;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;

import java.io.File;
import java.util.function.Supplier;

/**
 * Development aid, off unless the {@code shapewright.uitest} system property names a screen
 * (the {@code runUiTest} Gradle task sets it): opens that screen from the title screen, saves a
 * screenshot to {@code screenshots/ui-<name>.png} in the run folder, then closes the game.
 * Lets the mod's screens be checked without playing.
 */
@EventBusSubscriber(modid = Constants.MOD_ID, value = Dist.CLIENT)
public final class DevUiSnapshot {

    private static final String SCREEN = System.getProperty("shapewright.uitest", "");
    private static int ticks = -1;

    private DevUiSnapshot() {}

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (SCREEN.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        SelfTest.mute(mc);
        if (ticks < 0) {
            if (!(mc.screen instanceof TitleScreen) || mc.getOverlay() != null) return;
            Supplier<Screen> screen = switch (SCREEN) {
                case "palette" -> () -> new PaletteScreen(null);
                case "undo" -> UndoHistoryScreen::new;
                case "anchor" -> io.github.watdafawx.shapewright.screen.AnchorViewScreen::new;
                default -> ShapeGeneratorScreen::new;
            };
            String type = System.getProperty("shapewright.uitest.type", "");
            if (!type.isEmpty()) {
                io.github.watdafawx.shapewright.shape.ShapeClientState.setActive(
                        io.github.watdafawx.shapewright.shape.ShapeParams.defaults(io.github.watdafawx.shapewright.shape.ShapeType.valueOf(type)));
            }
            mc.setScreen(screen.get());
            ticks = 0;
            return;
        }
        ++ticks;
        if (ticks == 3 && SCREEN.equals("undo")) {
            // No server here: show made-up history
            var kind = io.github.watdafawx.shapewright.utilities.UndoManager.Summary.Kind.class;
            java.util.List<io.github.watdafawx.shapewright.utilities.UndoManager.Summary> done = java.util.List.of(
                    new io.github.watdafawx.shapewright.utilities.UndoManager.Summary(net.minecraft.world.item.Items.COBBLESTONE, 340, kind.getEnumConstants()[0], 25, false),
                    new io.github.watdafawx.shapewright.utilities.UndoManager.Summary(net.minecraft.world.item.Items.OAK_PLANKS, 96, kind.getEnumConstants()[0], 190, false),
                    new io.github.watdafawx.shapewright.utilities.UndoManager.Summary(net.minecraft.world.item.Items.STONE, 12, kind.getEnumConstants()[1], 4000, true));
            java.util.List<io.github.watdafawx.shapewright.utilities.UndoManager.Summary> undone = java.util.List.of(
                    new io.github.watdafawx.shapewright.utilities.UndoManager.Summary(net.minecraft.world.item.Items.GLASS, 48, kind.getEnumConstants()[0], 10, false));
            io.github.watdafawx.shapewright.screen.UndoHistoryScreen.receive(new io.github.watdafawx.shapewright.network.UndoHistoryS2CPacket(done, undone));
        }
        if (ticks == 5 && Boolean.getBoolean("shapewright.uitest.scroll") && mc.screen != null) {
            // Scroll down over the middle of the screen (the settings on the Shape Generator)
            mc.screen.mouseScrolled(mc.screen.width * 0.25, mc.screen.height * 0.5, 0, -100); // over the labels
        }
        if (ticks == 40) {
            File dir = mc.gameDirectory;
            try (NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                File out = new File(dir, "screenshots/ui-" + SCREEN + ".png");
                out.getParentFile().mkdirs();
                image.writeToFile(out);
                Constants.LOG.info("[Shapewright] UI snapshot saved to {}", out.getAbsolutePath());
            } catch (Exception e) {
                Constants.LOG.error("[Shapewright] UI snapshot failed", e);
            }
            mc.stop();
        }
    }
}
