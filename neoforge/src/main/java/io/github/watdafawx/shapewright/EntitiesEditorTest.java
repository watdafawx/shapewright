package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.decoration.PaintingVariants;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static io.github.watdafawx.shapewright.WorldEditorTest.GROUND;
import static io.github.watdafawx.shapewright.WorldEditorTest.hasButton;
import static io.github.watdafawx.shapewright.WorldEditorTest.key;
import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.point;
import static io.github.watdafawx.shapewright.WorldEditorTest.press;

/**
 * Item frames, paintings and armour stands going along with the editor's Move, Cut and Paste, and coming
 * back with undo, driven through the editor's buttons and keys. The server world is the judge.
 */
final class EntitiesEditorTest {

    /** A wall with a frame (holding a diamond) and a painting on its north face, a stand in front, on a floor. */
    static final BlockBox BOX = new BlockBox(new BlockPos(1500, GROUND + 1, 1502), new BlockPos(1501, GROUND + 3, 1504));
    static final BlockPos FRAME = new BlockPos(1500, GROUND + 2, 1503), PAINTING = new BlockPos(1501, GROUND + 3, 1503);
    static final Vec3 STAND = new Vec3(1501.5, GROUND + 2, 1502.5);
    /** Where everything here may end up, for counting. */
    static final AABB AREA = new AABB(1488, GROUND - 2, 1490, 1514, GROUND + 12, 1530);
    static final Vec3 VIEW = new Vec3(1501, GROUND + 9, 1494);

