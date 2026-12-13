package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditorMath;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.hud.MenuSkin;
import io.github.watdafawx.shapewright.mixin.KeyMappingAccessor;
import io.github.watdafawx.shapewright.network.EditorGotoC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStopC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.RedoPacket;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.ScreenWidgets;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** The world editor's panels and input. Whatever is not on a panel is the world. */
public final class EditorScreen extends Screen {

    private static final int TOP_H = 22, BOTTOM_H = 20, SIDE_W = 170;
    /** Blocks looked at per frame for the counts on the buttons. */
    private static final int COUNT_PER_FRAME = 40_000;
    /** Flying speed in blocks a second, before the speed slider. */
    private static final double FLY_SPEED = 16;

    private enum Mode { NONE, LOOK, ORBIT, PAN, FACE, BOX }

    private final EditorCounts counts = new EditorCounts();

    private Mode mode = Mode.NONE;
    private int modeButton;
    private Vec3 pivot = Vec3.ZERO;
    private double panDistance;
    private @Nullable BlockPos boxStart;
    private @Nullable EditorMath.FaceDrag faceDrag;
    private @Nullable EditorMath.Hit hover;
    /** The block slot Alt+click fills: 0 fill, 1 replace from, 2 replace with. */
    private int slot;
    private long lastFrame;

    private final List<EditBox> fields = new ArrayList<>();
    /** Set while the fields are written from the selection, so that does not count as typing. */
    private boolean syncing;
    private Button fit, fill, fillMode, replace, keepShape, delete, stop;

    EditorScreen() {
        super(Component.translatable("shapewright.editor.title"));
    }

    /** The box face under the cursor, or being dragged. */
    @Nullable Direction highlighted() {
        if (faceDrag != null) return faceDrag.face();
        return mode == Mode.NONE && hover != null ? hover.face() : null;
    }

    // -------------------------------------------------------------------------
    // Layout
    // -------------------------------------------------------------------------

    private int sideX() {
        return width - SIDE_W - 4;
    }

    private static final int SIDE_Y = TOP_H + 6, SIDE_H = 172;

    private boolean overPanel(double x, double y) {
        return y < TOP_H + 2 || y >= height - BOTTOM_H - 1
                || x >= sideX() - 2 && y >= SIDE_Y - 2 && y < SIDE_Y + SIDE_H + 2
                || x < 62 && y >= SIDE_Y - 2 && y < SIDE_Y + 26;
    }

    @Override
    protected void init() {
        fields.clear();

        int x = width - 4;
        x = topButton(x, 44, "close", b -> EditorSession.close());
        x = topButton(x, 58, "goto", b -> goThere());
        x = topButton(x, 50, "history", b -> EditorSession.visit(new UndoHistoryScreen()));
        x = topButton(x, 38, "redo", b -> PacketHandler.sendToServer(new RedoPacket()));
        topButton(x, 38, "undo", b -> PacketHandler.sendToServer(new UndoPacket()));

        // Tools: only Select so far
        Button select = button(8, SIDE_Y + 4, 50, 16, text("tool.select"), b -> {});
        select.setTooltip(Tooltip.create(text("tool.select.tooltip")));

        int px = sideX() + 4, w = SIDE_W - 8, y = SIDE_Y + 4;
        for (int row = 0; row < 2; row++) {
            for (int axis = 0; axis < 3; axis++) addField(px + 26 + axis * 46, y + 10 + row * 16, row, axis);
        }
        fit = button(px + w - 40, y + 42, 40, 14, text("fit"), b -> fit());
        fit.setTooltip(Tooltip.create(text("fit.tooltip")));

        addRenderableWidget(new Slot(px, y + 59, w, 0, () -> EditorSession.fillWith.getBlock()));
        fill = button(px, y + 76, w - 52, 16, text("fill"), b -> EditorSession.edit(EditOp.FILL));
        fillMode = button(px + w - 50, y + 76, 50, 16, Component.empty(),
                b -> EditorSession.airOnly = !EditorSession.airOnly);
        fillMode.setTooltip(Tooltip.create(text("air_only.tooltip")));

        addRenderableWidget(new Slot(px, y + 95, w, 1, () -> EditorSession.replaceFrom));
        addRenderableWidget(new Slot(px, y + 112, w, 2, () -> EditorSession.replaceTo.getBlock()));
        replace = button(px, y + 129, w - 52, 16, text("replace"), b -> EditorSession.edit(EditOp.REPLACE));
        keepShape = button(px + w - 50, y + 129, 50, 16, Component.empty(),
                b -> EditorSession.keepShape = !EditorSession.keepShape);
        keepShape.setTooltip(Tooltip.create(text("keep_shape.tooltip")));

        delete = button(px, y + 148, w, 16, text("delete"), b -> EditorSession.edit(EditOp.DELETE));

        addRenderableWidget(new SpeedSlider(width - 94, height - BOTTOM_H + 2, 90, 16));
        stop = button(width - 134, height - BOTTOM_H + 2, 38, 16, text("stop"),
                b -> Services.NETWORK.sendPayloadToServer(new EditorStopC2SPacket()));
        updateWidgets();
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("shapewright.editor." + key, args);
    }

