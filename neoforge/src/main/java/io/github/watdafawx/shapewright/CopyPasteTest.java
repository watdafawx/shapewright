package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient.AnchorTool;
import io.github.watdafawx.shapewright.clipboard.ClipboardClient;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.network.RedoPacket;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import io.github.watdafawx.shapewright.screen.RadialMenu;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Copy / Paste with real clicks: pick a box, move, turn, mirror, paste, move for real, undo, and what it
 * costs in survival. Expected positions and facings are written out by hand and checked on the server.
 */
final class CopyPasteTest {

    private CopyPasteTest() {}

    /** Low corner of the thing being copied: 3 wide (x), 2 tall, 2 deep (z). */
    private static final BlockPos HOME = new BlockPos(900, -60, 900);
    private static final BlockPos COPY_AT = HOME.offset(8, 0, 0);
    private static final BlockPos TURNED_AT = HOME.offset(-8, 0, 0);
    private static final BlockPos MIRRORED_AT = HOME.offset(0, 0, 8);
    private static final BlockPos MOVED_AT = HOME.offset(8, 0, 8);
    private static final BlockPos SURVIVAL_AT = HOME.offset(-8, 0, 8);
    private static final BlockPos SHIFTED_AT = HOME.offset(-8, 0, 16);

    private static final Item[] COST = {Items.STONE_BRICKS, Items.GOLD_BLOCK, Items.OAK_STAIRS, Items.CHEST, Items.IRON_BLOCK};

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    // --- the thing being copied --------------------------------------------------------------------

    private record Part(int x, int y, int z, Block block, Direction facing) {}

    /** As built. */
    private static final List<Part> AS_BUILT = List.of(
            new Part(0, 0, 0, Blocks.STONE_BRICKS, null),
            new Part(1, 0, 0, Blocks.GOLD_BLOCK, null),
            new Part(2, 0, 0, Blocks.OAK_STAIRS, Direction.EAST),
            new Part(0, 0, 1, Blocks.CHEST, Direction.NORTH),
            new Part(2, 1, 1, Blocks.IRON_BLOCK, null));

    /** A quarter turn clockwise seen from above: the row along east now runs south. */
    private static final List<Part> TURNED = List.of(
            new Part(1, 0, 0, Blocks.STONE_BRICKS, null),
            new Part(1, 0, 1, Blocks.GOLD_BLOCK, null),
            new Part(1, 0, 2, Blocks.OAK_STAIRS, Direction.SOUTH),
            new Part(0, 0, 0, Blocks.CHEST, Direction.EAST),
            new Part(0, 1, 2, Blocks.IRON_BLOCK, null));

    /** Mirrored east to west. */
    private static final List<Part> MIRRORED = List.of(
            new Part(2, 0, 0, Blocks.STONE_BRICKS, null),
            new Part(1, 0, 0, Blocks.GOLD_BLOCK, null),
            new Part(0, 0, 0, Blocks.OAK_STAIRS, Direction.WEST),
            new Part(2, 0, 1, Blocks.CHEST, Direction.NORTH),
            new Part(0, 1, 1, Blocks.IRON_BLOCK, null));

    private static void buildOriginal() {
        SelfTest.onServer(p -> {
            var level = p.serverLevel();
            for (Part part : AS_BUILT) {
                BlockState state = part.block().defaultBlockState();
                if (part.block() == Blocks.OAK_STAIRS) state = state.setValue(StairBlock.FACING, part.facing());
                if (part.block() == Blocks.CHEST) state = state.setValue(ChestBlock.FACING, part.facing());
                level.setBlockAndUpdate(HOME.offset(part.x(), part.y(), part.z()), state);
            }
            if (level.getBlockEntity(HOME.offset(0, 0, 1)) instanceof ChestBlockEntity chest) {
                chest.setItem(0, new ItemStack(Items.DIAMOND, 5));
            }
            return null;
        });
    }