    private EntitiesEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-entities");
        UUID[] frameId = {null};
        seq.onServerRun(p -> {
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), 1501, GROUND + 6, 1490, 0, 30);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                })
                .waitTicks(SelfTest.SETTLE)
                .onServerRun(p -> frameId[0] = build(p.serverLevel()))
                .run(() -> {
                    mc().player.getAbilities().flying = true;
                    EditorSession.select(null);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                })
                .waitTicks(10)
                .run(() -> {
                    EditorSession.select(BOX);
                    EditorSession.camera().place(VIEW, 0, 35);
                })
                .waitTicks(10)
                // Move, turned a quarter to the right, beside where it was
                .run(() -> key(GLFW.GLFW_KEY_9))
                .waitTicks(5)
                .check("entities-toggle-is-on", () -> hasButton("entities", on(true)))
                .run(() -> key(GLFW.GLFW_KEY_R))
                .run(() -> press("beside"))
                .waitTicks(10)
                .screenshotStep("entities-move-panel")
                .run(() -> press("apply"))
                .waitTicks(30)
                .check("move-takes-entities-turned", () -> SelfTest.onServer(p -> moved(p.serverLevel(), frameId[0], true)))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-puts-them-back-exactly", () -> SelfTest.onServer(p -> original(p.serverLevel(), frameId[0], true)))
                .run(() -> press("redo"))
                .waitTicks(30)
                .check("redo-moves-them-again", () -> SelfTest.onServer(p -> moved(p.serverLevel(), frameId[0], true)))
                // The diamond is taken out of the moved frame: undo must not give it back
                .onServerRun(p -> frames(p.serverLevel()).getFirst().setItem(ItemStack.EMPTY))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-keeps-the-frame-empty", () -> SelfTest.onServer(p -> original(p.serverLevel(), frameId[0], false)))
                .onServerRun(p -> frames(p.serverLevel()).getFirst().setItem(new ItemStack(Items.DIAMOND)))
                // Switched off, a copy leaves the entities out
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(BOX);
                })
                .waitTicks(5)
                .run(() -> key(GLFW.GLFW_KEY_9))
                .waitTicks(5)
                .run(() -> press("entities"))
                .run(() -> press("copy"))
                .run(() -> press("beside"))
                .waitTicks(5)
                .check("entities-toggle-is-off", () -> hasButton("entities", on(false)))
                .run(() -> press("apply"))
                .waitTicks(30)
                .check("copy-without-entities", () -> SelfTest.onServer(p -> {
                    List<String> f = original(p.serverLevel(), frameId[0], true);
                    f.addAll(count(p.serverLevel(), BOX.move(0, 0, 3), Blocks.STONE_BRICKS, 4));
                    return f;
                }))
                .run(() -> press("undo"))
                .waitTicks(30)
                .run(() -> key(GLFW.GLFW_KEY_9))
                .waitTicks(5)
                .run(() -> {
                    press("entities");
                    press("copy");
                })
                .check("entities-toggle-is-on-again", () -> hasButton("entities", on(true)))
                // Cut takes them with the blocks; paste puts them down elsewhere, once
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(BOX);
                })
                .waitTicks(5)
                .run(() -> press("clip.cut"))
                .waitTicks(30)
                .check("cut-takes-entities", () -> SelfTest.onServer(p -> {
                    List<String> f = new ArrayList<>();
                    ServerLevel level = p.serverLevel();
                    int left = frames(level).size() + all(level, Painting.class).size() + all(level, ArmorStand.class).size();
                    if (left > 0) f.add(left + " entities left after the cut");
                    f.addAll(noDrops(level));
                    return f;
                }))
                .run(() -> EditorSession.camera().place(new Vec3(1501, GROUND + 16, 1512), 0, 60))
                .waitTicks(20)
                .run(() -> point(new Vec3(1501.5, GROUND + 1, 1520.5)))
                .waitTicks(5)
                .run(() -> press("paste"))
                .run(() -> key(GLFW.GLFW_KEY_M))
                .waitTicks(10)
                .screenshotStep("entities-paste-mirrored")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .check("paste-puts-them-down-mirrored", () -> SelfTest.onServer(p -> pasted(p.serverLevel())))
                .run(() -> press("undo"))
                .waitTicks(30)
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-undoes-cut-and-paste", () -> SelfTest.onServer(p -> original(p.serverLevel(), frameId[0], true)))
                .run(() -> key(KeyBindings.openWorldEditor.getKey().getValue()))
                .waitTicks(10)
                .check("editor-closes", () -> EditorSession.isOpen() ? List.of("the editor is still up") : List.of());
        return seq;
    }

    private static String on(boolean on) {
        return Component.translatable(on ? "options.on" : "options.off").getString();
    }

    /** Clears the corner and puts up the wall and what hangs on it. @return the frame's id */
    private static UUID build(ServerLevel level) {
        level.getEntities((Entity) null, AREA, e -> !(e instanceof ServerPlayer)).forEach(Entity::discard);
        for (BlockPos pos : BlockPos.betweenClosed(1490, GROUND + 1, 1492, 1512, GROUND + 8, 1528)) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        for (int x = 1500; x <= 1501; x++) {
            for (int z = 1502; z <= 1504; z++) level.setBlockAndUpdate(new BlockPos(x, GROUND + 1, z), Blocks.STONE.defaultBlockState());
            for (int y = 2; y <= 3; y++) level.setBlockAndUpdate(new BlockPos(x, GROUND + y, 1504), Blocks.STONE_BRICKS.defaultBlockState());
        }
        ItemFrame frame = new ItemFrame(level, FRAME, Direction.NORTH);
        frame.setItem(new ItemStack(Items.DIAMOND));
        level.addFreshEntity(frame);
        var sea = level.registryAccess().registryOrThrow(Registries.PAINTING_VARIANT).getHolderOrThrow(PaintingVariants.SEA);
        level.addFreshEntity(new Painting(level, PAINTING, Direction.NORTH, sea));
        ArmorStand stand = new ArmorStand(level, STAND.x, STAND.y, STAND.z);
        stand.setYRot(30);
        level.addFreshEntity(stand);
        return frame.getUUID();
    }

    private static <T extends Entity> List<T> all(ServerLevel level, Class<T> type) {
        return level.getEntitiesOfClass(type, AREA, e -> !e.isRemoved());
    }

    private static List<ItemFrame> frames(ServerLevel level) {
        return all(level, ItemFrame.class);
    }

    private static List<String> noDrops(ServerLevel level) {
        int drops = all(level, ItemEntity.class).size();
        return drops == 0 ? List.of() : List.of(drops + " items dropped");
    }

    /** One of each, the pictures hanging where they can stay, nothing dropped. */
    private static List<String> single(ServerLevel level, List<String> f) {
        if (frames(level).size() != 1) f.add(frames(level).size() + " frames, not one");
        if (all(level, Painting.class).size() != 1) f.add(all(level, Painting.class).size() + " paintings, not one");
        if (all(level, ArmorStand.class).size() != 1) f.add(all(level, ArmorStand.class).size() + " stands, not one");
        for (HangingEntity h : all(level, HangingEntity.class)) if (!h.survives()) f.add(h + " would fall off");
        f.addAll(noDrops(level));
        return f;
    }

    private static List<String> original(ServerLevel level, UUID frameId, boolean diamond) {
        List<String> f = single(level, new ArrayList<>());
        if (!f.isEmpty()) return f;
        ItemFrame frame = frames(level).getFirst();
        if (!frame.getPos().equals(FRAME) || frame.getDirection() != Direction.NORTH || !frame.getUUID().equals(frameId)) {
            f.add("frame " + frame.getUUID() + " at " + frame.getPos() + " facing " + frame.getDirection());
        }
        if (frame.getItem().is(Items.DIAMOND) != diamond) f.add("the frame holds " + frame.getItem());
        Painting painting = all(level, Painting.class).getFirst();
        if (!painting.getPos().equals(PAINTING) || painting.getDirection() != Direction.NORTH) {
            f.add("painting at " + painting.getPos() + " facing " + painting.getDirection());
        }
        ArmorStand stand = all(level, ArmorStand.class).getFirst();
        if (!stand.position().equals(STAND) || stand.getYRot() != 30) f.add("stand at " + stand.position() + " " + stand.getYRot());
        return f;
    }

    private static List<String> moved(ServerLevel level, UUID frameId, boolean diamond) {
        List<String> f = single(level, new ArrayList<>());
        if (!f.isEmpty()) return f;
        ItemFrame frame = frames(level).getFirst();
        if (frame.getDirection() != Direction.EAST || frame.getPos().equals(FRAME)) {
            f.add("frame at " + frame.getPos() + " facing " + frame.getDirection());
        }
        if (!frame.getUUID().equals(frameId)) f.add("the moved frame is another one");
        if (frame.getItem().is(Items.DIAMOND) != diamond) f.add("the frame holds " + frame.getItem());
        if (all(level, Painting.class).getFirst().getDirection() != Direction.EAST) f.add("the painting was not turned");
        ArmorStand stand = all(level, ArmorStand.class).getFirst();
        if (stand.getYRot() != 120) f.add("the stand faces " + stand.getYRot());
        if (!level.getBlockState(stand.blockPosition().below()).is(Blocks.STONE)) f.add("the stand is not on the moved floor");
        return f;
    }

    /** The cut wall pasted mirrored: frame and painting still on the north face, the stand facing the other way. */
    private static List<String> pasted(ServerLevel level) {
        List<String> f = single(level, new ArrayList<>());
        if (!f.isEmpty()) return f;
        ItemFrame frame = frames(level).getFirst();
        if (frame.getDirection() != Direction.NORTH || !frame.getItem().is(Items.DIAMOND)) {
            f.add("pasted frame faces " + frame.getDirection() + " holding " + frame.getItem());
        }
        if (frame.getPos().getZ() < 1510) f.add("pasted frame at " + frame.getPos() + ", not where pointed");
        ArmorStand stand = all(level, ArmorStand.class).getFirst();
        if (stand.getYRot() != -30) f.add("the pasted stand faces " + stand.getYRot());
        return f;
    }

    private static List<String> count(ServerLevel level, BlockBox box, net.minecraft.world.level.block.Block block, int expected) {
        int n = 0;
        for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) if (level.getBlockState(pos).is(block)) n++;
        return n == expected ? List.of() : List.of(n + " " + block.getName().getString() + " at " + box + ", not " + expected);
    }
}