    private Button button(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return addRenderableWidget(ScreenWidgets.flatButton(x, y, w, h, label, press));
    }

    private int topButton(int right, int w, String key, Button.OnPress press) {
        Button b = button(right - w, 3, w, 16, text(key), press);
        if (key.equals("goto")) b.setTooltip(Tooltip.create(text("goto.tooltip")));
        return right - w - 2;
    }

    private void addField(int x, int y, int row, int axis) {
        EditBox field = new EditBox(font, x, y, 44, 14, text(row == 0 ? "corner" : "size"));
        field.setFilter(s -> s.matches("-?\\d{0,8}"));
        field.setMaxLength(9);
        field.setResponder(value -> typed(row, axis, value));
        fields.add(addRenderableWidget(field));
    }

    private void typed(int row, int axis, String value) {
        BlockBox box = EditorSession.selection();
        if (syncing || box == null) return;
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return; // empty or a lone minus: still typing
        }
        if (Math.abs(number) > 30_000_000) return;
        if (row == 0) {
            BlockPos min = box.min();
            EditorSession.select(box.at(new BlockPos(axis == 0 ? number : min.getX(), axis == 1 ? number : min.getY(),
                    axis == 2 ? number : min.getZ())));
        } else if (number > 0) {
            int size = Math.min(number, 100_000);
            EditorSession.select(box.sized(axis == 0 ? size : box.sizeX(), axis == 1 ? size : box.sizeY(),
                    axis == 2 ? size : box.sizeZ()));
        }
    }

    // -------------------------------------------------------------------------
    // Drawing
    // -------------------------------------------------------------------------

    /** Nothing: the world is what is being worked on, so no dimming or blur. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null || minecraft.level == null || minecraft.player == null) return;
        fly();
        boolean overWorld = !overPanel(mouseX, mouseY);
        hover = mode == Mode.NONE && overWorld ? faceUnder(mouseX, mouseY) : mode == Mode.NONE ? null : hover;
        // Inside solid ground the game would hide the chunks around the camera
        BlockPos eye = BlockPos.containing(EditorSession.camera().position());
        minecraft.smartCull = !minecraft.level.getBlockState(eye).isSolidRender(minecraft.level, eye);
        BlockBox box = EditorSession.selection();
        if (box != null && box.volume() <= ServerConfig.INSTANCE.editorMaxBlocks) {
            counts.update(minecraft.level, box, COUNT_PER_FRAME);
        }
        updateWidgets();

        if (box != null) sizeLabel(g, box);
        MenuSkin.window(g, 2, 2, width - 4, TOP_H - 4);
        MenuSkin.window(g, 6, SIDE_Y, 54, 24);
        MenuSkin.window(g, sideX(), SIDE_Y, SIDE_W, SIDE_H);
        MenuSkin.window(g, 2, height - BOTTOM_H + 1, width - 4, BOTTOM_H - 3);
        super.render(g, mouseX, mouseY, partialTick);

        g.drawString(font, title, 8, 7, 0xFFFFFF);
        int px = sideX() + 4, y = SIDE_Y + 4;
        g.drawString(font, text(box == null ? "no_selection" : "selection"), px, y, 0xFFFF55);
        g.drawString(font, text("corner"), px, y + 13, 0xA8A8A8);
        g.drawString(font, text("size"), px, y + 29, 0xA8A8A8);
        if (box != null) g.drawString(font, text("volume", number(box.volume())), px, y + 45, 0xFFFFFF);
        bottomBar(g, box);
    }

    private void bottomBar(GuiGraphics g, @Nullable BlockBox box) {
        int y = height - BOTTOM_H + 6;
        int room = width - 150;
        if (EditorSession.running()) {
            g.fill(2, height - BOTTOM_H + 1, 2 + (int) ((width - 4) * EditorSession.progress()), height - BOTTOM_H + 2, 0xFF55FF55);
        }
        Component line = EditorSession.status();
        int colour = switch (EditorSession.statusTone()) {
            case GOOD -> 0x55FF55;
            case BAD -> 0xFF5555;
            default -> 0xFFFFFF;
        };
        if (line == null) {
            line = text(highlighted() != null ? "hint.face" : box == null ? "hint.world" : "hint.box");
            colour = 0xA8A8A8;
        }
        g.drawString(font, font.plainSubstrByWidth(line.getString(), room), 8, y, colour);
    }

    /** The box's size, written over it. */
    private void sizeLabel(GuiGraphics g, BlockBox box) {
        Vec3 top = new Vec3(box.min().getX() + box.sizeX() / 2.0, box.max().getY() + 1, box.min().getZ() + box.sizeZ() / 2.0);
        double[] at = EditorSession.project(top);
        if (at == null || Math.abs(at[0]) > 1 || Math.abs(at[1]) > 1) return;
        int x = (int) ((at[0] + 1) / 2 * width), y = (int) ((1 - at[1]) / 2 * height) - 12;
        String label = box.sizeX() + " × " + box.sizeY() + " × " + box.sizeZ();
        int w = font.width(label);
        g.fill(x - w / 2 - 3, y - 2, x + w / 2 + 3, y + 10, 0xA0000000);
        g.drawString(font, label, x - w / 2, y, 0xFFFFFF);
    }

    private static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private void updateWidgets() {
        BlockBox box = EditorSession.selection();
        syncing = true;
        for (int i = 0; i < fields.size(); i++) {
            EditBox field = fields.get(i);
            field.active = box != null;
            field.setEditable(box != null);
            if (field.isFocused() && box != null) continue;
            String value = box == null ? "" : String.valueOf(switch (i) {
                case 0 -> box.min().getX();
                case 1 -> box.min().getY();
                case 2 -> box.min().getZ();
                case 3 -> box.sizeX();
                case 4 -> box.sizeY();
                default -> box.sizeZ();
            });
            if (!field.getValue().equals(value)) field.setValue(value);
        }
        syncing = false;

        boolean tooBig = box != null && box.volume() > ServerConfig.INSTANCE.editorMaxBlocks;
        boolean ready = box != null && !tooBig && !EditorSession.running();
        fit.active = box != null;
        fill.active = ready;
        delete.active = ready;
        replace.active = ready && EditorSession.replaceFrom != null;
        label(fill, "fill", box, tooBig, counts.fill());
        label(delete, "delete", box, tooBig, counts.delete());
        label(replace, "replace", box, tooBig || EditorSession.replaceFrom == null, counts.replace());
        fillMode.setMessage(text(EditorSession.airOnly ? "air_only" : "everything"));
        keepShape.setMessage(text(EditorSession.keepShape ? "keep_shape.on" : "keep_shape.off"));
        stop.visible = EditorSession.running();
    }

    /** A button's verb, with the number of blocks it would change once that is counted. */
    private void label(Button button, String key, @Nullable BlockBox box, boolean unknown, long count) {
        button.setMessage(box == null || unknown || !counts.done() ? text(key) : text(key + "_count", number(count)));
    }

    // -------------------------------------------------------------------------
    // Camera and picking
    // -------------------------------------------------------------------------

    private boolean isDown(KeyMapping mapping) {
        InputConstants.Key key = ((KeyMappingAccessor) mapping).shapewright$getKey();
        return key.getType() == InputConstants.Type.KEYSYM && key.getValue() != InputConstants.UNKNOWN.getValue()
                && InputConstants.isKeyDown(minecraft.getWindow().getWindow(), key.getValue());
    }

    private void fly() {
        long now = System.nanoTime();
        double seconds = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        if (getFocused() instanceof EditBox) return;
        var keys = minecraft.options;
        int ahead = (isDown(keys.keyUp) ? 1 : 0) - (isDown(keys.keyDown) ? 1 : 0);
        int side = (isDown(keys.keyRight) ? 1 : 0) - (isDown(keys.keyLeft) ? 1 : 0);
        // Shift also moves a dragged box and its faces: it only means "down" when not pointing at those
        int rise = (isDown(keys.keyJump) ? 1 : 0)
                - (isDown(keys.keyShift) && highlighted() == null && mode != Mode.PAN ? 1 : 0);
        if (ahead == 0 && side == 0 && rise == 0) return;
        EditorCamera camera = EditorSession.camera();
        double step = FLY_SPEED * EditorSession.speed * (isDown(keys.keySprint) ? 3 : 1) * seconds;
        Vec3 level = EditorMath.forward(camera.yaw(), 0);
        camera.move(level.scale(ahead).add(EditorMath.right(camera.yaw()).scale(side)).add(0, rise, 0).scale(step));
    }

    private Vec3 ray(double mouseX, double mouseY) {
        EditorCamera camera = EditorSession.camera();
        return EditorMath.ray(camera.yaw(), camera.pitch(), EditorSession.tanHalfY(), EditorSession.aspect(),
                mouseX / width * 2 - 1, 1 - mouseY / height * 2);
    }

    /** The block the cursor is on, or null over the sky. */
    private @Nullable BlockHitResult blockUnder(double mouseX, double mouseY) {
        Vec3 from = EditorSession.camera().position();
        Vec3 to = from.add(ray(mouseX, mouseY).scale(minecraft.options.getEffectiveRenderDistance() * 16 + 128));
        // From under water the water itself is in the way
        ClipContext.Fluid fluid = minecraft.level.getFluidState(BlockPos.containing(from)).isEmpty()
                ? ClipContext.Fluid.ANY : ClipContext.Fluid.NONE;
        BlockHitResult hit = minecraft.level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, fluid, minecraft.player));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    private @Nullable EditorMath.Hit faceUnder(double mouseX, double mouseY) {
        BlockBox box = EditorSession.selection();
        if (box == null) return null;
        Vec3 from = EditorSession.camera().position();
        EditorMath.Hit face = EditorMath.hitBox(from, ray(mouseX, mouseY), box);
        if (face != null && EditorMath.inside(from, box)) {
            // From inside, the ground in front of a far face wins: otherwise no new box could be started
            BlockHitResult block = blockUnder(mouseX, mouseY);
            if (block != null && block.getLocation().distanceTo(from) < face.distance() - 0.01) return null;
        }
        return face;
    }

    private void goThere() {
        EditorCamera camera = EditorSession.camera();
        Vec3 at = camera.position();
        Services.NETWORK.sendPayloadToServer(new EditorGotoC2SPacket(at.x, at.y - minecraft.player.getEyeHeight(), at.z,
                camera.yaw(), camera.pitch()));
    }

    /** Shrinks the selection to the blocks in it. */
    private void fit() {
        BlockBox box = EditorSession.selection();
        if (box == null || box.volume() > 8_000_000) return;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
            if (minecraft.level.getBlockState(pos).isAir()) continue;
            minX = Math.min(minX, pos.getX()); maxX = Math.max(maxX, pos.getX());
            minY = Math.min(minY, pos.getY()); maxY = Math.max(maxY, pos.getY());
            minZ = Math.min(minZ, pos.getZ()); maxZ = Math.max(maxZ, pos.getZ());
        }
        if (minX == Integer.MAX_VALUE) EditorSession.say(text("empty"), HudModel.Tone.BAD);
        else EditorSession.select(new BlockBox(new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ)));
    }

    // -------------------------------------------------------------------------
    // Mouse
    // -------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        setFocused(null);
        if (overPanel(mouseX, mouseY) || mode != Mode.NONE) return true;
        modeButton = button;
        Vec3 from = EditorSession.camera().position();
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (hasAltDown()) eyedrop(mouseX, mouseY);
            else leftDown(mouseX, mouseY);
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            mode = Mode.LOOK;
            grab(true);
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            BlockHitResult block = blockUnder(mouseX, mouseY);
            pivot = block != null ? block.getLocation() : from.add(ray(mouseX, mouseY).scale(24));
            panDistance = pivot.distanceTo(from);
            mode = hasShiftDown() ? Mode.PAN : Mode.ORBIT;
            grab(true);
        }
        return true;
    }

    private void leftDown(double mouseX, double mouseY) {
        BlockBox box = EditorSession.selection();
        EditorMath.Hit face = faceUnder(mouseX, mouseY);
        // Ctrl starts a new box even over the old one
        if (box != null && face != null && !hasControlDown()) {
            Vec3 anchor = EditorSession.camera().position().add(ray(mouseX, mouseY).scale(face.distance()));
            faceDrag = new EditorMath.FaceDrag(box, face.face(), anchor, hasShiftDown());
            mode = Mode.FACE;
            return;
        }
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block == null) return;
        boxStart = block.getBlockPos();
        EditorSession.select(new BlockBox(boxStart, boxStart));
        mode = Mode.BOX;
    }

    private void eyedrop(double mouseX, double mouseY) {
        BlockHitResult block = blockUnder(mouseX, mouseY);
        if (block != null) pick(slot, minecraft.level.getBlockState(block.getBlockPos()));
    }

    private void pick(int into, BlockState state) {
        switch (into) {
            case 0 -> EditorSession.fillWith = state;
            case 1 -> EditorSession.replaceFrom = state.getBlock();
            default -> EditorSession.replaceTo = state;
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (mode == Mode.NONE) return super.mouseDragged(mouseX, mouseY, button, dx, dy);
        if (button != modeButton) return true;
        EditorCamera camera = EditorSession.camera();
        switch (mode) {
            case LOOK -> camera.look(dx, dy);
            case ORBIT -> camera.orbit(pivot, dx, dy);
            case PAN -> camera.pan(dx, dy, panDistance, 2 * EditorSession.tanHalfY() / height);
            case FACE -> {
                BlockBox moved = faceDrag.drag(camera.position(), ray(mouseX, mouseY));
                if (moved != null) EditorSession.select(moved);
            }
            case BOX -> {
                BlockHitResult block = blockUnder(mouseX, mouseY);
                if (block != null) EditorSession.select(new BlockBox(boxStart, block.getBlockPos()));
            }
            default -> {}
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (mode != Mode.NONE && button == modeButton) letGo();
        boolean handled = super.mouseReleased(mouseX, mouseY, button);
        // Only a text field keeps the keyboard; a clicked button would stay highlighted
        if (!(getFocused() instanceof EditBox)) setFocused(null);
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (overPanel(mouseX, mouseY)) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        double amount = scrollY != 0 ? scrollY : scrollX;
        if (amount == 0) return true;
        int towards = amount > 0 ? 1 : -1;
        BlockBox box = EditorSession.selection();
        EditorMath.Hit face = faceUnder(mouseX, mouseY);
        if (hasControlDown()) {
            if (box != null && face != null) {
                EditorSession.select(box.withFace(face.face(), towards * (hasShiftDown() ? 5 : 1)));
            }
            return true;
        }
        BlockHitResult block = blockUnder(mouseX, mouseY);
        double distance = block != null ? block.getLocation().distanceTo(EditorSession.camera().position()) : 24;
        EditorSession.camera().move(ray(mouseX, mouseY).scale(towards * Math.max(1, distance * 0.15)));
        return true;
    }

    private void grab(boolean on) {
        GLFW.glfwSetInputMode(minecraft.getWindow().getWindow(), GLFW.GLFW_CURSOR,
                on ? GLFW.GLFW_CURSOR_DISABLED : GLFW.GLFW_CURSOR_NORMAL);
    }

    /** Ends whatever the mouse was doing. */
    void letGo() {
        if (mode == Mode.LOOK || mode == Mode.ORBIT || mode == Mode.PAN) grab(false);
        mode = Mode.NONE;
        faceDrag = null;
        boxStart = null;
    }

    // -------------------------------------------------------------------------
    // Keys
    // -------------------------------------------------------------------------

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            escape();
            return true;
        }
        if (getFocused() instanceof EditBox) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                setFocused(null);
                return true;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        BlockBox box = EditorSession.selection();
        if (KeyBindings.openWorldEditor.matches(key, scanCode)) {
            EditorSession.close();
        } else if (hasControlDown() && KeyBindings.undo.matches(key, scanCode)) {
            PacketHandler.sendToServer(new UndoPacket());
        } else if (hasControlDown() && KeyBindings.redo.matches(key, scanCode)) {
            PacketHandler.sendToServer(new RedoPacket());
        } else if (hasControlDown() && key == GLFW.GLFW_KEY_F) {
            if (fill.active) EditorSession.edit(EditOp.FILL);
        } else if (key == GLFW.GLFW_KEY_DELETE) {
            if (delete.active) EditorSession.edit(EditOp.DELETE);
        } else if (key == GLFW.GLFW_KEY_F) {
            if (box != null) EditorSession.camera().frame(box, EditorSession.tanHalfY());
        } else if (box != null) {
            nudge(box, key, scanCode);
        }
        // Nothing else reaches the widgets: the movement keys are read every frame
        return true;
    }

    /** Arrows move the box as seen from the camera, Page Up and Down move it up and down. */
    private void nudge(BlockBox box, int key, int scanCode) {
        Direction ahead = Direction.fromYRot(EditorSession.camera().yaw());
        Direction way = KeyBindings.anchorForward.matches(key, scanCode) ? ahead
                : KeyBindings.anchorBack.matches(key, scanCode) ? ahead.getOpposite()
                : KeyBindings.anchorRight.matches(key, scanCode) ? ahead.getClockWise()
                : KeyBindings.anchorLeft.matches(key, scanCode) ? ahead.getCounterClockWise()
                : KeyBindings.anchorUp.matches(key, scanCode) ? Direction.UP
                : KeyBindings.anchorDown.matches(key, scanCode) ? Direction.DOWN : null;
        if (way == null) return;
        int by = hasShiftDown() ? 5 : 1;
        EditorSession.select(box.move(way.getStepX() * by, way.getStepY() * by, way.getStepZ() * by));
    }

    /** One step back: out of a field, out of a drag, out of the selection, out of the editor. */
    private void escape() {
        if (getFocused() instanceof EditBox) {
            setFocused(null);
        } else if (mode == Mode.FACE && faceDrag != null) {
            EditorSession.select(faceDrag.start());
            letGo();
        } else if (mode != Mode.NONE) {
            letGo();
        } else if (EditorSession.selection() != null) {
            EditorSession.select(null);
        } else {
            EditorSession.close();
        }
    }

    @Override
    public void removed() {
        letGo();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // -------------------------------------------------------------------------
    // Widgets
    // -------------------------------------------------------------------------

    /** A block choice: click to pick from every block, or Alt+click one in the world. */
    private final class Slot extends AbstractButton {

        private final int index;
        private final Supplier<Block> block;

        Slot(int x, int y, int w, int index, Supplier<Block> block) {
            super(x, y, w, 16, Component.empty());
            this.index = index;
            this.block = block;
            setTooltip(Tooltip.create(text("slot." + index + ".tooltip")));
        }

        @Override
        public void onPress() {
            slot = index;
            EditorSession.visit(BlockPickerScreen.everyBlock(EditorScreen.this, text("slot." + index), "", item -> {
                Block picked = item instanceof BlockItem blockItem ? blockItem.getBlock() : null;
                if (picked != null) pick(index, picked.defaultBlockState());
                // "None": nothing to replace, or replace with air
                else if (index == 1) EditorSession.replaceFrom = null;
                else if (index == 2) EditorSession.replaceTo = Blocks.AIR.defaultBlockState();
            }));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            MenuSkin.button(g, getX(), getY(), getWidth(), getHeight(), slot == index ? MenuSkin.State.SELECTED
                    : isHovered() ? MenuSkin.State.HOVER : MenuSkin.State.NORMAL);
            Block shown = block.get();
            Component name = text("slot." + index);
            if (shown != null) {
                ItemStack stack = new ItemStack(shown);
                if (!stack.isEmpty()) g.renderItem(stack, getX() + 2, getY());
                name = text("slot." + index + ".value", shown.getName());
            }
            g.drawString(font, font.plainSubstrByWidth(name.getString(), getWidth() - 26), getX() + 22, getY() + 4, 0xFFFFFF);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    private static final class SpeedSlider extends AbstractSliderButton {

        private static final double SLOWEST = 0.25, FASTEST = 8;

        SpeedSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty(), Math.log(EditorSession.speed / SLOWEST) / Math.log(FASTEST / SLOWEST));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(text("speed", String.format(Locale.ROOT, "%.2g", EditorSession.speed)));
        }

        @Override
        protected void applyValue() {
            EditorSession.speed = SLOWEST * Math.pow(FASTEST / SLOWEST, value);
        }
    }
}
