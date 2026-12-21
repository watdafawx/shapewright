package io.github.watdafawx.shapewright;

import appeng.api.config.Actionable;
import appeng.api.ids.AEComponents;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.items.tools.powered.WirelessTerminalItem;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.drones.PersonalArray;
import io.github.watdafawx.shapewright.drones.client.WandControls;
import io.github.watdafawx.shapewright.drones.client.renderer.ArrayRenderer;
import io.github.watdafawx.shapewright.drones.init.DroneItems;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import top.theillusivec4.curios.api.CuriosApi;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class DroneArrayTest {
    private static final BlockPos BASE = new BlockPos(9400, -60, 9700);

    private static ItemStack linked(ServerPlayer p, ItemStack stack) {
        stack.set(AEComponents.WIRELESS_LINK_TARGET, GlobalPos.of(p.level().dimension(), BASE.above()));
        ((WirelessTerminalItem) stack.getItem()).injectAEPower(stack, 10000, Actionable.MODULATE);
        return stack;
    }

    private static ItemStack terminal(ServerPlayer p) {
        if (!net.neoforged.fml.ModList.get().isLoaded("ae2wtlib")) return AEItems.WIRELESS_TERMINAL.stack();
        var input = CraftingInput.of(2, 1, List.of(AEItems.WIRELESS_CRAFTING_TERMINAL.stack(),
            new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("ae2wtlib:wireless_pattern_access_terminal")))));
        return p.level().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, p.level())
            .orElseThrow().value().assemble(input, p.registryAccess());
    }

    static SelfTest.Seq scenario() {
        var mc = Minecraft.getInstance();
        return new SelfTest.Seq("drone-array").onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.serverLevel().setDayTime(4500);
            p.setGameMode(GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(), 9400.5, -60, 9696.5, 180, 0);
        }).waitTicks(40).onServerRun(p -> {
            var level = p.serverLevel();
            level.setBlockAndUpdate(BASE, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.east(), AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            ((DriveBlockEntity) level.getBlockEntity(BASE.east())).getInternalInventory().addItems(AEItems.ITEM_CELL_64K.stack());
            CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, DroneItems.ARRAY.toStack());
            p.setItemInHand(InteractionHand.MAIN_HAND, DroneItems.ARCHITECTS_WAND.toStack());
        }).waitTicks(65).run(() -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            mc.options.hideGui = true;
            mc.getToasts().clear();
        })
          .check("array-equipped", () -> WandControls.personal() && PersonalArray.worn(mc.player, true)
              ? List.of() : List.of("array not equipped"))
          .run(WandControls::rightClick)
          .check("array-wand", () -> mc.screen instanceof ShapeGeneratorScreen ? List.of() : List.of("generator missing"))
          .run(() -> mc.setScreen(null))
          .onServerRun(p -> {
              var grid = ((IWirelessAccessPoint) p.level().getBlockEntity(BASE.above())).getGrid();
              grid.getStorageService().getInventory().insert(AEItemKey.of(Items.STONE), 512, Actionable.MODULATE, IActionSource.empty());
              var terminal = AEItems.WIRELESS_TERMINAL.stack();
              terminal.set(AEComponents.WIRELESS_LINK_TARGET, GlobalPos.of(p.level().dimension(), BASE.above()));
              p.getInventory().setItem(1, terminal);
          })
          .check("array-empty-terminal", () -> SelfTest.onServer(p -> AE2Integration.hasNetwork(p)
              ? List.of("unpowered terminal connected") : List.of()))
          .onServerRun(p -> {
              p.getInventory().setItem(2, linked(p, AEItems.WIRELESS_TERMINAL.stack()));
              var taken = InventoryHelper.takeItems(p, Items.STONE, 128);
              SelfTest.log("array payment " + taken);
              if (taken.fromNetwork() != 128) throw new AssertionError("wireless payment failed");
              ServerConfig.INSTANCE.animateBuilds = true;
              BuildQueue.begin();
              for (int i = 0; i < 128; i++) {
                  BlockPos pos = BASE.offset(i % 16 - 8, i / 16, -9);
                  var state = Blocks.STONE.defaultBlockState();
                  BuildQueue.submitPlacement(p, p.serverLevel(), pos, state, () -> p.serverLevel().setBlockAndUpdate(pos, state));
              }
          })
          .waitUntil(() -> ArrayRenderer.inFlight(mc.player), 50, "no flights")
          .check("array-flying", () -> ArrayRenderer.inFlight(mc.player) ? List.of() : List.of("no drones"))
          .waitTicks(45)
          .check("array-docked", () -> SelfTest.onServer(p -> p.level().getBlockState(BASE.offset(7,7,-9)).is(Blocks.STONE)
              && AE2Integration.countOnNetwork(p, Items.STONE) == 384 && !ArrayRenderer.inFlight(mc.player)
                  ? List.of() : List.of("placement, remaining stock or docking failed")))
          .onServerRun(p -> p.teleportTo(p.serverLevel(), 9460, -60, 9696, 180, 0))
          .waitTicks(10)
          .check("array-out-of-range", () -> SelfTest.onServer(p -> AE2Integration.hasNetwork(p)
              ? List.of("out of range terminal connected") : List.of()))
          .onServerRun(p -> {
              p.teleportTo(p.serverLevel(), 9400.5, -60, 9696.5, 180, 0);
              var inv = CuriosApi.getCuriosInventory(p).orElseThrow();
              ItemStack stack = AEItems.WIRELESS_TERMINAL.stack();
              SelfTest.log("array terminal " + stack.getItem() + " slots " + inv.getCurios().keySet());
              p.getInventory().setItem(2, ItemStack.EMPTY);
              if (inv.getStacksHandler("curio").isPresent()) inv.setEquippedCurio("curio", 0, linked(p, stack));
              else p.getInventory().setItem(3, linked(p, stack));
          }).waitTicks(8)
          .check("array-curio", () -> SelfTest.onServer(p -> AE2Integration.countOnNetwork(p, Items.STONE) == 384
              ? List.of() : List.of("curio could not reach network")))
          .onServerRun(p -> {
              var inv = CuriosApi.getCuriosInventory(p).orElseThrow();
              ItemStack stack = linked(p, terminal(p));
              SelfTest.log("array crafted terminal " + stack.getItem());
              p.getInventory().setItem(3, ItemStack.EMPTY);
              if (inv.getStacksHandler("curio").isPresent()) {
                  int index = inv.getStacksHandler("curio").orElseThrow().getSlots() > 1 ? 1 : 0;
                  if (index == 1) inv.setEquippedCurio("curio", 0, AEItems.WIRELESS_TERMINAL.stack());
                  inv.setEquippedCurio("curio", index, stack);
              } else p.getInventory().setItem(3, stack);
          }).waitTicks(8)
          .check("array-terminal", () -> SelfTest.onServer(p -> AE2Integration.countOnNetwork(p, Items.STONE) == 384
              ? List.of() : List.of("second terminal could not reach network")))
          .onServerRun(p -> {
              if (AE2Integration.extractFromNetwork(p, Items.STONE, 4) != 4) SelfTest.fail("array-extract", "terminal extraction failed");
              var slot = CuriosApi.getCuriosInventory(p).orElseThrow().getStacksHandler("drone_array").orElseThrow();
              slot.getRenders().set(0, false);
          }).check("array-hidden", () -> SelfTest.onServer(p -> !PersonalArray.worn(p, true) && PersonalArray.worn(p, false)
              ? List.of() : List.of("visibility switch ignored")))
          .onServerRun(p -> {
              ServerConfig.INSTANCE.animateBuilds = false;
              var inv = CuriosApi.getCuriosInventory(p).orElseThrow();
              inv.getStacksHandler("drone_array").orElseThrow().getRenders().set(0, true);
              inv.setEquippedCurio("drone_array", 0, ItemStack.EMPTY);
              inv.getStacksHandler("curio").ifPresent(slot -> {
                  for (int i = 0; i < Math.min(2, slot.getSlots()); i++) inv.setEquippedCurio("curio", i, ItemStack.EMPTY);
              });
              SelfTest.clearPlayer(p);
              p.setGameMode(GameType.CREATIVE);
          }).run(() -> {
              mc.options.setCameraType(CameraType.FIRST_PERSON);
              mc.options.hideGui = false;
          })
          .waitTicks(5).check("array-removed", () -> PersonalArray.worn(mc.player, false)
              ? List.of("array still active") : List.of());
    }

    private static final int VIDEO_FPS = 30;
    private static final byte[] VIDEO_END = new byte[0];
    private static Process videoProc;
    private static Thread videoWriter;
    private static volatile BlockingQueue<byte[]> videoFrames;
    private static long videoStartNanos, videoFramesSent;
    private static Consumer<RenderFrameEvent.Post> videoListener;

    private static void startVideo() {
        var mc = Minecraft.getInstance();
        var rt = mc.getMainRenderTarget();
        int w = rt.width, h = rt.height;
        File dir = mc.gameDirectory;
        try {
            videoProc = new ProcessBuilder("ffmpeg", "-y", "-f", "rawvideo", "-pix_fmt", "rgba",
                "-s", w + "x" + h, "-r", String.valueOf(VIDEO_FPS), "-i", "-",
                "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast",
                "-crf", "21", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
                new File(dir, "drone-array-showcase.mp4").getAbsolutePath())
                .redirectErrorStream(true).redirectOutput(new File(dir, "drone-array-ffmpeg.log")).start();
        } catch (IOException e) {
            SelfTest.log("no video: " + e.getMessage());
            return;
        }
        BlockingQueue<byte[]> q = new ArrayBlockingQueue<>(45);
        OutputStream pipe = videoProc.getOutputStream();
        videoWriter = new Thread(() -> {
            try (pipe) {
                for (byte[] f = q.take(); f != VIDEO_END; f = q.take()) pipe.write(f);
            } catch (IOException | InterruptedException e) {
                q.clear();
            }
        }, "array-video");
        videoWriter.start();
        videoStartNanos = System.nanoTime();
        videoFramesSent = 0;
        videoFrames = q;
        videoListener = ev -> {
            if (videoFrames == null || !videoWriter.isAlive()) return;
            long due = (System.nanoTime() - videoStartNanos) * VIDEO_FPS / 1_000_000_000L + 1;
            if (videoFramesSent >= due) return;
            try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                int[] px = img.getPixelsRGBA();
                ByteBuffer buf = ByteBuffer.allocate(px.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                buf.asIntBuffer().put(px);
                for (; videoFramesSent < due && videoWriter.isAlive(); videoFramesSent++) {
                    videoFrames.offer(buf.array(), 2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        NeoForge.EVENT_BUS.addListener(videoListener);
    }

    private static void stopVideo() {
        if (videoListener != null) {
            NeoForge.EVENT_BUS.unregister(videoListener);
            videoListener = null;
        }
        if (videoFrames == null) return;
        try {
            videoFrames.put(VIDEO_END);
            videoWriter.join(60_000);
            videoProc.waitFor();
            SelfTest.log("video: " + videoFramesSent / VIDEO_FPS + " s in drone-array-showcase.mp4");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        videoFrames = null;
    }

    private static void submitWall(ServerPlayer p, int zOff, net.minecraft.world.level.block.Block block) {
        var taken = InventoryHelper.takeItems(p, block.asItem(), 160);
        if (taken.fromNetwork() != 160) throw new AssertionError("wireless payment failed: " + taken);
        ServerConfig.INSTANCE.animateBuilds = true;
        BuildQueue.begin();
        for (int i = 0; i < 160; i++) {
            BlockPos pos = BASE.offset(i % 16 - 8, i / 16, zOff);
            var state = block.defaultBlockState();
            BuildQueue.submitPlacement(p, p.serverLevel(), pos, state, () -> p.serverLevel().setBlockAndUpdate(pos, state));
        }
    }

    static SelfTest.Seq videoScenario() {
        var mc = Minecraft.getInstance();
        return new SelfTest.Seq("drone-array-video").onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.serverLevel().setDayTime(4500);
            p.setGameMode(GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(), 9400.5, -60, 9696.5, 180, -8);
        }).waitTicks(35).onServerRun(p -> {
            var level = p.serverLevel();
            level.setBlockAndUpdate(BASE, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.east(), AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            ((DriveBlockEntity) level.getBlockEntity(BASE.east())).getInternalInventory().addItems(AEItems.ITEM_CELL_64K.stack());
            CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, DroneItems.ARRAY.toStack());
            p.setItemInHand(InteractionHand.MAIN_HAND, DroneItems.ARCHITECTS_WAND.toStack());
        }).waitTicks(45).onServerRun(p -> {
            var grid = ((IWirelessAccessPoint) p.level().getBlockEntity(BASE.above())).getGrid();
            grid.getStorageService().getInventory().insert(AEItemKey.of(Items.STONE_BRICKS), 512, Actionable.MODULATE, IActionSource.empty());
            grid.getStorageService().getInventory().insert(AEItemKey.of(Items.COPPER_BLOCK), 512, Actionable.MODULATE, IActionSource.empty());
            p.getInventory().setItem(2, linked(p, AEItems.WIRELESS_TERMINAL.stack()));
        }).run(() -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.hideGui = false;
            mc.getToasts().clear();
            startVideo();
        }).waitTicks(15)
          // 3rd person: build stone brick wall while strafing & moving around
          .onServerRun(p -> submitWall(p, -10, Blocks.STONE_BRICKS))
          .run(() -> mc.options.keyRight.setDown(true))
          .waitTicks(25)
          .run(() -> { mc.options.keyRight.setDown(false); mc.options.keyLeft.setDown(true); mc.options.keyUp.setDown(true); })
          .waitTicks(35)
          .run(() -> { mc.options.keyLeft.setDown(false); mc.options.keyUp.setDown(false); mc.options.keyRight.setDown(true); mc.options.keyDown.setDown(true); })
          .waitTicks(30)
          .run(() -> { mc.options.keyRight.setDown(false); mc.options.keyDown.setDown(false); })
          .waitTicks(35)
          // 1st person: switch camera, build copper wall while strafing & looking around
          .onServerRun(p -> p.teleportTo(p.serverLevel(), 9400.5, -60, 9695.5, 180, -8))
          .run(() -> mc.options.setCameraType(CameraType.FIRST_PERSON))
          .waitTicks(15)
          .onServerRun(p -> submitWall(p, -14, Blocks.COPPER_BLOCK))
          .run(() -> mc.options.keyLeft.setDown(true))
          .waitTicks(25)
          .run(() -> { mc.options.keyLeft.setDown(false); mc.options.keyRight.setDown(true); mc.options.keyUp.setDown(true); })
          .waitTicks(35)
          .run(() -> { mc.options.keyRight.setDown(false); mc.options.keyUp.setDown(false); mc.options.keyLeft.setDown(true); mc.options.keyDown.setDown(true); })
          .waitTicks(30)
          .run(() -> { mc.options.keyLeft.setDown(false); mc.options.keyDown.setDown(false); })
          .waitTicks(35)
          .run(DroneArrayTest::stopVideo)
          .onServerRun(p -> {
              ServerConfig.INSTANCE.animateBuilds = false;
              CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, ItemStack.EMPTY);
              SelfTest.clearPlayer(p);
              p.setGameMode(GameType.CREATIVE);
          })
          .check("array-video", () -> new File(mc.gameDirectory, "drone-array-showcase.mp4").length() > 1024
              ? List.of() : List.of("video missing or empty"));
    }
}

