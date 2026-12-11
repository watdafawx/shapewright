package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient.AnchorTool;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * How the anchored preview behaves under the hands: real use/attack key presses, in creative and survival.
 * Oracles are what a player would expect from the words on screen, checked against the server world.
 */
final class AnchorUxTest {

    private AnchorUxTest() {}

    private static final BlockPos CHEST = new BlockPos(660, -60, 604);
    private static int[] before;

    /** A 5 x 5 floor: 25 blocks. */
    private static ShapeParams floor() {
        return ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2);
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    private static void stand(SelfTest.Seq seq, GameType mode, double x, double y, double z, float pitch, int stone) {
        seq.run(() -> {
                    BuildPipelineClient.clearAnchor();
                    mc().setScreen(null);
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(mode);
                    p.getAbilities().flying = mode == GameType.CREATIVE;
                    p.onUpdateAbilities();
                    p.getInventory().setItem(0, new ItemStack(Items.STONE_BRICKS, stone));
                    p.teleportTo(p.serverLevel(), x, y, z, 0, pitch);
                })
                .waitTicks(30)
                .run(() -> {
                    mc().player.getInventory().selected = 0;
                    mc().player.getAbilities().flying = mode == GameType.CREATIVE;
                    mc().player.setYRot(0);
                    mc().player.setXRot(pitch);
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    ModifierSystem.CLIENT.clearModifiers();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(floor());
                })
                .waitTicks(SelfTest.SETTLE);
    }

    private static void lock(SelfTest.Seq seq) {
        seq.run(BuildPipelineClient::togglePreviewLock).waitTicks(SelfTest.SETTLE);
    }

    /** One press and release, through the same path as the mouse. */
    private static void press(SelfTest.Seq seq, boolean use) {
        seq.run(() -> key(use).setDown(true)).waitTicks(2).run(() -> key(use).setDown(false)).waitTicks(10);
    }

    private static KeyMapping key(boolean use) {
        return use ? mc().options.keyUse : mc().options.keyAttack;
    }

    private static List<String> expect(boolean ok, String otherwise) {
        return ok ? List.of() : List.of(otherwise);
    }

    private static int[] corner() {
        var set = BuildPipelineClient.getAnchorBlocks();
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        if (set == null) return min;
        for (BlockPos p : set.keySet()) {
            min[0] = Math.min(min[0], p.getX());
            min[1] = Math.min(min[1], p.getY());
            min[2] = Math.min(min[2], p.getZ());
        }
        return min;
    }

