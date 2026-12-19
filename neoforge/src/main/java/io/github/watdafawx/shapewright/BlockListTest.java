package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.MaterialsScreen;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.screen.SearchBox;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.core.Component;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.ParentComponent;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static io.github.watdafawx.shapewright.WorldEditorTest.*;

/**
 * The mod's block lists through their real widgets: JEI-style search, right click to clear, dragging the
 * scrollbar, and filling and replacing from a palette in the world editor.
 */
final class BlockListTest {
    private static final BlockBox BOX = new BlockBox(new BlockPos(930, GROUND + 1, 200), new BlockPos(934, GROUND + 3, 204));
    private static final String NAME = "block-lists";

    static SelfTest.Seq scenario() {
        int[] scale = {0};
        BlockPalette[] before = {null};
        SelfTest.Seq seq = new SelfTest.Seq(NAME);
        seq.onServerRun(p -> {
            p.setGameMode(GameType.CREATIVE);
            p.teleportTo(p.serverLevel(), 932.5, GROUND + 10, 192.5, 0, 35);
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            for (BlockPos at : BlockPos.betweenClosed(BOX.min().offset(-1, 0, -1), BOX.max().offset(1, 2, 1))) {
                QuietBlocks.put(p.serverLevel(), at, Blocks.AIR.defaultBlockState(), null);
            }
            p.getInventory().setItem(1, new ItemStack(Blocks.OAK_PLANKS, 64));
            p.getInventory().setItem(2, new ItemStack(Blocks.BRICKS, 64));
        }).waitTicks(SelfTest.SETTLE).run(() -> {
            scale[0] = mc().options.guiScale().get();
            mc().getWindow().setWindowed(1280, 720);
            mc().options.guiScale().set(2);
            mc().resizeDisplay();
            mc().getToasts().clear();
            mc().gui.getChat().clearMessages(false);
            before[0] = PaletteClientState.getPalette();
            PaletteClientState.setPalette(new BlockPalette(BlockPalette.Source.CUSTOM, 0,
                    List.of(Blocks.STONE.asItem(), Blocks.GOLD_BLOCK.asItem(), Blocks.GLASS.asItem()),
                    PalettePattern.LAYERS, 1));
            EditorSession.select(BOX);
            key(KeyBindings.openWorldEditor.getKey().getValue());
        }).waitTicks(20).run(() -> {
            EditorSession.camera().place(new Vec3(932.5, GROUND + 12, 190), 0, 35);
            key(GLFW.GLFW_KEY_1);
        }).waitTicks(5);

        // --- the picker: search, right click, scrollbar ---
        seq.run(() -> clickSlot(0)).waitTicks(5)
                .check("picker-lists-every-block", () -> picked().size() > 500 ? List.of()
                        : List.of(picked().size() + " blocks"))
                .run(() -> search().setValue("@minecraft planks -oak")).waitTicks(5)
                .check("picker-reads-jei-syntax", () -> only(id -> id.startsWith("minecraft:") && !id.contains("oak")))
                .run(() -> search().setValue("#minecraft:planks|&minecraft:bedrock")).waitTicks(5)
                .check("picker-reads-tags-and-alternatives",
                        () -> only(id -> id.endsWith("_planks") || id.equals("minecraft:bedrock")))
                .run(() -> rightClick(search())).waitTicks(5)
                .check("right-click-clears-the-picker", () -> search().getValue().isEmpty() && search().isFocused()
                        && picked().size() > 500 ? List.of() : List.of("search is \"" + search().getValue() + "\""))
                .run(() -> {
                    int x = grid("gridX") + grid("gridW") - 3, bottom = grid("gridY") + grid("gridH") / 20 * 20 - 2;
                    screen().mouseClicked(x, bottom, 0);
                }).waitTicks(5)
                .check("picker-scrollbar-jumps", () -> offset("grid") > 0 ? List.of() : List.of("offset " + offset("grid")))
                .run(() -> {
                    int x = grid("gridX") + grid("gridW") - 3;
                    screen().mouseDragged(x, grid("gridY") - 40, 0, 0, -40);
                    screen().mouseReleased(x, grid("gridY") - 40, 0);
                }).waitTicks(5)
                .check("picker-scrollbar-drags", () -> offset("grid") == 0 ? List.of() : List.of("offset " + offset("grid")));

        // --- fill from a palette ---
        seq.run(() -> pressPlain("shapewright.screen.picker_palette")).waitTicks(10)
                .check("palette-opens-from-the-picker", () -> screen() instanceof PaletteScreen ? List.of()
                        : List.of("screen is " + screen()))
                .run(() -> ((PaletteScreen) screen()).showAdvanced()).waitTicks(5)
                .run(() -> {
                    var grid = find(c -> c.getClass().getSimpleName().equals("GridComponent"));
                    screen().mouseClicked(grid.x() + grid.width() - 3, grid.y() + grid.height() / 20 * 20 - 2, 0);
                }).waitTicks(5)
                .check("palette-scrollbar-jumps", () -> offset("grid") > 0 ? List.of() : List.of("offset " + offset("grid")))
                .run(() -> {
                    var grid = find(c -> c.getClass().getSimpleName().equals("GridComponent"));
                    screen().mouseDragged(grid.x() + grid.width() - 3, grid.y() - 30, 0, 0, -30);
                    screen().mouseReleased(grid.x() + grid.width() - 3, grid.y() - 30, 0);
                }).waitTicks(5)
                .check("palette-scrollbar-drags", () -> offset("grid") == 0 ? List.of() : List.of("offset " + offset("grid")))
                .run(() -> owoSearch().text("gold")).waitTicks(5)
                .run(() -> {
                    var box = (Component) owoSearch();
                    screen().mouseClicked(box.x() + box.width() / 2.0, box.y() + box.height() / 2.0, 1);
                }).waitTicks(5)
                .check("right-click-clears-the-palette-search", () -> ((net.minecraft.client.gui.components.EditBox)
                        (Object) owoSearch()).getValue().isEmpty() ? List.of() : List.of("still typed"))
                .run(() -> pressOwo("shapewright.screen.palette_use")).waitTicks(10)
                .check("slot-names-the-palette", () -> EditorSession.isOpen() && screen() != null
                        && !(screen() instanceof PaletteScreen) ? List.of() : List.of("screen is " + screen()))
                .run(() -> press("fill")).waitTicks(30)
                .check("fill-lays-the-palette-in-layers", () -> {
                    List<String> fails = new ArrayList<>(expectCount(layer(0), Blocks.STONE, 25));
                    fails.addAll(expectCount(layer(1), Blocks.GOLD_BLOCK, 25));
                    fails.addAll(expectCount(layer(2), Blocks.GLASS, 25));
                    return fails;
                });

        // --- replace one block with a hotbar palette, resolved by the server ---
        seq.run(() -> {
                    PaletteClientState.setPalette(new BlockPalette(BlockPalette.Source.HOTBAR, 0b110, List.of(),
                            PalettePattern.CHECKER, 1));
                    clickSlot(1);
                }).waitTicks(5)
                .run(() -> search().setValue("&minecraft:stone")).waitTicks(5)
                .run(BlockListTest::clickFirstCell).waitTicks(5)
                .run(() -> clickSlot(2)).waitTicks(5)
                .run(() -> pressPlain("shapewright.screen.picker_palette")).waitTicks(10)
                .run(() -> pressOwo("shapewright.screen.palette_use")).waitTicks(10)
                .run(() -> press("replace")).waitTicks(30)
                .check("replace-uses-the-hotbar-palette", () -> {
                    List<String> fails = new ArrayList<>(expectCount(layer(0), Blocks.OAK_PLANKS, 13));
                    fails.addAll(expectCount(layer(0), Blocks.BRICKS, 12));
                    fails.addAll(expectCount(layer(1), Blocks.GOLD_BLOCK, 25));
                    return fails;
                });

        // --- the editor's list windows ---
        // Analyze is in the Adjust section, which may be folded away
        seq.run(() -> {
                    if (screen().children().stream().anyMatch(c -> c instanceof AbstractWidget w
                            && w.getMessage().getString().equals(text("adjust.closed")))) press("adjust.closed");
                }).waitTicks(5)
                .run(() -> press("analyze")).waitTicks(10)
                .run(() -> search().setValue("gold")).waitTicks(5)
                .check("analyze-search", () -> row(Blocks.GOLD_BLOCK) != null && row(Blocks.GLASS) == null
                        ? List.of() : List.of("rows not narrowed"))
                .run(() -> rightClick(search())).waitTicks(5)
                .check("right-click-clears-analyze", () -> search().getValue().isEmpty() && row(Blocks.GLASS) != null
                        ? List.of() : List.of("still narrowed"))
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE)).waitTicks(5)
                .run(() -> press("biome")).waitTicks(5)
                .run(() -> {
                    // The bar is along the right of the rows
                    int x = screen().width / 2 + 130 - 6 - 3;
                    int top = screen().height / 2 - Math.min(screen().height - 24, 320) / 2;
                    // Near the foot of the track: the last row ends above the footer
                    screen().mouseClicked(x, top + Math.min(screen().height - 24, 320) - 50, 0);
                    screen().mouseReleased(x, top + Math.min(screen().height - 24, 320) - 50, 0);
                }).waitTicks(5)
                .check("biome-scrollbar-jumps", () -> offset("scroll") > 0 ? List.of() : List.of("offset " + offset("scroll")))
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE)).waitTicks(5)
                .run(() -> {
                    key(GLFW.GLFW_KEY_ESCAPE);
                    key(GLFW.GLFW_KEY_ESCAPE);
                }).waitTicks(10);

        // --- the materials list ---
        seq.run(() -> {
                    Map<Item, Integer> needed = new LinkedHashMap<>();
                    BuiltInRegistries.ITEM.stream().filter(i -> i instanceof BlockItem).limit(60)
                            .forEach(i -> needed.put(i, 64));
                    needed.put(Blocks.GOLD_BLOCK.asItem(), 5);
                    mc().setScreen(new MaterialsScreen(null, needed));
                }).waitTicks(10)
                .run(() -> search().setValue("gold_block")).waitTicks(5)
                .check("materials-search", () -> ((List<?>) field(screen(), "shownRows")).size() == 1
                        ? List.of() : List.of(((List<?>) field(screen(), "shownRows")).size() + " rows"))
                .run(() -> rightClick(search())).waitTicks(5)
                .check("right-click-clears-materials", () -> ((List<?>) field(screen(), "shownRows")).size() == 61
                        ? List.of() : List.of("still narrowed"))
                .run(() -> {
                    int panelW = (int) field(screen(), "panelW"), panelH = (int) field(screen(), "panelH");
                    int x = (screen().width - panelW) / 2 + panelW - 8, top = (screen().height - panelH) / 2 + 48;
                    screen().mouseClicked(x, top + (panelH - 72) / 20 * 20 - 4, 0);
                    screen().mouseReleased(x, top + (panelH - 72) / 20 * 20 - 4, 0);
                }).waitTicks(5)
                .check("materials-scrollbar-jumps", () -> (int) field(screen(), "scroll") > 0 ? List.of()
                        : List.of("not scrolled"))
                .run(() -> {
                    mc().setScreen(null);
                    PaletteClientState.setPalette(before[0]);
                    mc().options.guiScale().set(scale[0]);
                    mc().resizeDisplay();
                });
        return seq;
    }

    private static BlockBox layer(int y) {
        return new BlockBox(BOX.min().above(y), new BlockPos(BOX.max().getX(), BOX.min().getY() + y, BOX.max().getZ()));
    }

    /** The editor's block slots, in the order they are laid out: fill, replace what, replace with. */
    private static void clickSlot(int index) {
        List<AbstractWidget> slots = screen().children().stream()
                .filter(c -> c.getClass().getSimpleName().equals("Slot")).map(c -> (AbstractWidget) c).toList();
        if (slots.size() <= index) {
            SelfTest.fail(NAME, "no slot " + index);
            return;
        }
        AbstractWidget slot = slots.get(index);
        screen().mouseClicked(slot.getX() + 8, slot.getY() + 8, 0);
    }

    private static SearchBox search() {
        for (var child : screen().children()) {
            if (child instanceof SearchBox box) return box;
        }
        throw new IllegalStateException("no search box on " + screen());
    }

    private static void rightClick(AbstractWidget widget) {
        screen().mouseClicked(widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0, 1);
    }

    private static void pressPlain(String key) {
        String label = net.minecraft.network.chat.Component.translatable(key).getString();
        for (var child : screen().children()) {
            if (child instanceof AbstractWidget w && w.getMessage().getString().equals(label)) {
                screen().mouseClicked(w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0, 0);
                return;
            }
        }
        SelfTest.fail(NAME, "no button " + label);
    }

    private static List<Item> picked() {
        if (!(screen() instanceof BlockPickerScreen)) return List.of();
        Object grid = field(screen(), "grid");
        try {
            @SuppressWarnings("unchecked")
            List<Item> items = (List<Item>) grid.getClass().getMethod("items").invoke(grid);
            return items;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> only(Predicate<String> allowed) {
        List<Item> items = picked();
        if (items.isEmpty()) return List.of("nothing found");
        return items.stream().map(i -> BuiltInRegistries.ITEM.getKey(i).toString()).filter(allowed.negate())
                .limit(3).map(id -> "found " + id).toList();
    }

    private static int grid(String method) {
        try {
            var m = BlockPickerScreen.class.getDeclaredMethod(method);
            m.setAccessible(true);
            return (int) m.invoke(screen());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void clickFirstCell() {
        screen().mouseClicked(grid("gridX") + 5, grid("gridY") + 5, 0);
    }

    /** How far the list is scrolled: the screen's own field, or the block grid's. */
    private static int offset(String name) {
        Object value = field(screen(), name);
        return value instanceof Integer i ? i : (int) field(value, "scroll");
    }

    private static Object field(Object target, String name) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // In a superclass
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("no field " + name + " in " + target.getClass());
    }

    private static Component find(Predicate<Component> wanted) {
        try {
            var adapter = BaseOwoScreen.class.getDeclaredField("uiAdapter");
            adapter.setAccessible(true);
            Component found = walk(((OwoUIAdapter<?>) adapter.get(screen())).rootComponent, wanted);
            if (found == null) throw new IllegalStateException("component not found on " + screen());
            return found;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Component walk(Component at, Predicate<Component> wanted) {
        if (wanted.test(at)) return at;
        if (at instanceof ParentComponent parent) {
            for (Component child : parent.children()) {
                Component found = walk(child, wanted);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextBoxComponent owoSearch() {
        // The narrow one on the left is the band width
        return (TextBoxComponent) find(c -> c instanceof TextBoxComponent && c.width() > 100);
    }

    private static void pressOwo(String key) {
        String label = net.minecraft.network.chat.Component.translatable(key).getString();
        Component button = find(c -> c instanceof ButtonComponent b && b.getMessage().getString().equals(label));
        screen().mouseClicked(button.x() + button.width() / 2.0, button.y() + button.height() / 2.0, 0);
    }
}
