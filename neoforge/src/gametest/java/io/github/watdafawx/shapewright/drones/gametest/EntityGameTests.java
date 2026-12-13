package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorMoveC2SPacket;
import io.github.watdafawx.shapewright.network.EditorPasteC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.decoration.PaintingVariants;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Item frames, paintings and armour stands carried by the editor's move, copy, paste and delete, and given
 * back by undo and redo exactly once: never an item twice.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class EntityGameTests {

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        return player;
    }

    private static BlockBox box(GameTestHelper helper, int x0, int y0, int z0, int x1, int y1, int z1) {
        return new BlockBox(helper.absolutePos(new BlockPos(x0, y0, z0)), helper.absolutePos(new BlockPos(x1, y1, z1)));
    }

    /**
     * A two by two stone wall at z = 4 on a floor, an item frame holding a diamond on its north face, a
     * painting two wide above it, and an armour stand on the floor in front, turned 30 degrees.
     * The selection around it all is x 2 to 3, y 1 to 3, z 2 to 4.
     */
    private static void scene(GameTestHelper helper) {
        for (int x = 2; x <= 3; x++) {
            for (int y = 2; y <= 3; y++) helper.setBlock(new BlockPos(x, y, 4), Blocks.STONE);
            for (int z = 2; z <= 3; z++) helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
        }
        var level = helper.getLevel();
        ItemFrame frame = new ItemFrame(level, helper.absolutePos(new BlockPos(2, 2, 3)), Direction.NORTH);
        frame.setItem(new ItemStack(Items.DIAMOND));
        frame.setRotation(3);
        level.addFreshEntity(frame);
        var sea = level.registryAccess().registryOrThrow(Registries.PAINTING_VARIANT).getHolderOrThrow(PaintingVariants.SEA);
        level.addFreshEntity(new Painting(level, helper.absolutePos(new BlockPos(3, 3, 3)), Direction.NORTH, sea));
        Vec3 feet = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 2)));
        ArmorStand stand = new ArmorStand(level, feet.x, feet.y, feet.z);
        stand.setYRot(30);
        level.addFreshEntity(stand);
    }

    private static BlockBox sceneBox(GameTestHelper helper) {
        return box(helper, 2, 1, 2, 3, 3, 4);
    }

    private static AABB area(GameTestHelper helper) {
        return AABB.encapsulatingFullBlocks(helper.absolutePos(BlockPos.ZERO), helper.absolutePos(new BlockPos(7, 7, 7)));
    }

    private static <T extends Entity> List<T> all(GameTestHelper helper, Class<T> type) {
        return helper.getLevel().getEntitiesOfClass(type, area(helper), e -> !e.isRemoved());
    }

    private static <T extends Entity> T one(GameTestHelper helper, Class<T> type, String step) {
        List<T> found = all(helper, type);
        helper.assertTrue(found.size() == 1, step + ": " + found.size() + " " + type.getSimpleName() + " instead of one");
        return found.getFirst();
    }

    /** Everything about where the three are and what the frame holds, to compare before and after. */
    private record Seen(BlockPos framePos, Direction frameFacing, ItemStack held, int rotation, UUID frameId,
                        BlockPos paintingPos, Direction paintingFacing, Vec3 standAt, float standYaw) {
        static Seen of(GameTestHelper helper, String step) {
            ItemFrame frame = one(helper, ItemFrame.class, step);
            Painting painting = one(helper, Painting.class, step);
            ArmorStand stand = one(helper, ArmorStand.class, step);
            return new Seen(frame.getPos(), frame.getDirection(), frame.getItem().copy(), frame.getRotation(), frame.getUUID(),
                    painting.getPos(), painting.getDirection(), stand.position(), stand.getYRot());
        }

        void same(GameTestHelper helper, Seen other, String step) {
            helper.assertTrue(framePos.equals(other.framePos) && frameFacing == other.frameFacing
                    && ItemStack.matches(held, other.held) && rotation == other.rotation && frameId.equals(other.frameId),
                    step + ": frame " + this + " instead of " + other);
            helper.assertTrue(paintingPos.equals(other.paintingPos) && paintingFacing == other.paintingFacing,
                    step + ": painting at " + paintingPos + " " + paintingFacing + " instead of " + other.paintingPos);
            helper.assertTrue(standAt.equals(other.standAt) && standYaw == other.standYaw,
                    step + ": stand at " + standAt + " " + standYaw + " instead of " + other.standAt + " " + other.standYaw);
        }
    }

    private static void noDrops(GameTestHelper helper, String step) {
        int drops = all(helper, ItemEntity.class).size();
        helper.assertTrue(drops == 0, step + ": " + drops + " items dropped");
    }

    /** Hanging where it can stay, on a block that is there. */
    private static void hangs(GameTestHelper helper, Entity e, String step) {
        helper.assertTrue(e instanceof net.minecraft.world.entity.decoration.HangingEntity h && h.survives(),
                step + ": " + e + " would fall off");
    }

    private static void move(ServerPlayer player, MoveRequest request) {
        EditorServer.handleMove(new EditorMoveC2SPacket(request), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void undo(ServerPlayer player) {
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static void redo(ServerPlayer player) {
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
    }

    private static void copy(ServerPlayer player, BlockBox box) {
        EditorServer.handleCopy(new EditorCopyC2SPacket(box, 0), player);
    }

    private static void paste(ServerPlayer player, BlockPos to, Clip.Transform turned, boolean entities) {
        EditorServer.handlePaste(new EditorPasteC2SPacket(to, turned, false, entities), player);
        BuildQueue.finish(player.getUUID());
    }

    private static void delete(ServerPlayer player, BlockBox box) {
        EditorServer.handleEdit(EditRequest.delete(box), player);
        BuildQueue.finish(player.getUUID());
    }

    /** The world kept between runs: nothing of this test's may be left for the next. */
    private static void clear(GameTestHelper helper) {
        helper.getLevel().getEntities((Entity) null, area(helper), e -> !(e instanceof ServerPlayer)).forEach(Entity::discard);
    }

    /** A quarter turn: the frame and painting face east on the turned wall, the stand turned with them. */
    @GameTest(template = "empty8")
    public static void editorMoveTakesEntities(GameTestHelper helper) {
        scene(helper);
        ServerPlayer player = creator(helper, "editor-entity-move");
        Seen before = Seen.of(helper, "before");
        BlockBox box = sceneBox(helper);
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE.turn(1), helper.absolutePos(new BlockPos(2, 1, 5)), false, false));

        ItemFrame frame = one(helper, ItemFrame.class, "moved");
        Painting painting = one(helper, Painting.class, "moved");
        ArmorStand stand = one(helper, ArmorStand.class, "moved");
        helper.assertTrue(frame.getDirection() == Direction.EAST && painting.getDirection() == Direction.EAST,
                "facing " + frame.getDirection() + " and " + painting.getDirection() + ", not east");
        helper.assertTrue(frame.getItem().is(Items.DIAMOND) && frame.getRotation() == 3, "frame holds " + frame.getItem());
        helper.assertTrue(frame.getUUID().equals(before.frameId()), "a moved frame is the same frame");
        hangs(helper, frame, "moved");
        hangs(helper, painting, "moved");
        helper.assertTrue(stand.getYRot() == 120, "stand turned to " + stand.getYRot());
        helper.assertTrue(helper.getLevel().getBlockState(stand.blockPosition().below()).is(Blocks.STONE),
                "stand does not stand on the moved floor");
        noDrops(helper, "moved");
        Seen moved = Seen.of(helper, "moved");

        undo(player);
        Seen.of(helper, "undo").same(helper, before, "undo");
        noDrops(helper, "undo");
        redo(player);
        Seen.of(helper, "redo").same(helper, moved, "redo");
        undo(player);
        Seen.of(helper, "undo again").same(helper, before, "undo again");
        noDrops(helper, "undo again");

        // Left behind when switched off
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE, box.min().south(3), false, false, 1, false));
        helper.assertTrue(one(helper, ItemFrame.class, "switched off").getPos().equals(before.framePos()), "the frame went along");
        helper.assertTrue(one(helper, ArmorStand.class, "switched off").position().equals(before.standAt()), "the stand went along");
        undo(player);
        clear(helper);
        helper.succeed();
    }

    /** Whatever happened to an entity between the edit and the undo, no item comes out of it twice. */
    @GameTest(template = "empty8")
    public static void editorUndoNeverDuplicates(GameTestHelper helper) {
        scene(helper);
        ServerPlayer player = creator(helper, "editor-entity-dupe");
        BlockBox box = sceneBox(helper);

        // The diamond is taken out of the moved frame: the frame goes back without it
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE, box.min().east(3), false, false));
        one(helper, ItemFrame.class, "moved").setItem(ItemStack.EMPTY);
        undo(player);
        helper.assertTrue(one(helper, ItemFrame.class, "undo").getItem().isEmpty(), "the diamond came back");
        redo(player);
        helper.assertTrue(one(helper, ItemFrame.class, "redo").getItem().isEmpty(), "the diamond came back on redo");
        undo(player);
        one(helper, ItemFrame.class, "undo").setItem(new ItemStack(Items.DIAMOND));

        // The moved frame is broken by someone else: undo does not make the original again
        move(player, new MoveRequest(box, 0, Clip.Transform.NONE, box.min().east(3), false, false));
        one(helper, ItemFrame.class, "moved").discard();
        undo(player);
        helper.assertTrue(all(helper, ItemFrame.class).isEmpty(), "a frame broken after a move came back");
        one(helper, Painting.class, "undo");
        one(helper, ArmorStand.class, "undo");
        redo(player);
        helper.assertTrue(all(helper, ItemFrame.class).isEmpty(), "a frame broken after a move came back on redo");
        undo(player);

        // A pasted copy that is broken stays broken; the original is untouched
        ItemFrame original = new ItemFrame(helper.getLevel(), helper.absolutePos(new BlockPos(2, 2, 3)), Direction.NORTH);
        original.setItem(new ItemStack(Items.DIAMOND));
        helper.getLevel().addFreshEntity(original);
        copy(player, box);
        paste(player, box.min().east(3), Clip.Transform.NONE, true);
        helper.assertTrue(all(helper, ItemFrame.class).size() == 2, "the copy has no frame");
        all(helper, ItemFrame.class).stream().filter(f -> f != original).forEach(Entity::discard);
        undo(player);
        redo(player);
        helper.assertTrue(all(helper, ItemFrame.class).size() == 1, all(helper, ItemFrame.class).size() + " frames after a broken copy");
        helper.assertTrue(original.isAlive() && original.getItem().is(Items.DIAMOND), "the original changed");
        undo(player);
        noDrops(helper, "end");
        clear(helper);
        helper.succeed();
    }

    /** Delete takes what Copy takes; Cut (a copy, then Delete) pastes them elsewhere once. */
    @GameTest(template = "empty8")
    public static void editorDeleteAndCutTakeEntities(GameTestHelper helper) {
        scene(helper);
        ServerPlayer player = creator(helper, "editor-entity-delete");
        Seen before = Seen.of(helper, "before");
        BlockBox box = sceneBox(helper);

        delete(player, box);
        helper.assertTrue(all(helper, ItemFrame.class).isEmpty() && all(helper, Painting.class).isEmpty()
                && all(helper, ArmorStand.class).isEmpty(), "delete left entities");
        noDrops(helper, "delete");
        undo(player);
        Seen.of(helper, "undo delete").same(helper, before, "undo delete");
        redo(player);
        helper.assertTrue(all(helper, ItemFrame.class).isEmpty(), "redo left the frame");
        undo(player);
        Seen.of(helper, "undo delete again").same(helper, before, "undo delete again");

        // Cut
        copy(player, box);
        delete(player, box);
        paste(player, box.min().east(3), Clip.Transform.NONE, true);
        ItemFrame pasted = one(helper, ItemFrame.class, "cut and paste");
        helper.assertTrue(pasted.getItem().is(Items.DIAMOND) && pasted.getPos().equals(before.framePos().east(3)),
                "pasted frame " + pasted.getPos() + " holds " + pasted.getItem());
        hangs(helper, pasted, "pasted");
        one(helper, Painting.class, "cut and paste");
        one(helper, ArmorStand.class, "cut and paste");
        noDrops(helper, "cut");
        undo(player);
        undo(player);
        Seen.of(helper, "undo cut").same(helper, before, "undo cut");
        clear(helper);
        helper.succeed();
    }

    /** Pasted mirrored east to west and upside down, pictures stay on their wall and the stand turns. */
    @GameTest(template = "empty8")
    public static void editorPasteMirrorsEntities(GameTestHelper helper) {
        scene(helper);
        ServerPlayer player = creator(helper, "editor-entity-mirror");
        BlockBox box = sceneBox(helper);
        copy(player, box);
        clear(helper);

        paste(player, box.min().east(3), Clip.Transform.NONE.flip(Direction.Axis.X), true);
        Painting painting = one(helper, Painting.class, "mirrored");
        hangs(helper, painting, "mirrored");
        hangs(helper, one(helper, ItemFrame.class, "mirrored"), "mirrored frame");
        // The frame was on the west block of the wall, so now it is on the east one
        helper.assertTrue(one(helper, ItemFrame.class, "mirrored").getPos().equals(helper.absolutePos(new BlockPos(6, 2, 3))),
                "frame at " + one(helper, ItemFrame.class, "mirrored").getPos());
        helper.assertTrue(one(helper, ArmorStand.class, "mirrored").getYRot() == -30,
                "stand faces " + one(helper, ArmorStand.class, "mirrored").getYRot());
        undo(player);
        helper.assertTrue(all(helper, Painting.class).isEmpty(), "undo left the pasted painting");

        paste(player, box.min().east(3), Clip.Transform.NONE.flip(Direction.Axis.Y), true);
        hangs(helper, one(helper, Painting.class, "upside down"), "upside down");
        hangs(helper, one(helper, ItemFrame.class, "upside down"), "upside down frame");
        undo(player);
        noDrops(helper, "end");
        clear(helper);
        helper.succeed();
    }

    /** A frame on a claimed wall is neither moved, nor copied out with its item. */
    @GameTest(template = "empty8")
    public static void editorLeavesClaimedEntities(GameTestHelper helper) {
        scene(helper);
        ServerPlayer player = creator(helper, "editor-entity-claim");
        BlockBox box = sceneBox(helper);
        BlockPos wall = helper.absolutePos(new BlockPos(2, 2, 4));
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPos().equals(wall)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, claim);
        try {
            copy(player, box);
            delete(player, box);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        ItemFrame frame = one(helper, ItemFrame.class, "claimed");
        helper.assertTrue(frame.getPos().equals(wall.north()) && frame.getItem().is(Items.DIAMOND), "the claimed frame was taken");
        paste(player, box.min().east(3), Clip.Transform.NONE, true);
        helper.assertTrue(all(helper, ItemFrame.class).size() == 1, "the claimed frame was copied out");
        clear(helper);
        helper.succeed();
    }
}