    /** What is wrong with the parts expected at {@code at}; {@code diamonds} is what its chest should hold. */
    private static List<String> standing(BlockPos at, List<Part> parts, int diamonds) {
        return SelfTest.onServer(p -> {
            List<String> f = new ArrayList<>();
            var level = p.serverLevel();
            for (Part part : parts) {
                BlockPos pos = at.offset(part.x(), part.y(), part.z());
                BlockState state = level.getBlockState(pos);
                if (!state.is(part.block())) {
                    f.add(pos.toShortString() + " should be " + part.block().getName().getString()
                            + ", is " + state.getBlock().getName().getString());
                    continue;
                }
                Direction facing = part.block() == Blocks.OAK_STAIRS ? state.getValue(StairBlock.FACING)
                        : part.block() == Blocks.CHEST ? state.getValue(ChestBlock.FACING) : null;
                if (facing != part.facing()) f.add(part.block().getName().getString() + " faces " + facing + ", not " + part.facing());
                if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
                    int n = chest.countItem(Items.DIAMOND);
                    if (n != diamonds) f.add("chest at " + pos.toShortString() + " holds " + n + " diamonds, not " + diamonds);
                }
            }
            return f;
        });
    }

    /** What is left in the 3 x 2 x 3 around {@code at} that should be empty. */
    private static List<String> empty(BlockPos at) {
        return SelfTest.onServer(p -> {
            List<String> f = new ArrayList<>();
            for (BlockPos pos : BlockPos.betweenClosed(at, at.offset(2, 1, 2))) {
                if (!p.serverLevel().getBlockState(pos).isAir()) {
                    f.add(pos.toShortString() + " still has " + p.serverLevel().getBlockState(pos).getBlock().getName().getString());
                }
            }
            return f;
        });
    }

    private static List<String> noDrops() {
        return SelfTest.onServer(p -> {
            int n = p.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(HOME).inflate(40)).size();
            return n == 0 ? List.of() : List.of(n + " item(s) dropped on the ground");
        });
    }

    private static List<String> carries(int ofEach) {
        return SelfTest.onServer(p -> {
            List<String> f = new ArrayList<>();
            for (Item item : COST) {
                int n = p.getInventory().countItem(item);
                if (n != ofEach) f.add("carries " + n + " " + item.getDescription().getString() + ", not " + ofEach);
            }
            if (p.getInventory().countItem(Items.DIAMOND) != 0) f.add("got diamonds out of a copy");
            return f;
        });
    }

    // --- driving the player --------------------------------------------------------------------------

    private static void stand(SelfTest.Seq seq, GameType mode) {
        seq.run(() -> {
                    BuildPipelineClient.clearAnchor();
                    mc().setScreen(null);
                })
                .onServerRun(p -> {
                    p.setGameMode(mode);
                    p.getAbilities().flying = true;
                    p.getAbilities().mayfly = true;
                    p.onUpdateAbilities();
                    p.teleportTo(p.serverLevel(), HOME.getX() + 1.5, HOME.getY() + 6, HOME.getZ() - 5.5, 0, 45);
                })
                .waitTicks(30)
                .run(() -> {
                    mc().player.getAbilities().flying = true;
                    mc().player.getInventory().selected = 8;
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    ModifierSystem.CLIENT.clearModifiers();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.COPY);
                })
                .waitTicks(SelfTest.SETTLE);
    }

    private static void lookAt(SelfTest.Seq seq, Vec3 target) {
        seq.run(() -> {
            Vec3 d = target.subtract(mc().player.getEyePosition());
            mc().player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
            mc().player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        }).waitTicks(5);
    }

    /** One press and release, through the same path as the mouse. */
    private static void press(SelfTest.Seq seq, boolean use) {
        seq.run(() -> key(use).setDown(true)).waitTicks(2).run(() -> key(use).setDown(false)).waitTicks(15);
    }

    private static KeyMapping key(boolean use) {
        return use ? mc().options.keyUse : mc().options.keyAttack;
    }

    /** Clicks the two corners of the original. */
    private static void select(SelfTest.Seq seq, String shot) {
        lookAt(seq, new Vec3(HOME.getX() + 0.5, HOME.getY() + 0.5, HOME.getZ()));
        press(seq, true);
        lookAt(seq, new Vec3(HOME.getX() + 2.5, HOME.getY() + 2, HOME.getZ() + 1.5));
        if (shot != null) seq.check(shot, () -> expect(ClipboardClient.isSelecting(), "the first click set no corner"));
        press(seq, true);
    }

    /** Moves the held copy so its low corner is at {@code target}. */
    private static void carry(SelfTest.Seq seq, BlockPos target) {
        seq.run(() -> {
            BlockPos at = corner();
            if (at != null) {
                BuildPipelineClient.nudgeAnchor(target.getX() - at.getX(), target.getY() - at.getY(), target.getZ() - at.getZ());
            }
        }).waitTicks(10);
    }

    private static BlockPos corner() {
        var set = BuildPipelineClient.getAnchorBlocks();
        if (set == null || set.isEmpty()) return null;
        BlockPos min = null;
        for (BlockPos p : set.keySet()) min = min == null ? p : BlockPos.min(min, p);
        return min;
    }

    private static void tool(AnchorTool wanted) {
        for (int i = 0; i < 12 && BuildPipelineClient.getAnchorTool() != wanted; i++) BuildPipelineClient.cycleAnchorTool(-1);
    }

    private static void paste(SelfTest.Seq seq) {
        seq.run(BuildPipelineClient::buildAnchor).waitTicks(30);
    }

    private static List<String> expect(boolean ok, String otherwise) {
        return ok ? List.of() : List.of(otherwise);
    }

    @SafeVarargs
    private static List<String> all(List<String>... parts) {
        List<String> f = new ArrayList<>();
        for (List<String> part : parts) f.addAll(part);
        return f;
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("copy-paste");
        seq.run(() -> {
            mc().getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc().getWindow().setWindowed(1920, 1080);
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
        });
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.teleportTo(p.serverLevel(), HOME.getX() + 1.5, HOME.getY() + 6, HOME.getZ() - 5.5, 0, 45);
        }).waitTicks(60).run(CopyPasteTest::buildOriginal).waitTicks(10);

        seq.run(() -> {
            RadialMenu.keepOpen = true;
            mc().setScreen(RadialMenu.instance);
        }).waitTicks(10);
        seq.check("wheel-with-copy-mode", () -> expect(mc().screen == RadialMenu.instance, "the wheel did not open"));
        seq.run(() -> {
            RadialMenu.keepOpen = false;
            mc().setScreen(null);
        });

        // Creative: copy, put it somewhere else
        stand(seq, GameType.CREATIVE);
        select(seq, "picking-the-box");
        seq.check("two-clicks-copy-the-box", () -> {
            var set = BuildPipelineClient.getAnchorBlocks();
            return all(expect(BuildPipelineClient.isCopyAnchored(), "nothing is held"),
                    expect(set != null && set.size() == 5, "held " + (set == null ? 0 : set.size()) + " blocks, not 5"),
                    expect(HOME.equals(corner()), "held at " + corner()));
        });
        // The Position tool: look at the ground, right-click, and it goes there without pasting yet
        lookAt(seq, new Vec3(HOME.getX() + 6.5, HOME.getY(), HOME.getZ() + 2.5));
        press(seq, true);
        seq.check("right-click-moves-the-copy-there", () -> {
            BlockPos at = corner();
            return all(expect(at != null && !at.equals(HOME), "it did not move"),
                    expect(BuildPipelineClient.getAnchorTool() == AnchorTool.MOVE, "tool is " + BuildPipelineClient.getAnchorTool()));
        });
        carry(seq, COPY_AT);
        lookAt(seq, Vec3.atCenterOf(COPY_AT.offset(-3, 0, 0)));
        seq.check("copy-held-aside", () -> expect(COPY_AT.equals(corner()), "held at " + corner()));
        press(seq, true);
        seq.waitTicks(20);
        seq.check("right-click-pastes-exactly", () -> all(standing(COPY_AT, AS_BUILT, 5), standing(HOME, AS_BUILT, 5),
                expect(BuildPipelineClient.isCopyAnchored(), "the copy was let go after one paste")));

        // Turned a quarter
        seq.run(() -> {
            tool(AnchorTool.ROTATE);
            BuildPipelineClient.useAnchorTool(1, false);
        }).waitTicks(10);
        carry(seq, TURNED_AT);
        lookAt(seq, Vec3.atCenterOf(TURNED_AT.offset(1, 0, 1)));
        seq.check("turned-preview", () -> expect(TURNED_AT.equals(corner()), "held at " + corner()));
        paste(seq);
        seq.check("turned-paste", () -> all(standing(TURNED_AT, TURNED, 5),
                expect(BuildPipelineClient.getAnchorTool() == AnchorTool.ROTATE,
                        "the paste changed the tool to " + BuildPipelineClient.getAnchorTool())));

        // Turned back, then mirrored (looking away from it, so left and right swap as the player sees them)
        seq.run(() -> {
            tool(AnchorTool.ROTATE);
            BuildPipelineClient.useAnchorTool(-1, false);
            mc().player.setYRot(0);
            mc().player.setXRot(-70);
        }).waitTicks(10).run(() -> {
            tool(AnchorTool.FLIP);
            BuildPipelineClient.useAnchorTool(1, false);
        }).waitTicks(10);
        carry(seq, MIRRORED_AT);
        lookAt(seq, Vec3.atCenterOf(MIRRORED_AT.offset(1, 0, 0)));
        seq.check("mirrored-preview", () -> expect(MIRRORED_AT.equals(corner()), "held at " + corner()));
        paste(seq);
        seq.check("mirrored-paste", () -> standing(MIRRORED_AT, MIRRORED, 5));
        seq.run(BuildPipelineClient::clearAnchor);

        // A new copy starts with the tool last picked, and disabling the mode drops it
        stand(seq, GameType.CREATIVE);
        select(seq, null);
        seq.check("new-copy-keeps-the-picked-tool", () -> expect(BuildPipelineClient.getAnchorTool() == AnchorTool.FLIP,
                "tool is " + BuildPipelineClient.getAnchorTool()));
        seq.run(() -> BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED)).waitTicks(10);
        seq.check("disabling-drops-the-copy", () -> all(
                expect(!BuildPipelineClient.previewLocked, "still anchored"),
                expect(!ClipboardClient.hasCopy(), "still holds a copy")));

        // Move: the original goes, its chest keeps what is in it, nothing is doubled
        stand(seq, GameType.CREATIVE);
        select(seq, null);
        seq.run(() -> {
            tool(AnchorTool.CUT);
            BuildPipelineClient.useAnchorTool(1, false);
        });
        carry(seq, MOVED_AT);
        lookAt(seq, Vec3.atCenterOf(HOME.offset(1, 0, 1)));
        seq.check("move-preview", () -> expect(ClipboardClient.isCut(), "still set to copy"));
        paste(seq);
        seq.check("move-takes-the-original", () -> all(standing(MOVED_AT, AS_BUILT, 5), empty(HOME), noDrops(),
                expect(!BuildPipelineClient.isCopyAnchored(), "still holding a moved copy")));
        seq.run(() -> Services.NETWORK.sendPayloadToServer(new UndoPacket())).waitTicks(30);
        seq.check("undo-puts-it-back", () -> all(standing(HOME, AS_BUILT, 5), empty(MOVED_AT), noDrops()));
        seq.run(() -> Services.NETWORK.sendPayloadToServer(new RedoPacket(1))).waitTicks(30);
        seq.check("redo-moves-it-again", () -> all(standing(MOVED_AT, AS_BUILT, 5), empty(HOME), noDrops()));
        seq.run(() -> Services.NETWORK.sendPayloadToServer(new UndoPacket())).waitTicks(30);
        seq.check("undo-again", () -> all(standing(HOME, AS_BUILT, 5), empty(MOVED_AT)));

        // Survival with nothing to pay with
        seq.onServerRun(SelfTest::clearPlayer);
        stand(seq, GameType.SURVIVAL);
        select(seq, null);
        carry(seq, SURVIVAL_AT);
        lookAt(seq, Vec3.atCenterOf(SURVIVAL_AT.offset(1, 0, 0)));
        seq.check("survival-without-materials-preview", () -> expect(SURVIVAL_AT.equals(corner()), "held at " + corner()));
        paste(seq);
        seq.check("survival-without-materials-pastes-nothing", () -> empty(SURVIVAL_AT));

        // With exactly enough: all of it, paid for, and the chest comes out empty
        seq.onServerRun(p -> {
            for (int i = 0; i < COST.length; i++) p.getInventory().setItem(i, new ItemStack(COST[i], 1));
        }).waitTicks(20);
        paste(seq);
        seq.check("survival-paste-costs-the-blocks", () -> all(standing(SURVIVAL_AT, AS_BUILT, 0), carries(0)));
        seq.run(() -> Services.NETWORK.sendPayloadToServer(new UndoPacket())).waitTicks(30);
        seq.check("survival-undo-refunds", () -> all(empty(SURVIVAL_AT), carries(1), noDrops()));
        seq.run(() -> Services.NETWORK.sendPayloadToServer(new RedoPacket(1))).waitTicks(30);
        seq.check("survival-redo-pays-again", () -> all(standing(SURVIVAL_AT, AS_BUILT, 0), carries(0)));
        seq.run(BuildPipelineClient::clearAnchor);

        // Survival may not move blocks the player did not place. The creative move and its undo above put the
        // original on the player's record, so forget that first.
        seq.onServerRun(p -> PlacedBlockTracker.clearPlayer(p.getUUID()));
        stand(seq, GameType.SURVIVAL);
        select(seq, null);
        seq.run(() -> {
            tool(AnchorTool.CUT);
            BuildPipelineClient.useAnchorTool(1, false);
        });
        carry(seq, SHIFTED_AT);
        paste(seq);
        seq.check("survival-cannot-move-the-worlds-blocks", () -> all(standing(HOME, AS_BUILT, 5), empty(SHIFTED_AT)));
        // The same click once they are the player's own: moved for free, contents and all
        seq.onServerRun(p -> PlacedBlockTracker.trackAll(p.getUUID(), p.serverLevel().dimension(),
                AS_BUILT.stream().map(part -> HOME.offset(part.x(), part.y(), part.z())).toList()));
        paste(seq);
        seq.check("survival-moves-your-own-blocks", () -> all(standing(SHIFTED_AT, AS_BUILT, 5), empty(HOME), noDrops()));
        seq.run(BuildPipelineClient::clearAnchor);

        seq.run(() -> {
            BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
        }).onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
        });
        return seq;
    }
}
