package io.github.watdafawx.shapewright;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.screen.ShapePreview;
import io.github.watdafawx.shapewright.shape.SchematicCrop;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Crop box in the Shape Generator: a schematic with two towers, the box shown, the high-x face dragged with real mouse
 * events until the right tower is cut away. Oracle: the generated cells (only the left tower, centered), not the picture.
 */
final class CropShots {

    private CropShots() {}

    private static final String SCHEMATIC = "EbCrop";
    /** Left tower 6 x 12 x 6 at x 0..5, the right one 6 x 18 x 6 at x 12..17: any cut of 6 to 12 blocks off the high x side leaves only the left. */
    private static final int LEFT_BLOCKS = 6 * 12 * 6;

    private static ShapeGeneratorScreen screen() {
        return Minecraft.getInstance().screen instanceof ShapeGeneratorScreen s ? s : null;
    }

    private static Object field(Object target, String name) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    private static Object call(Object target, String name, Class<?>[] types, Object... args) {
        try {
            var m = target.getClass().getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    private static ShapePreview preview(ShapeGeneratorScreen s) {
        return (ShapePreview) field(s, "preview");
    }

    private static ShapeParams params(ShapeGeneratorScreen s) {
        return (ShapeParams) field(s, "params");
    }

    private static void toggleCrop() {
        call(screen(), "toggleCrop", new Class<?>[0]);
    }

    /** Screen position of a point of the box in the last drawn 3D view. */
    private static float[] project(ShapePreview p, float x, float y, float z) {
        return (float[]) call(p, "project", new Class<?>[]{float.class, float.class, float.class}, x, y, z);
    }

    private static float[] faceCenter(ShapePreview p, int axis, boolean high) {
        return (float[]) call(p, "faceCenter", new Class<?>[]{int.class, boolean.class}, axis, high);
    }

    /** Writes the two-tower schematic, points the library at it and opens the generator on it. */
    private static void fixture() {
        Minecraft mc = Minecraft.getInstance();
        Path folder = mc.gameDirectory.toPath().resolve("eb-crop");
        Map<Cell, BlockState> blocks = new HashMap<>();
        for (int x = 0; x < 6; x++) for (int y = 0; y < 12; y++) for (int z = 0; z < 6; z++) {
            blocks.put(new Cell(x, y, z), (x + y + z) % 5 == 0 ? Blocks.CHISELED_STONE_BRICKS.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState());
        }
        for (int x = 12; x < 18; x++) for (int y = 0; y < 18; y++) for (int z = 0; z < 6; z++) {
            blocks.put(new Cell(x, y, z), y % 6 == 5 ? Blocks.GOLD_BLOCK.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState());
        }
        try {
            SchematicWriter.write(folder.resolve(SCHEMATIC + ".schem"), blocks);
        } catch (java.io.IOException e) {
            SelfTest.fail("schematic-crop", "cannot write the fixture: " + e);
        }
        SchematicLibrary.setExtraFolders(List.of(folder));
        SchematicLibrary.refresh();
        mc.getWindow().setWindowed(1920, 1080);
        mc.options.guiScale().set(2);
        mc.resizeDisplay();
        ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(SCHEMATIC));
        mc.setScreen(new ShapeGeneratorScreen());
    }

    static SelfTest.Seq scenario() {
        double[] at = new double[4]; // where the mouse is, and the unit step along the drag
        return new SelfTest.Seq("schematic-crop")
                .run(CropShots::fixture)
                .waitUntil(() -> screen() != null && preview(screen()).sizeText(params(screen())).contains("×"), 200, "the schematic never loaded")
                .waitTicks(10)
                .screenshotStep("crop-0-whole")
                .run(CropShots::toggleCrop)
                .waitUntil(() -> screen() != null && preview(screen()).hasCropBox(), 100, "the crop box never showed")
                .waitTicks(10)
                .screenshotStep("crop-1-box")
                // Press on the dot of the high-x face, then pull it along the screen direction of -x
                .run(() -> {
                    ShapeGeneratorScreen s = screen();
                    ShapePreview p = preview(s);
                    float[] c = faceCenter(p, 0, true);
                    float[] a = project(p, c[0], c[1], c[2]);
                    float[] b = project(p, c[0] - 1, c[1], c[2]);
                    double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
                    at[0] = a[0];
                    at[1] = a[1];
                    at[2] = len < 1e-3 ? -1 : (b[0] - a[0]) / len;
                    at[3] = len < 1e-3 ? 0 : (b[1] - a[1]) / len;
                    s.mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(2)
                .run(() -> SelfTest.log("crop: dragging from " + Math.round(at[0]) + "," + Math.round(at[1]) + " along " + at[2] + "," + at[3]))
                .then(() -> {
                    SelfTest.Seq drag = new SelfTest.Seq("crop-drag");
                    for (int i = 0; i < 60; i++) {
                        drag.run(() -> {
                            ShapeGeneratorScreen s = screen();
                            if (s == null || SchematicCrop.trim(params(s), 0, true) >= 6) return;
                            at[0] += at[2] * 3;
                            at[1] += at[3] * 3;
                            s.mouseDragged(at[0], at[1], 0, at[2] * 3, at[3] * 3);
                        }).waitTicks(1);
                    }
                    return drag;
                })
                .run(() -> {
                    ShapeGeneratorScreen s = screen();
                    if (s != null) s.mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(10)
                .screenshotStep("crop-2-dragged")
                .check("crop-drag-sets-trim", () -> {
                    ShapeGeneratorScreen s = screen();
                    if (s == null) return List.of("screen closed");
                    int trim = SchematicCrop.trim(params(s), 0, true);
                    return trim >= 6 && trim <= 12 ? List.of() : List.of("crop_x1 is " + trim + ", wanted 6 to 12");
                })
                .run(CropShots::toggleCrop)
                .waitTicks(30)
                .screenshotStep("crop-3-result")
                .check("crop-result-is-the-left-tower", () -> {
                    ShapeGeneratorScreen s = screen();
                    if (s == null) return List.of("screen closed");
                    List<Cell> cells = ShapeGenerator.generate(params(s), 1000, SchematicLibrary::cells);
                    int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
                    for (Cell c : cells) {
                        minX = Math.min(minX, c.x()); maxX = Math.max(maxX, c.x());
                        minY = Math.min(minY, c.y()); maxY = Math.max(maxY, c.y());
                    }
                    if (cells.size() != LEFT_BLOCKS) return List.of("kept " + cells.size() + " blocks, wanted " + LEFT_BLOCKS);
                    if (maxY - minY != 11) return List.of("height " + (maxY - minY + 1));
                    // x was cut, so the tower is centered like a loaded schematic (6 wide: -3..2)
                    return minX == -3 && maxX == 2 ? List.of() : List.of("x runs " + minX + ".." + maxX + ", wanted -3..2");
                })
                .run(() -> {
                    Minecraft.getInstance().setScreen(null);
                    SchematicLibrary.setExtraFolders(List.of());
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    /** The same two towers in the Front view: the box's high-x edge is pulled in with real mouse events. */
    static SelfTest.Seq sliceScenario() {
        double[] at = new double[2];
        return new SelfTest.Seq("schematic-crop-slice")
                .run(CropShots::fixture)
                .waitUntil(() -> screen() != null && preview(screen()).sizeText(params(screen())).contains("×"), 200, "the schematic never loaded")
                .run(() -> preview(screen()).view = ShapePreview.View.FRONT)
                .waitTicks(10)
                .run(CropShots::toggleCrop)
                .waitUntil(() -> screen() != null && preview(screen()).hasCropBox(), 100, "the crop box never showed")
                .waitTicks(10)
                .screenshotStep("slice-1-box")
                // Press on the middle of the box's right edge (the high x side), then pull it left
                .run(() -> {
                    ShapeGeneratorScreen s = screen();
                    float[] r = (float[]) call(preview(s), "sliceRect", new Class<?>[0]);
                    if (r == null) SelfTest.fail("schematic-crop-slice", "no slice box was drawn");
                    at[0] = r[2];
                    at[1] = (r[1] + r[3]) / 2;
                    SelfTest.log("slice: edge at " + Math.round(at[0]) + "," + Math.round(at[1]) + " picks " + preview(s).pickCrop(at[0], at[1]));
                    s.mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(2)
                .then(() -> {
                    SelfTest.Seq drag = new SelfTest.Seq("slice-drag");
                    for (int i = 0; i < 80; i++) {
                        drag.run(() -> {
                            ShapeGeneratorScreen s = screen();
                            if (s == null || SchematicCrop.trim(params(s), 0, true) >= 6) return;
                            at[0] -= 3;
                            s.mouseDragged(at[0], at[1], 0, -3, 0);
                        }).waitTicks(1);
                    }
                    return drag;
                })
                .run(() -> {
                    ShapeGeneratorScreen s = screen();
                    if (s != null) s.mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(10)
                .screenshotStep("slice-2-dragged")
                .check("slice-drag-sets-trim", () -> {
                    ShapeGeneratorScreen s = screen();
                    if (s == null) return List.of("screen closed");
                    int trim = SchematicCrop.trim(params(s), 0, true);
                    return trim >= 6 && trim <= 12 ? List.of() : List.of("crop_x1 is " + trim + ", wanted 6 to 12");
                })
                .run(() -> {
                    Minecraft.getInstance().setScreen(null);
                    SchematicLibrary.setExtraFolders(List.of());
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    /** Which vanilla block states draw with the missing-texture sprite (logged, one line per block). */
    static SelfTest.Seq missingScenario() {
        return new SelfTest.Seq("missing-sprites")
                .check("list-missing-sprites", () -> {
                    Minecraft mc = Minecraft.getInstance();
                    var missingName = net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation();
                    var random = net.minecraft.util.RandomSource.create();
                    java.util.TreeSet<String> bad = new java.util.TreeSet<>();
                    for (var block : net.minecraft.core.registries.BuiltInRegistries.BLOCK) {
                        var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block);
                        if (!id.getNamespace().equals("minecraft")) continue;
                        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                            if (state.getRenderShape() != net.minecraft.world.level.block.RenderShape.MODEL) continue;
                            var model = mc.getBlockRenderer().getBlockModel(state);
                            boolean missing = model == mc.getModelManager().getMissingModel();
                            for (int i = 0; i <= 6 && !missing; i++) {
                                var dir = i == 6 ? null : net.minecraft.core.Direction.values()[i];
                                for (var quad : model.getQuads(state, dir, random)) {
                                    if (quad.getSprite().contents().name().equals(missingName)) { missing = true; break; }
                                }
                            }
                            if (missing) { bad.add(id.toString()); break; }
                        }
                    }
                    SelfTest.log("missing-sprites: " + bad.size() + " blocks: " + String.join(",", bad));
                    return List.of();
                });
    }
}