    private static int bricksAround(int x, int z) {
        return SelfTest.onServer(p -> {
            int n = 0;
            for (BlockPos pos : BlockPos.betweenClosed(x - 8, -60, z - 8, x + 8, -56, z + 10)) {
                if (p.serverLevel().getBlockState(pos).is(Blocks.STONE_BRICKS)) n++;
            }
            return n;
        });
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("anchor-ux");
        seq.run(() -> {
            mc().getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc().getWindow().setWindowed(2560, 1440);
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
        });

        // Looking down on the top of the shape with the Move tool
        stand(seq, GameType.CREATIVE, 600.5, -55, 600.5, 80, 64);
        lock(seq);
        seq.check("anchored-hud", () -> expect(BuildPipelineClient.previewLocked, "did not lock"));
        seq.run(() -> {
            before = corner();
            BuildPipelineClient.useAnchorTool(1, false);
        });
        seq.check("move-tool-pushes-the-top-down", () -> {
            int[] now = corner();
            return expect(now[0] == before[0] && now[1] == before[1] - 1 && now[2] == before[2],
                    "aiming at the top moved it by " + (now[0] - before[0]) + "," + (now[1] - before[1]) + "," + (now[2] - before[2]));
        });

        // That anchor has been adjusted: one stray left-click must not throw the work away
        press(seq, false);
        seq.check("stray-left-click-keeps-a-moved-anchor", () -> expect(BuildPipelineClient.previewLocked, "one left-click dropped it"));
        press(seq, false);
        seq.check("second-left-click-releases", () -> expect(!BuildPipelineClient.previewLocked, "still anchored"));
        lock(seq);
        press(seq, false);
        seq.check("untouched-anchor-releases-at-once", () -> expect(!BuildPipelineClient.previewLocked, "still anchored"));

        // Opening a chest while a shape is anchored
        seq.onServerRun(p -> p.serverLevel().setBlockAndUpdate(CHEST, Blocks.CHEST.defaultBlockState()));
        stand(seq, GameType.CREATIVE, 660.5, -60, 601.5, 70, 64);
        lock(seq);
        seq.run(() -> mc().player.setXRot(28)).waitTicks(5);
        press(seq, true);
        seq.check("right-click-on-a-chest-opens-it", () -> {
            List<String> f = new ArrayList<>();
            if (!(mc().screen instanceof AbstractContainerScreen<?>)) f.add("no chest screen");
            if (!BuildPipelineClient.previewLocked) f.add("the anchored shape was built instead");
            return f;
        });
        seq.run(() -> {
            if (mc().player.containerMenu != mc().player.inventoryMenu) mc().player.closeContainer();
        }).waitTicks(10);

        // Survival with too few blocks for the whole shape
        stand(seq, GameType.SURVIVAL, 630.5, -60, 600.5, 40, 10);
        lock(seq);
        seq.check("survival-short-hud", () -> expect(BuildPipelineClient.previewLocked, "did not lock"));
        press(seq, true);
        seq.waitTicks(30);
        seq.check("short-on-blocks-keeps-the-anchor", () -> {
            List<String> f = new ArrayList<>();
            int built = bricksAround(630, 600);
            if (built != 10) f.add("placed " + built + " of the 10 carried");
            if (!BuildPipelineClient.previewLocked) f.add("anchor gone with 15 blocks still to place");
            return f;
        });
        seq.onServerRun(p -> p.getInventory().setItem(0, new ItemStack(Items.STONE_BRICKS, 64))).waitTicks(20);
        seq.check("what-is-left-is-previewed", () -> expect(BuildPipelineClient.anchorBlockCount() == 15,
                "preview counts " + BuildPipelineClient.anchorBlockCount() + " blocks, 15 are left"));
        press(seq, true);
        seq.waitTicks(30);
        seq.check("restocked-click-finishes-it", () -> {
            List<String> f = new ArrayList<>();
            int built = bricksAround(630, 600);
            if (built != 25) f.add(built + " of 25 blocks stand");
            if (BuildPipelineClient.previewLocked) f.add("still anchored after finishing");
            return f;
        });

        // A pack that turns survival breaking off must not trap the player in the anchor
        stand(seq, GameType.SURVIVAL, 690.5, -60, 600.5, 40, 64);
        seq.run(() -> ServerConfig.INSTANCE.survivalAllowBreaking = false);
        lock(seq);
        press(seq, false);
        seq.check("left-click-releases-with-breaking-disabled", () -> expect(!BuildPipelineClient.previewLocked, "left-click did nothing"));
        seq.run(() -> ServerConfig.INSTANCE.survivalAllowBreaking = true);

        // The two screens the tool bar leads to
        stand(seq, GameType.CREATIVE, 720.5, -57, 596.5, 35, 64);
        seq.run(() -> ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(4))).waitTicks(5);
        lock(seq);
        seq.run(() -> pick(AnchorTool.EDIT)).waitTicks(5);
        press(seq, true);
        seq.check("right-click-opens-the-editor", () -> expect(mc().screen != null && BuildPipelineClient.previewLocked, "no editor"));
        seq.run(() -> mc().setScreen(null)).waitTicks(5);
        // An empty hand must work for the tools that place nothing
        seq.onServerRun(p -> p.getInventory().setItem(0, ItemStack.EMPTY)).waitTicks(10);
        seq.run(() -> pick(AnchorTool.VIEW)).waitTicks(5);
        press(seq, true);
        seq.check("empty-hand-right-click-opens-the-overview", () -> expect(mc().screen != null && BuildPipelineClient.previewLocked, "no overview"));
        seq.run(() -> {
            mc().setScreen(null);
            BuildPipelineClient.clearAnchor();
        });
        return seq;
    }

    private static void pick(AnchorTool tool) {
        for (int i = 0; i < AnchorTool.values().length && BuildPipelineClient.getAnchorTool() != tool; i++) {
            BuildPipelineClient.cycleAnchorTool(-1);
        }
    }
}
