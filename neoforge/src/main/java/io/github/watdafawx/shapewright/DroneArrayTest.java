package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.ModeOptions;
import io.github.watdafawx.shapewright.drones.array.ArrayJobs;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.PlaceBuildModePacket;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.world.phys.Vec3;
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

    /**
     * A shape bigger than the survival cap, with the array on: what the network holds is placed, the job waits for
     * the rest (through a pause and a save and reload), finishes when it arrives, and undo gives it all back.
     */
    static SelfTest.Seq jobScenario() {
        BlockPos at = BASE.offset(0, 0, -30);
        int[] size = {0, 0};
        int[] savedCap = {0};
        return new SelfTest.Seq("drone-array-job").onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(), 9400.5, -60, 9696.5, 180, 0);
        }).waitTicks(40).onServerRun(p -> {
            var level = p.serverLevel();
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, 0, -12), at.offset(12, 2, 12)))
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(BASE, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.east(), AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(BASE.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            var cell = ((DriveBlockEntity) level.getBlockEntity(BASE.east())).getInternalInventory();
            cell.setItemDirect(0, AEItems.ITEM_CELL_64K.stack());
            CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, DroneItems.ARRAY.toStack());
        }).waitTicks(80).onServerRun(p -> {
            p.getInventory().setItem(0, new ItemStack(Items.STONE, 1));
            p.getInventory().selected = 0;
            p.getInventory().setItem(2, linked(p, AEItems.WIRELESS_TERMINAL.stack()));
            var grid = ((IWirelessAccessPoint) p.level().getBlockEntity(BASE.above())).getGrid();
            var storage = grid.getStorageService().getInventory();
            var key = AEItemKey.of(Items.STONE);
            storage.extract(key, Long.MAX_VALUE, Actionable.MODULATE, IActionSource.empty());
            storage.insert(key, 39, Actionable.MODULATE, IActionSource.empty()); // 40 with the one in hand
            savedCap[0] = ServerConfig.INSTANCE.survivalMaxBlocksPlaced;
            ServerConfig.INSTANCE.survivalMaxBlocksPlaced = 10;
            PacketHandler.handlePlaceBuildMode(new PlaceBuildModePacket(BuildModeEnum.SHAPE, at, at, null, Direction.UP,
                Vec3.atCenterOf(at), ModeOptions.ActionEnum.FULL, ModeOptions.ActionEnum.CUBE_FULL,
                ModeOptions.ActionEnum.SHORT_EDGE, ModeOptions.ActionEnum.CIRCLE_START_CORNER,
                BuildSettings.ReplaceMode.ONLY_AIR, true,
                ShapeParams.defaults(ShapeType.FLOOR).withSize(10).with("length", 10), null), p);
            size[0] = ArrayJobs.remaining(p);
        }).check("array-job-client-cap", () -> {
            var floor = ShapeParams.defaults(ShapeType.FLOOR);
            int got = ServerConfig.INSTANCE.getMaxBlocksPlaced(Minecraft.getInstance().player, floor);
            return got >= ServerConfig.INSTANCE.arrayMaxBlocks ? List.of() : List.of("the client still caps the preview at " + got);
        }).waitTicks(60).check("array-job-waits", () -> SelfTest.onServer(p -> {
            size[1] = stoneAt(p, at);
            return size[0] > 40 && size[1] == 40 && ArrayJobs.remaining(p) == size[0] - 40 ? List.of()
                : List.of("shape " + size[0] + ", placed " + size[1] + ", remaining " + ArrayJobs.remaining(p));
        })).onServerRun(p -> {
            ArrayJobs.togglePause(p);
            ArrayJobs.reloadForTest(p.server);
            var grid = ((IWirelessAccessPoint) p.level().getBlockEntity(BASE.above())).getGrid();
            grid.getStorageService().getInventory().insert(AEItemKey.of(Items.STONE), size[0], Actionable.MODULATE, IActionSource.empty());
        }).waitTicks(60).check("array-job-paused", () -> SelfTest.onServer(p -> stoneAt(p, at) == 40
            ? List.of() : List.of("placed " + stoneAt(p, at) + " while paused")))
          .onServerRun(ArrayJobs::togglePause)
          .waitUntil(() -> SelfTest.onServer(p -> ArrayJobs.remaining(p) == 0), 300, "the job never finished")
          .waitTicks(40)
          .check("array-job-finished", () -> SelfTest.onServer(p -> stoneAt(p, at) == size[0]
              && AE2Integration.countOnNetwork(p, Items.STONE) == 10 ? List.of()
              : List.of("placed " + stoneAt(p, at) + " of " + size[0] + ", network has " + AE2Integration.countOnNetwork(p, Items.STONE))))
          // The reload dropped the first 40 from the history, as a restart does; the rest is one entry
          .onServerRun(p -> UndoManager.undo(p))
          .waitTicks(40)
          .check("array-job-undo", () -> SelfTest.onServer(p -> stoneAt(p, at) == 40 ? List.of()
              : List.of(stoneAt(p, at) + " left after undo")))
          .onServerRun(p -> {
              ServerConfig.INSTANCE.survivalMaxBlocksPlaced = savedCap[0];
              CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, ItemStack.EMPTY);
              SelfTest.clearPlayer(p);
              p.setGameMode(GameType.CREATIVE);
          });
    }

    /** The player leaves; the job loads its own chunks and finishes. */
    static SelfTest.Seq awayScenario() {
        BlockPos at = BASE.offset(0, 0, -60);
        return new SelfTest.Seq("drone-array-away").onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(), at.getX() + 0.5, -60, at.getZ() + 8.5, 180, 0);
        }).waitTicks(40).onServerRun(p -> {
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, 0, -12), at.offset(12, 2, 12)))
                p.serverLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, DroneItems.ARRAY.toStack());
        }).waitTicks(20).onServerRun(p -> {
            for (int slot = 0; slot < 9; slot++) p.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
            p.getInventory().selected = 0;
            PacketHandler.handlePlaceBuildMode(new PlaceBuildModePacket(BuildModeEnum.SHAPE, at, at, null, Direction.UP,
                Vec3.atCenterOf(at), ModeOptions.ActionEnum.FULL, ModeOptions.ActionEnum.CUBE_FULL,
                ModeOptions.ActionEnum.SHORT_EDGE, ModeOptions.ActionEnum.CIRCLE_START_CORNER,
                BuildSettings.ReplaceMode.ONLY_AIR, true,
                ShapeParams.defaults(ShapeType.FLOOR).withSize(10).with("length", 10), null), p);
            ArrayJobs.togglePause(p);
            p.teleportTo(p.serverLevel(), at.getX() + 2000.5, -60, at.getZ() + 0.5, 180, 0);
        }).waitUntil(() -> SelfTest.onServer(p -> !p.serverLevel().isLoaded(at)), 600, "the build area never unloaded")
          .onServerRun(ArrayJobs::togglePause)
          .waitUntil(() -> SelfTest.onServer(p -> ArrayJobs.remaining(p) == 0), 300, "the job never finished while away")
          .waitTicks(10)
          .check("array-job-away", () -> SelfTest.onServer(p -> {
              int placed = stoneAt(p, at);
              return placed > 192 && ArrayJobs.heldChunks(p) == 0 ? List.of() : List.of("placed " + placed + ", chunks held " + ArrayJobs.heldChunks(p));
          }))
          // Past the chunks' release, so the game then has to shut down without them
          .waitTicks(200)
          .check("array-job-away-unloaded", () -> SelfTest.onServer(p -> ArrayJobs.leavingChunks(p.server) == 0
              && !p.serverLevel().getForcedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(at))
              ? List.of() : List.of(ArrayJobs.leavingChunks(p.server) + " chunk(s) still leaving")))
          .run(() -> Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.ServerConfigScreen()))
          .waitTicks(20)
          .screenshotStep("array-server-settings")
          .run(() -> Minecraft.getInstance().setScreen(null))
          .onServerRun(p -> {
              CuriosApi.getCuriosInventory(p).orElseThrow().setEquippedCurio("drone_array", 0, ItemStack.EMPTY);
              SelfTest.clearPlayer(p);
              p.setGameMode(GameType.CREATIVE);
          });
    }

    private static int stoneAt(ServerPlayer p, BlockPos at) {
        int n = 0;
        for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, 0, -12), at.offset(12, 2, 12)))
            if (p.serverLevel().getBlockState(pos).is(Blocks.STONE)) n++;
        return n;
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

