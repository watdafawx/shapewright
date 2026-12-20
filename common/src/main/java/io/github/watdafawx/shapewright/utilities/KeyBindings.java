package io.github.watdafawx.shapewright.utilities;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.hud.BuildHud;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.mixin.KeyMappingAccessor;
import io.github.watdafawx.shapewright.screen.AnchorViewScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import org.lwjgl.glfw.GLFW;

/**
 * Central holder for all mod keybindings.
 * Instances are created here; loader-specific code registers them.
 */
public class KeyBindings {

    public static final String CATEGORY = "key.categories.shapewright";
    
    public static KeyMapping openRadialMenu = new KeyMapping(
            "key.shapewright.open_radial_menu",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_LEFT_ALT,
            CATEGORY
    );
    
    public static KeyMapping openModifiersScreen = new KeyMapping(
            "key.shapewright.open_modifiers_screen",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_KP_ADD,
            CATEGORY
    );

    public static KeyMapping undo = new KeyMapping(
            "key.shapewright.undo.desc",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_Z,
            CATEGORY
    );

    public static KeyMapping redo = new KeyMapping(
            "key.shapewright.redo.desc",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_Y,
            CATEGORY
    );

    public static KeyMapping openShapeGenerator = new KeyMapping(
            "key.shapewright.open_shape_generator",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_KP_MULTIPLY,
            CATEGORY
    );

    /** Freezes the ghost preview in place; unbound by default (the radial menu has a button too). */
    public static KeyMapping anchorPreview = new KeyMapping(
            "key.shapewright.anchor_preview",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            CATEGORY
    );

    /** Opens the overview of the anchored preview; unbound by default (also in the radial menu). */
    public static KeyMapping anchorOverview = new KeyMapping(
            "key.shapewright.anchor_overview", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);

    // Move the anchored preview: arrows go relative to where you look, Page Up/Down go up and down
    public static KeyMapping anchorForward = new KeyMapping(
            "key.shapewright.anchor_forward", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UP, CATEGORY);
    public static KeyMapping anchorBack = new KeyMapping(
            "key.shapewright.anchor_back", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_DOWN, CATEGORY);
    public static KeyMapping anchorLeft = new KeyMapping(
            "key.shapewright.anchor_left", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT, CATEGORY);
    public static KeyMapping anchorRight = new KeyMapping(
            "key.shapewright.anchor_right", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT, CATEGORY);
    public static KeyMapping anchorUp = new KeyMapping(
            "key.shapewright.anchor_up", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_PAGE_UP, CATEGORY);
    public static KeyMapping anchorDown = new KeyMapping(
            "key.shapewright.anchor_down", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_PAGE_DOWN, CATEGORY);

    /** All keys the loaders register besides the original four. */
    public static KeyMapping openUndoHistory = new KeyMapping(
            "key.shapewright.undo_history", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);

    public static KeyMapping openWorldEditor = new KeyMapping(
            "key.shapewright.open_world_editor", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, CATEGORY);

    /** Shows or hides the machine guide of themed rooms in the world; unbound by default (also in the Themed Rooms screen). */
    public static KeyMapping toggleRoomGuide = new KeyMapping(
            "key.shapewright.room_guide", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);

    public static final KeyMapping[] SHAPE_KEYS = {openShapeGenerator, anchorPreview, anchorOverview, openUndoHistory, toggleRoomGuide,
            anchorForward, anchorBack, anchorLeft, anchorRight, anchorUp, anchorDown, openWorldEditor};

    /** Called every client tick by both loaders. */
    public static void handleShapeKeys() {
        Minecraft mc = Minecraft.getInstance();
        io.github.watdafawx.shapewright.editor.client.EditorSession.tick();
        if (openWorldEditor.consumeClick()) {
            io.github.watdafawx.shapewright.editor.client.EditorSession.open();
        }
        if (openShapeGenerator.consumeClick()) {
            mc.setScreen(new ShapeGeneratorScreen());
        }
        while (anchorPreview.consumeClick()) {
            BuildPipelineClient.togglePreviewLockWithMessage();
        }
        if (anchorOverview.consumeClick()) {
            mc.setScreen(new AnchorViewScreen());
        }
        if (openUndoHistory.consumeClick()) {
            mc.setScreen(new io.github.watdafawx.shapewright.screen.UndoHistoryScreen());
        }
        while (toggleRoomGuide.consumeClick()) {
            ClientConfig config = ClientConfig.INSTANCE;
            config.setShowRoomGuide(!config.shouldShowRoomGuide());
            config.save();
            BuildHud.toast(Component.translatable(config.shouldShowRoomGuide() ? "shapewright.room_guide.on" : "shapewright.room_guide.off"), HudModel.Tone.QUIET);
        }
        // Nudging only means something while a preview is anchored; otherwise let the presses go
        boolean anchored = BuildPipelineClient.previewLocked;
        var external = io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor.Holder.active();
        while (anchorForward.consumeClick()) nudge(anchored, external, 1, 0, 0);
        while (anchorBack.consumeClick()) nudge(anchored, external, -1, 0, 0);
        while (anchorLeft.consumeClick()) nudge(anchored, external, 0, -1, 0);
        while (anchorRight.consumeClick()) nudge(anchored, external, 0, 1, 0);
        while (anchorUp.consumeClick()) nudge(anchored, external, 0, 0, 1);
        while (anchorDown.consumeClick()) nudge(anchored, external, 0, 0, -1);
    }

    private static void nudge(boolean anchored, io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor external,
                              int forward, int right, int up) {
        if (anchored) BuildPipelineClient.nudgeAnchorRelative(forward, right, up);
        else if (external != null) external.nudgeRelative(forward, right, up);
    }

    /**
     * Whether to open the radial menu now. While anchored (or while an {@link
     * io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor} is active) its key belongs to the tool bar,
     * unless Shift is held.
     */
    public static boolean wantsRadialMenu() {
        boolean toolBar = BuildPipelineClient.previewLocked
                || io.github.watdafawx.shapewright.living.client.LivingClient.isHoldingHammer()
                || io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor.Holder.active() != null;
        return isKeyDown(openRadialMenu) && (!toolBar || net.minecraft.client.gui.screens.Screen.hasShiftDown());
    }

    /**
     * Checks if the physical key bound to a KeyMapping is currently held down.
     * Unlike KeyMapping.isDown(), this works even when a Screen is open.
     */
    public static boolean isKeyDown(KeyMapping keyMapping) {
        long window = Minecraft.getInstance().getWindow().getWindow();
        return InputConstants.isKeyDown(window, ((KeyMappingAccessor) keyMapping).shapewright$getKey().getValue());
    }
}
