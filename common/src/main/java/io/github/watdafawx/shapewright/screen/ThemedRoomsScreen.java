package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.render.RoomGuides;
import io.github.watdafawx.shapewright.shape.RoomGuide;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import io.github.watdafawx.shapewright.shape.ThemedRooms.Room;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Picks one of the {@link ThemedRooms}: a list by mod, the room in 3D (whole, or cut open at each floor), and what it
 * needs. Place makes it the active shape; Edit hands it to the Shape Generator, where its blocks can be swapped.
 */
public class ThemedRoomsScreen extends Screen implements KitScaled {

    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "themed-rooms", 620, 360);
    private static final int LIST_W = 178, ROW = 18, HEAD = 13, ABOUT_H = 112;

    /** The halls are long and low: they fit the view closer up than most shapes. */
    private static final float WHOLE_ZOOM = 1.45f;

    private final Screen parent;
    /** Takes the room's shape and display name when the player wants to edit it. */
    private final BiConsumer<ShapeParams, String> onEdit;
    private final ShapePreview preview = new ShapePreview();
    private @Nullable Room room = ThemedRooms.all().isEmpty() ? null : ThemedRooms.all().getFirst();
    private boolean marked = true, sunk = true;
    /** Floor the preview is cut open at, or -1 for the whole building. */
    private int cut = -1;
    private boolean turning;
    private final ScrollBar bar = new ScrollBar();
    /** How far the list is scrolled, in pixels. */
    private int scroll;
    private int panelW, panelH;
    /** The machines the room has places for, beside the preview; stays open or shut for the next visit. */
    private static boolean machinesOpen = true;
    private static final int MACHINES_W = 172;
    private final RoomMachineList machines = new RoomMachineList();
    private static final int WARNING_GAP = 3, STATS_GAP = 5;
    /** How many missing mods the warning names; the rest are counted, so it stays short for a room of sixteen mods. */
    private static final int NAMED = 3;
    private static final String ELLIPSIS = "…";

    public ThemedRoomsScreen(Screen parent, BiConsumer<ShapeParams, String> onEdit) {
        super(Component.translatable("shapewright.themed_rooms.title"));
        this.parent = parent;
        this.onEdit = onEdit;
        preview.gizmo = false;
        preview.yaw = 215; // the front door towards the viewer
        preview.zoom = WHOLE_ZOOM;
        if (room != null) machines.show(RoomGuide.of(room));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    // ---- layout ---------------------------------------------------------------------------------------

    private int panelX() { return (width - panelW) / 2; }
    private int panelY() { return (height - panelH) / 2; }
    private int listX() { return panelX() + 8; }
    private int top() { return panelY() + 24; }
    private int viewX() { return listX() + LIST_W + 8; }
    private int viewW() { return panelX() + panelW - 8 - viewX() - (machinesShown() ? MACHINES_W + 6 : 0); }
    private boolean machinesShown() { return machinesOpen && !machines.isEmpty(); }
    private int viewY() { return top() + 22; }
    private int viewH() { return panelY() + panelH - 32 - viewY(); }
    /** The list takes what it needs, but leaves room for the warnings and the text about the picked room; the rest scrolls. */
    private int listH() {
        RoomText t = text();
        return RoomTextLayout.listHeight(contentH(), switchY() - top(), ROW, ABOUT_H + t.warningsH(), t.fixedH());
    }
    private int maxScroll() { return Math.max(0, contentH() - listH()); }
    private int rowW() { return maxScroll() > 0 ? LIST_W - ScrollBar.WIDTH - 2 : LIST_W; }
    /** The scrollbar sits at the list's right edge; the rows end {@code 2} px before it. */
    private int barX() { return listX() + LIST_W - ScrollBar.WIDTH; }
    private static int contentH() { return lines().stream().mapToInt(Line::height).sum(); }
    private int switchY() { return panelY() + panelH - 32 - 2 * 20; }

    @Override
    protected void init() {
        panelW = Math.min(width - 16, 760);
        panelH = Math.min(height - 16, 460);
        scroll = Math.min(scroll, maxScroll());
        int px = panelX(), right = px + panelW - 8, by = panelY() + panelH - 25;
        addRenderableWidget(KitUi.display(this, SCALE).trigger(right - 16, panelY() + 4));
        if (room == null) return;

        // What the preview shows: the whole building, then each floor with everything above it lifted off
        int x = viewX();
        for (int i = -1; i < room.cuts().length; i++) {
            int floor = i;
            Component label = floor < 0 ? Component.translatable("shapewright.themed_rooms.whole")
                    : Component.translatable("shapewright.themed_rooms.floor", floor + 1);
            int w = font.width(label) + 14;
            addRenderableWidget(ScreenWidgets.flatButton(x, top(), w, 18, label, b -> showFloor(floor)).setSelected(cut == floor));
            x += w + 4;
        }

        if (!machines.isEmpty()) {
            Component label = Component.translatable("shapewright.room_guide.list");
            int w = font.width(label) + 14;
            Button open = ScreenWidgets.flatButton(right - w, top(), w, 18, label, b -> {
                machinesOpen = !machinesOpen;
                rebuildWidgets();
            }).setSelected(machinesOpen);
            open.setTooltip(Tooltip.create(Component.translatable("shapewright.room_guide.list.description")));
            addRenderableWidget(open);
        }
        if (machinesShown()) {
            int mx = right - MACHINES_W, bottom = viewY() + viewH();
            boolean placed = RoomGuides.count(room) > 0;
            KitSwitch world = new KitSwitch(KitTheme::get, mx, bottom - (placed ? 40 : 18), Component.translatable("shapewright.room_guide.world"),
                    ClientConfig.INSTANCE.shouldShowRoomGuide(), on -> {
                ClientConfig.INSTANCE.setShowRoomGuide(on);
                ClientConfig.INSTANCE.save();
            });
            world.setTooltip(Tooltip.create(Component.translatable("shapewright.room_guide.world.description")));
            addRenderableWidget(world);
            if (placed) {
                addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("shapewright.room_guide.forget"), b -> {
                    RoomGuides.forget(room);
                    rebuildWidgets();
                }).tooltip(Tooltip.create(Component.translatable("shapewright.room_guide.forget.description"))).bounds(mx, bottom - 18, MACHINES_W, 18).build());
            }
            machines.place(mx, viewY(), MACHINES_W, viewH() - (placed ? 46 : 24));
        }

        KitSwitch marks = new KitSwitch(KitTheme::get, listX(), switchY(), Component.translatable("shapewright.themed_rooms.spots"), marked, on -> marked = on);
        marks.setTooltip(Tooltip.create(Component.translatable("shapewright.themed_rooms.spots.description")));
        addRenderableWidget(marks);
        KitSwitch dig = new KitSwitch(KitTheme::get, listX(), switchY() + 20, Component.translatable("shapewright.themed_rooms.sunk"), sunk, on -> sunk = on);
        dig.setTooltip(Tooltip.create(Component.translatable("shapewright.themed_rooms.sunk.description")));
        addRenderableWidget(dig);

        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("gui.cancel"), b -> onClose()).bounds(right - 60, by, 60, 18).build());
        KitButton place = ScreenWidgets.primaryButton(right - 60 - 4 - 80, by, 80, 18, Component.translatable("shapewright.themed_rooms.place"), b -> place());
        place.setTooltip(Tooltip.create(Component.translatable("shapewright.themed_rooms.place.description")));
        addRenderableWidget(place);
        Button edit = ScreenWidgets.flatBuilder(Component.translatable("shapewright.themed_rooms.edit"), b -> edit())
                .tooltip(Tooltip.create(Component.translatable("shapewright.themed_rooms.edit.description")))
                .bounds(right - 60 - 4 - 80 - 4 - 80, by, 80, 18).build();
        addRenderableWidget(edit);
        Button export = ScreenWidgets.flatBuilder(Component.translatable("shapewright.themed_rooms.export"), b -> exportSchematic())
                .tooltip(Tooltip.create(Component.translatable("shapewright.themed_rooms.export.description")))
                .bounds(right - 60 - 4 - 80 - 4 - 80 - 4 - 92, by, 92, 18).build();
        addRenderableWidget(export);
    }

    // ---- actions --------------------------------------------------------------------------------------

    /** Cuts the preview open at a floor (0 is the lowest), or shows the whole building (-1). */
    public void showFloor(int floor) {
        cut = floor;
        preview.layer = room == null || floor < 0 ? -1 : room.cuts()[floor];
        preview.pitch = floor < 0 ? 28 : 48;
        preview.zoom = floor < 0 ? WHOLE_ZOOM : 1.2f;
        rebuildWidgets();
    }

    /** Shows a room and brings it into view in the list. */
    public void select(Room picked) {
        room = picked;
        machines.show(RoomGuide.of(picked));
        int at = 0;
        for (Line line : lines()) {
            if (line.room() == picked) break;
            at += line.height();
        }
        scroll = Math.clamp(scroll, Math.max(0, at + ROW - listH()), Math.max(0, Math.min(at - HEAD, maxScroll())));
        showFloor(-1);
    }

    /** Lights up where one kind of machine goes, as clicking it in the list does. */
    public void showMachine(String id) {
        machines.pick(id);
    }

    private @Nullable RoomGuide.Entry lit;

    /** Hands the preview the spots of the machine pointed at in the list. */
    private void light() {
        RoomGuide.Entry entry = machinesShown() ? machines.marked() : null;
        if (entry == lit) return;
        lit = entry;
        List<int[]> boxes = new ArrayList<>();
        RoomGuide.Frame frame = entry == null ? null : RoomGuide.frame(room, room.design(marked, false, BuildSettings.ReplaceMode.ONLY_AIR));
        for (int i = 0; frame != null && i < entry.boxes(); i++) boxes.add(frame.box(entry.box(i)));
        preview.marks = boxes;
    }

    private ShapeParams design() {
        return room.design(marked, sunk, BuildSettings.CLIENT.getReplaceMode());
    }

    public void place() {
        if (room == null) return;
        ShapeGeneratorScreen.place(design());
        if (minecraft != null) minecraft.setScreen(null);
    }

    private void edit() {
        if (room == null) return;
        onEdit.accept(design(), I18n.get(room.nameKey()));
        onClose();
    }

    /** Exports the picked room as a .schem into schematics/shapewright/ with real machine blocks stamped in place. */
    private void exportSchematic() {
        if (room == null) return;
        try {
            String baseName = room.schematic(false);
            Map<Cell, BlockState> blocks = new java.util.LinkedHashMap<>(SchematicLibrary.states(baseName));
            Map<Cell, String> covers = new java.util.LinkedHashMap<>(SchematicLibrary.covers(baseName));
            int[] size = room.size();
            int ox = -(size[0] / 2), oz = -(size[2] / 2);
            RoomGuide guide = RoomGuide.of(room);
            for (RoomGuide.Entry entry : guide.entries()) {
                if (entry.id() == null || entry.id().isEmpty()) continue;
                ResourceLocation rl = ResourceLocation.tryParse(entry.id());
                if (rl == null) continue;
                Block block = BuiltInRegistries.BLOCK.getOptional(rl).orElse(null);
                if (block == null) continue;
                BlockState state = block.defaultBlockState();
                for (int i = 0; i < entry.boxes(); i++) {
                    int[] b = entry.box(i);
                    if (entry.whole()) {
                        int cx = (b[0] + b[3]) / 2 + ox, cy = b[1], cz = (b[2] + b[5]) / 2 + oz;
                        blocks.put(new Cell(cx, cy, cz), state);
                    } else {
                        for (int y = b[1]; y <= b[4]; y++)
                            for (int z = b[2]; z <= b[5]; z++)
                                for (int x = b[0]; x <= b[3]; x++)
                                    blocks.put(new Cell(x + ox, y, z + oz), state);
                    }
                }
            }
            java.nio.file.Path folder = SchematicLibrary.EXPORT_FOLDER.resolve("shapewright");
            java.nio.file.Path out = folder.resolve(room.id() + ".schem");
            SchematicWriter.write(out, blocks, covers);
            if (minecraft != null && minecraft.player != null) {
                minecraft.player.displayClientMessage(Component.translatable("shapewright.themed_rooms.export.saved", out.toString()), false);
            }
        } catch (Exception e) {
            if (minecraft != null && minecraft.player != null) {
                minecraft.player.displayClientMessage(Component.translatable("shapewright.themed_rooms.export.failed", e.getMessage()), false);
            }
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    // ---- drawing --------------------------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(g, 0, 0, width, height);
        KitUi.panel(g, panelX(), panelY(), panelW, panelH);
        KitUi.divider(g, panelX() + 6, panelY() + 19, panelW - 12);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        KitUi.drawText(g, font, title, panelX() + 8, panelY() + 8, Role.TEXT);
        if (room == null) {
            KitUi.drawText(g, font, I18n.get("shapewright.themed_rooms.none"), listX(), top() + 4, Role.MUTED);
            return;
        }
        int y = top() - scroll;
        g.enableScissor(listX(), top(), listX() + LIST_W, top() + listH());
        for (Line line : lines()) {
            if (y + line.height() <= top() || y >= top() + listH()) {
                y += line.height();
                continue;
            }
            if (line.room() == null) {
                KitUi.drawText(g, font, line.text(), listX(), y + 3, Role.MUTED);
            } else {
                boolean hovered = overList(mouseX, mouseY) && mouseY >= y && mouseY < y + ROW;
                KitUi.row(g, listX(), y, rowW(), ROW, hovered, line.room() == room);
                g.drawString(font, font.plainSubstrByWidth(line.text(), rowW() - 10), listX() + 5, y + 5, KitText.rowText(line.room() == room), false);
            }
            y += line.height();
        }
        g.disableScissor();
        // The list scrolls by pixels: its whole height is the total, what shows is the visible part
        if (maxScroll() > 0) bar.render(g, barX(), top(), listH(), contentH(), listH(), scroll, mouseX, mouseY);
        RoomText t = text();
        y = top() + listH() + RoomTextLayout.GAP;
        // What the player must read comes first and always fits (the list is shorter for it); the description is last
        for (List<FormattedCharSequence> warning : t.warned()) {
            y = drawLines(g, warning, y, KitUi.color(Role.ERROR)) + WARNING_GAP;
        }
        y = drawLines(g, t.stats(), y, KitUi.color(Role.MUTED)) + STATS_GAP;
        int fits = RoomTextLayout.aboutLines(switchY() - top() - RoomTextLayout.BOTTOM, listH(), t.fixedH());
        aboutArea = null;
        if (fits > 0) {
            List<String> about = t.about();
            boolean cut = about.size() > fits;
            for (int i = 0; i < Math.min(fits, about.size()); i++) {
                String line = about.get(i);
                if (cut && i == fits - 1) line = font.plainSubstrByWidth(line, LIST_W - font.width(ELLIPSIS)) + ELLIPSIS;
                g.drawString(font, line, listX(), y + i * RoomTextLayout.LINE, KitUi.color(Role.TEXT), false);
            }
            if (cut) aboutArea = new int[]{listX(), y, listX() + LIST_W, y + fits * RoomTextLayout.LINE};
        }

        light();
        preview.render(g, font, viewX() + 1, viewY() + 1, viewW() - 2, viewH() - 2, ShapeParams.defaults(
                io.github.watdafawx.shapewright.shape.ShapeType.SCHEMATIC).withSchematic(room.schematic(marked))
                .withSubstitutions(design().substitutions()));
        if (machinesShown()) machines.render(g, font, mouseX, mouseY);
        // The description when it had to be cut: all of it, as a tooltip
        if (aboutArea != null && mouseX >= aboutArea[0] && mouseX < aboutArea[2] && mouseY >= aboutArea[1] && mouseY < aboutArea[3]) {
            g.renderTooltip(font, font.split(Component.literal(I18n.get(room.nameKey() + ".description")), 220), mouseX, mouseY);
        }
    }

    private int drawLines(GuiGraphics g, List<FormattedCharSequence> lines, int y, int color) {
        for (FormattedCharSequence line : lines) {
            g.drawString(font, line, listX(), y, color, false);
            y += RoomTextLayout.LINE;
        }
        return y;
    }

    /** The text under the list, split into lines for the column; worked out again only when what it says changes. */
    private record RoomText(Room room, boolean marked, List<Component> warnings, List<List<FormattedCharSequence>> warned,
                            List<FormattedCharSequence> stats, List<String> about) {
        int warningsH() {
            int h = 0;
            for (List<FormattedCharSequence> w : warned) h += w.size() * RoomTextLayout.LINE + WARNING_GAP;
            return h;
        }

        /** The gap under the list, the warnings and the size lines: never cut, whatever the window. */
        int fixedH() { return RoomTextLayout.GAP + warningsH() + stats.size() * RoomTextLayout.LINE + STATS_GAP; }
    }

    private @Nullable RoomText text;
    /** Where the cut description is drawn (x1, y1, x2, y2), for its tooltip; null when all of it shows. */
    private int[] aboutArea;

    private RoomText text() {
        if (room == null) return new RoomText(null, false, List.of(), List.of(), List.of(), List.of());
        List<Component> warnings = warnings();
        if (text != null && text.room() == room && text.marked() == marked && text.warnings().equals(warnings)) return text;
        int[] size = room.size();
        List<FormattedCharSequence> stats = new ArrayList<>(font.split(Component.literal(
                I18n.get("shapewright.themed_rooms.size", size[0], size[2], size[1])), LIST_W));
        stats.addAll(font.split(Component.literal(
                I18n.get("shapewright.themed_rooms.blocks", String.format("%,d", room.count(marked)))), LIST_W));
        List<String> about = font.getSplitter().splitLines(I18n.get(room.nameKey() + ".description"), LIST_W, Style.EMPTY)
                .stream().map(FormattedText::getString).toList();
        return text = new RoomText(room, marked, warnings, warnings.stream().map(w -> font.split(w, LIST_W)).toList(), stats, about);
    }

    /**
     * What stops the room from coming out as designed here: mods that are missing (one warning for all, so it stays short),
     * or the server allows fewer blocks.
     */
    private List<Component> warnings() {
        List<Component> out = new ArrayList<>();
        List<String> missing = room.mods().stream().filter(mod -> !Services.PLATFORM.isModLoaded(mod)).map(ThemedRoomsScreen::modName).toList();
        if (missing.size() == 1) out.add(Component.translatable("shapewright.themed_rooms.no_mod", missing.getFirst()));
        else if (missing.size() > NAMED) out.add(Component.translatable("shapewright.themed_rooms.no_mods_more",
                String.join(", ", missing.subList(0, NAMED)), missing.size() - NAMED));
        else if (!missing.isEmpty()) out.add(Component.translatable("shapewright.themed_rooms.no_mods", String.join(", ", missing)));
        if (minecraft != null && minecraft.player != null) {
            int max = ServerConfig.INSTANCE.getMaxBlocksPlaced(minecraft.player,
                    ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(room.schematic(marked)));
            if (room.count(marked) > max) out.add(Component.translatable("shapewright.themed_rooms.too_many", String.format("%,d", max)));
        }
        return out;
    }

    private static String modName(String mod) {
        String key = "shapewright.themed_rooms.mod." + mod;
        return I18n.exists(key) ? I18n.get(key) : Services.PLATFORM.modName(mod);
    }

    /** A line of the list: a mod's name (no room), or one of its rooms. */
    private record Line(String text, @Nullable Room room) {
        int height() { return room == null ? HEAD : ROW + 1; }
    }

    private static List<Line> lines() {
        List<Line> out = new ArrayList<>();
        String mod = null;
        for (Room r : ThemedRooms.all()) {
            if (!r.mod().equals(mod)) out.add(new Line(modName(r.mod()), null));
            mod = r.mod();
            out.add(new Line(I18n.get(r.nameKey()), r));
        }
        return out;
    }

    // ---- input ----------------------------------------------------------------------------------------

    private boolean overList(double x, double y) {
        return x >= listX() && x < listX() + LIST_W && y >= top() && y < top() + listH();
    }

    private boolean overView(double x, double y) {
        return room != null && x >= viewX() && x < viewX() + viewW() && y >= viewY() && y < viewY() + viewH();
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        if (button != 0) return false;
        if (machinesShown() && machines.mouseClicked(x, y)) return true;
        if (overView(x, y)) return turning = true;
        if (bar.press(x, y, barX(), top(), listH(), contentH(), listH(), scroll, v -> scroll = v)) return true;
        if (!overList(x, y) || x >= listX() + rowW()) return false; // the gap beside the bar is no row
        int at = top() - scroll;
        for (Line line : lines()) {
            if (line.room() != null && y >= at && y < at + ROW) {
                if (line.room() != room) select(line.room());
                return true;
            }
            at += line.height();
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (bar.drag(y, top(), listH(), contentH(), listH(), v -> scroll = v)) return true;
        if (machines.mouseDragged(y)) return true;
        if (!turning) return super.mouseDragged(x, y, button, dx, dy);
        preview.drag(dx, dy);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        machines.mouseReleased();
        turning = false;
        bar.release();
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (overList(x, y) && maxScroll() > 0) {
            scroll = Math.clamp(scroll - (int) Math.round(scrollY * (ROW + 1)), 0, maxScroll());
            return true;
        }
        if (machinesShown() && machines.mouseScrolled(x, y, scrollY)) return true;
        if (!overView(x, y)) return super.mouseScrolled(x, y, scrollX, scrollY);
        preview.scroll(design(), scrollY);
        return true;
    }
}
