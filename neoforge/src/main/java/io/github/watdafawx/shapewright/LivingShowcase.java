package io.github.watdafawx.shapewright;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.ids.AEComponents;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.MolecularAssemblerBlockEntity;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.living.Blueprint;
import io.github.watdafawx.shapewright.living.Cost;
import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.LivingPath;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.hud.HudLook;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import io.github.watdafawx.shapewright.living.client.Tool;
import io.github.watdafawx.shapewright.living.net.LivingActionC2S;
import io.github.watdafawx.shapewright.living.server.LivingData;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A scripted survival session with the Wright's Hammer, paid out of a real ME network: checks that every
 * step works in game and records it to {@code run/living-showcase.mp4}. Needs AE2 in the run's mods;
 * ffmpeg on the PATH for the video.
 */
final class LivingShowcase {

    /** Ground level of the flat world is the first air block here. */
    private static final BlockPos O = new BlockPos(1000, -60, 1000);
    /** The ME system, in shot during the first scene. */
    private static final BlockPos ME = O.offset(8, 0, 1);
    private static final int WIDTH = 1920, HEIGHT = 1080, FPS = 30;

    private LivingShowcase() {}

    // ---- camera -------------------------------------------------------------------------------------

    private static Vec3 eye = at(0, 10, 14), look = at(0, 0, -6);
    private static Vec3 eyeFrom, eyeTo, lookFrom, lookTo;
    private static long moveStart, moveNanos;
    private static String caption = "", subCaption = "";
    private static boolean directing;

    private static Vec3 at(double x, double y, double z) {
        return new Vec3(O.getX() + x, O.getY() + y, O.getZ() + z);
    }

    /** Glides the camera there over {@code ticks}; the aim is whatever it looks at. */
    private static void fly(SelfTest.Seq s, Supplier<Vec3> toEye, Supplier<Vec3> toLook, int ticks) {
        s.run(() -> {
            eyeFrom = eye;
            lookFrom = look;
            eyeTo = toEye.get();
            lookTo = toLook.get();
            moveStart = System.nanoTime();
            moveNanos = ticks * 50_000_000L;
        }).waitTicks(ticks);
    }

    private static void aim(SelfTest.Seq s, Supplier<Vec3> toLook, int ticks) {
        fly(s, () -> eye, toLook, ticks);
    }

    private static void onFrame(RenderFrameEvent.Pre event) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (!directing || p == null) return;
        if (eyeTo != null) {
            double t = Math.min(1, (System.nanoTime() - moveStart) / (double) moveNanos);
            double ease = t * t * (3 - 2 * t);
            eye = eyeFrom.lerp(eyeTo, ease);
            look = lookFrom.lerp(lookTo, ease);
        }
        Vec3 d = look.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        p.moveTo(eye.x, eye.y - p.getEyeHeight(), eye.z, yaw, pitch);
        p.setDeltaMovement(Vec3.ZERO);
        p.yHeadRot = p.yHeadRotO = yaw;
        p.yBob = p.yBobO = yaw;
        p.xBob = p.xBobO = pitch;
        p.getAbilities().flying = true;
        Minecraft.getInstance().getToasts().clear();
    }

    private static void onGui(RenderGuiEvent.Post event) {
        if (!directing || caption.isEmpty()) return;
        var g = event.getGuiGraphics();
        var font = Minecraft.getInstance().font;
        // Top right: the mod's own messages stack up top left
        int right = g.guiWidth() - 6;
        int half = font.width(caption) / 2 + 8;
        g.pose().pushPose();
        g.pose().translate(right - half * 1.5f, 10, 500);
        g.pose().scale(1.5f, 1.5f, 1);
        g.fill(-half, -4, half, 12, 0xB0101014);
        g.drawCenteredString(font, caption, 0, 0, 0xFFF5D372);
        g.pose().popPose();
        if (!subCaption.isEmpty()) {
            int w = font.width(subCaption) / 2 + 5;
            g.pose().pushPose();
            g.pose().translate(right - w, 34, 500);
            g.fill(-w, -3, w, 11, 0x90101014);
            g.drawCenteredString(font, subCaption, 0, 0, 0xFFE8E8E8);
            g.pose().popPose();
        }
    }

    private static void say(SelfTest.Seq s, String title, String detail) {
        s.run(() -> {
            caption = title;
            subCaption = detail;
        });
    }

    // ---- recording ----------------------------------------------------------------------------------

    private static final byte[] END = new byte[0];
    private static BlockingQueue<byte[]> frames;
    private static Thread writer;
    private static Process ffmpeg;
    private static long recordingSince, framesSent;

    private static void startRecording() {
        File dir = Minecraft.getInstance().gameDirectory;
        var target = Minecraft.getInstance().getMainRenderTarget();
        try {
            ffmpeg = new ProcessBuilder("ffmpeg", "-y", "-f", "rawvideo", "-pix_fmt", "rgba",
                    "-s", target.width + "x" + target.height, "-r", String.valueOf(FPS), "-i", "-",
                    "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast",
                    "-crf", "21", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
                    new File(dir, "living-showcase.mp4").getAbsolutePath())
                    .redirectErrorStream(true).redirectOutput(new File(dir, "living-showcase-ffmpeg.log")).start();
        } catch (IOException e) {
            SelfTest.log("no video: ffmpeg would not start (" + e.getMessage() + ")");
            return;
        }
        BlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(45);
        OutputStream pipe = ffmpeg.getOutputStream();
        writer = new Thread(() -> {
            try (pipe) {
                for (byte[] f = queue.take(); f != END; f = queue.take()) pipe.write(f);
            } catch (IOException | InterruptedException e) {
                SelfTest.log("video writer stopped: " + e.getMessage());
                queue.clear();
            }
        }, "showcase-video");
        writer.start();
        recordingSince = System.nanoTime();
        framesSent = 0;
        frames = queue;
    }

    private static void onFrameDone(RenderFrameEvent.Post event) {
        if (frames == null || !writer.isAlive()) return;
        long due = (System.nanoTime() - recordingSince) * FPS / 1_000_000_000L + 1;
        if (framesSent >= due) return;
        try (NativeImage image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            int[] pixels = image.getPixelsRGBA();
            ByteBuffer bytes = ByteBuffer.allocate(pixels.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            bytes.asIntBuffer().put(pixels);
            for (; framesSent < due && writer.isAlive(); framesSent++) {
                frames.offer(bytes.array(), 2, java.util.concurrent.TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void stopRecording() {
        if (frames == null) return;
        try {
            frames.put(END);
            writer.join(60_000);
            ffmpeg.waitFor();
            SelfTest.log("video: " + framesSent / FPS + " s in run/living-showcase.mp4");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        frames = null;
    }

    // ---- the world ----------------------------------------------------------------------------------

    private static void scenery(ServerLevel level) {
        level.setDayTime(5000);
        level.setWeatherParameters(100000, 0, false, false);
        level.getGameRules().getRule(GameRules.RULE_SENDCOMMANDFEEDBACK).set(false, level.getServer());
        // A loft on posts, for the stairs to climb through
        fill(level, 14, 4, -9, 22, 4, -1, Blocks.OAK_PLANKS);
        for (int x : new int[]{14, 22}) for (int z : new int[]{-9, -1}) fill(level, x, 0, z, x, 3, z, Blocks.OAK_LOG);
        // Two rocky banks with water between, for the bridge
        fill(level, -29, -3, -8, -17, -1, 4, Blocks.WATER);
        fill(level, -33, 0, -5, -28, 2, 1, Blocks.STONE);
        fill(level, -18, 0, -5, -13, 2, 1, Blocks.STONE);
        fill(level, -33, 3, -5, -28, 3, 1, Blocks.GRASS_BLOCK);
        fill(level, -18, 3, -5, -13, 3, 1, Blocks.GRASS_BLOCK);
        // ME: power, drive, access point, crafting storage, pattern provider with an assembler
        level.setBlockAndUpdate(ME, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        level.setBlockAndUpdate(ME.east(), AEBlocks.DRIVE.block().defaultBlockState());
        level.setBlockAndUpdate(ME.west(), AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
        level.setBlockAndUpdate(ME.west(2), AEBlocks.MOLECULAR_ASSEMBLER.block().defaultBlockState());
        // One crafting CPU per job the fence needs (they must not touch, or they merge into one)
        for (BlockPos cpu : List.of(ME.south(), ME.north(), ME.below())) {
            level.setBlockAndUpdate(cpu, AEBlocks.CRAFTING_STORAGE_4K.block().defaultBlockState());
        }
        level.setBlockAndUpdate(ME.above(), AEBlocks.WIRELESS_ACCESS_POINT.block().defaultBlockState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
    }

    private static void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
        for (BlockPos pos : BlockPos.betweenClosed(O.offset(x1, y1, z1), O.offset(x2, y2, z2))) {
            level.setBlock(pos, block.defaultBlockState(), 2);
        }
    }

    private static ResourceLocation mc(String path) {
        return ResourceLocation.withDefaultNamespace(path);
    }

    private static final List<String> STOCKED = List.of("stone_bricks", "deepslate_bricks", "bricks", "sandstone",
            "oak_planks", "mossy_stone_bricks", "quartz_block", "cobblestone", "dark_oak_planks");

    /** Everything any style of any of those materials can ask for. */
    private static Map<Item, Integer> everythingNeeded() {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (String material : STOCKED) {
            for (Kind kind : Kind.values()) {
                for (int style = 0; style < kind.styleCount(); style++) {
                    Spec spec = Spec.of(kind, List.of(BlockPos.ZERO, new BlockPos(14, kind == Kind.STAIRS ? 6 : 0, 0)), mc(material))
                            .withStyle(style);
                    if (kind == Kind.WALL) {
                        spec = spec.withOpenings(Arrays.stream(Opening.Type.values())
                                .map(t -> new Opening(t, 2 + t.ordinal() * 2.5f)).toList());
                    }
                    Cost.total(Blueprint.of(spec).blocks().values()).keySet().forEach(i -> out.put(i, 3000));
                }
            }
        }
        return out;
    }

    private static IGrid grid(ServerPlayer p) {
        return p.serverLevel().getBlockEntity(ME.above()) instanceof IWirelessAccessPoint wap ? wap.getGrid() : null;
    }

    private static void insert(ServerPlayer p, Item item, long n) {
        grid(p).getStorageService().getInventory().insert(AEItemKey.of(item), n, Actionable.MODULATE, IActionSource.empty());
    }

    private static long stored(ServerPlayer p, Item item) {
        return grid(p).getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(item));
    }

    @SuppressWarnings("unchecked")
    private static ItemStack pattern(ServerLevel level, String recipeName, ItemStack out, Map<Integer, Item> inputs) {
        RecipeHolder<CraftingRecipe> recipe = (RecipeHolder<CraftingRecipe>) level.getRecipeManager()
                .byKey(mc(recipeName)).orElseThrow();
        ItemStack[] in = new ItemStack[9];
        Arrays.fill(in, ItemStack.EMPTY);
        inputs.forEach((slot, item) -> in[slot] = new ItemStack(item));
        return PatternDetailsHelper.encodeCraftingPattern(recipe, in, out, false, false);
    }

    // ---- looking things up --------------------------------------------------------------------------

    private static UUID find(Kind kind) {
        return LivingClient.builds().entrySet().stream().filter(e -> e.getValue().kind() == kind)
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    private static Spec spec(Kind kind) {
        UUID id = find(kind);
        return id == null ? null : LivingClient.builds().get(id);
    }

    /** A point on the build's face, a fraction of the way along it. */
    private static Vec3 along(Kind kind, double fraction, double up) {
        Spec s = spec(kind);
        if (s == null) return look;
        LivingPath path = LivingPath.of(s.points());
        return path.at(path.length() * fraction).add(0, up, 0);
    }

    private static Vec3 handle(Kind kind, int index) {
        UUID id = find(kind);
        Vec3 pos = id == null ? null : LivingClient.handlePosition(id, index);
        return pos == null ? look : pos;
    }

    /** The build exists on the server and the world holds (nearly all of) what its spec describes. */
    private static List<String> standing(Kind kind) {
        Spec wanted = spec(kind);
        if (wanted == null) return List.of("no " + kind + " was synced to the client");
        return SelfTest.onServer(p -> {
            var data = LivingData.get(p.serverLevel()).all().stream().filter(b -> b.spec().kind() == kind).findFirst();
            if (data.isEmpty()) return List.of("the server has no " + kind);
            Blueprint plan = Blueprint.of(data.get().spec());
            ServerLevel level = p.serverLevel();
            long placed = plan.blocks().entrySet().stream()
                    .filter(e -> level.getBlockState(e.getKey()).is(e.getValue().getBlock())).count();
            // A bridge's ends sit inside the banks: those cells are rightly left to the terrain
            long empty = plan.blocks().keySet().stream().filter(pos -> level.getBlockState(pos).canBeReplaced()).count();
            return placed >= plan.blocks().size() / 2 && empty <= plan.blocks().size() / 20 ? List.of()
                    : List.of(kind + ": " + placed + " of " + plan.blocks().size() + " placed, " + empty + " cells empty");
        });
    }

    private static void use(SelfTest.Seq s) {
        s.run(LivingClient::onUse);
    }

    private static void act(SelfTest.Seq s, Consumer<Void> action, int pause) {
        s.run(() -> action.accept(null)).waitTicks(pause);
    }

    // ---- the script ---------------------------------------------------------------------------------

    static SelfTest.Seq scenario() {
        SelfTest.Seq s = new SelfTest.Seq("living");
        Consumer<RenderFrameEvent.Pre> camera = LivingShowcase::onFrame;
        Consumer<RenderFrameEvent.Post> capture = LivingShowcase::onFrameDone;
        Consumer<RenderGuiEvent.Post> captions = LivingShowcase::onGui;

        setUp(s);
        s.run(() -> {
            Minecraft game = Minecraft.getInstance();
            game.getWindow().setWindowed(WIDTH, HEIGHT);
            game.options.guiScale().set(3);
            game.options.bobView().set(false);
            game.options.fov().set(70);
            game.resizeDisplay();
            game.player.getInventory().selected = 0;
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, camera);
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class, capture);
            NeoForge.EVENT_BUS.addListener(RenderGuiEvent.Post.class, captions);
            directing = true;
            LivingClient.selectTool(Tool.WALL);
        }).waitTicks(60);
        s.run(LivingShowcase::startRecording);

        wallScene(s);
        openingScene(s);
        grabScene(s);
        restyleScene(s);
        stairsScene(s);
        bridgeScene(s);
        craftScene(s);
        removeScene(s);

        say(s, "Wright's Hammer", "Survival friendly · pays from your inventory and ME network · full refunds");
        // Hammer away, so the last shot is just what was built
        s.run(() -> Minecraft.getInstance().player.getInventory().selected = 6);
        fly(s, () -> at(2, 17, 26), () -> at(-4, 1, -7), 100);
        s.waitTicks(40);
        s.run(() -> {
            stopRecording();
            directing = false;
            NeoForge.EVENT_BUS.unregister(camera);
            NeoForge.EVENT_BUS.unregister(capture);
            NeoForge.EVENT_BUS.unregister(captions);
        });
        s.onServerRun(p -> p.setGameMode(GameType.CREATIVE));
        return s;
    }

    /** Every HUD look in each thing it can show, at 1440p and GUI scale 3. */
    static SelfTest.Seq looksScenario() {
        SelfTest.Seq s = new SelfTest.Seq("hudlooks");
        Consumer<RenderFrameEvent.Pre> camera = LivingShowcase::onFrame;
        setUp(s);
        s.run(() -> {
            Minecraft game = Minecraft.getInstance();
            game.getWindow().setWindowed(2560, 1440);
            game.options.guiScale().set(3);
            game.options.bobView().set(false);
            game.options.fov().set(70);
            game.resizeDisplay();
            game.player.getInventory().selected = 0;
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, camera);
            directing = true;
            LivingClient.selectTool(Tool.WALL);
        }).waitTicks(60);
        wallScene(s);

        s.run(() -> {
            LivingClient.selectTool(Tool.FENCE);
            LivingClient.selectMaterial(mc("spruce_planks"));
        });
        fly(s, () -> at(8, 7, 14), () -> at(-1.5, 0, 4.5), 30);
        s.waitTicks(100);
        each(s, "idle", () -> {});
        each(s, "tools", () -> LivingClient.selectTool(Tool.GRAB), () -> LivingClient.selectTool(Tool.FENCE));
        each(s, "style", () -> {}, () -> LivingClient.cycleStyle(1));
        each(s, "material", () -> LivingClient.selectMaterial(mc("spruce_planks")),
                () -> LivingClient.selectMaterial(mc("oak_planks")));
        s.run(() -> LivingClient.selectMaterial(mc("spruce_planks"))).waitTicks(40);
        use(s);
        s.waitTicks(10);
        aim(s, () -> at(7.5, 0, 6.5), 20);
        s.waitTicks(60);
        each(s, "cost", () -> {});
        for (HudLook skin : HudLook.values()) {
            s.run(() -> HudLook.select(skin));
            use(s);
            s.waitTicks(20);
            s.run(() -> SelfTest.screenshot("hud-" + skin.id() + "-short")).waitTicks(70);
        }
        // A modpack's screen: extra rows of hearts and armour, and a block tooltip up top
        s.run(() -> HudLook.select(HudLook.VANILLA));
        s.onServerRun(p -> {
            p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(60);
            p.setHealth(60);
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        });
        s.run(() -> LivingClient.selectTool(Tool.STYLE));
        fly(s, () -> at(0.5, 2.5, -6), () -> at(0.5, 1.5, -9.5), 30);
        s.waitTicks(60);
        s.run(() -> SelfTest.screenshot("hud-crowded-rest")).waitTicks(5);
        s.run(() -> LivingClient.selectTool(Tool.GRAB)).waitTicks(4);
        s.run(() -> LivingClient.selectTool(Tool.STYLE)).waitTicks(8);
        s.run(() -> SelfTest.screenshot("hud-crowded-tools")).waitTicks(5);
        s.run(() -> {
            directing = false;
            NeoForge.EVENT_BUS.unregister(camera);
        });
        s.onServerRun(p -> {
            p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
            p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
            p.setGameMode(GameType.CREATIVE);
        });
        return s;
    }

    private static void each(SelfTest.Seq s, String name, Runnable shot) {
        each(s, name, shot, () -> {});
    }

    /** Per look: set the stage, do the thing, photograph it while it is still up. */
    private static void each(SelfTest.Seq s, String name, Runnable before, Runnable action) {
        for (HudLook skin : HudLook.values()) {
            s.run(() -> {
                HudLook.select(skin);
                before.run();
            }).waitTicks(4);
            s.run(action::run).waitTicks(8);
            s.run(() -> SelfTest.screenshot("hud-" + skin.id() + "-" + name)).waitTicks(45);
        }
    }

    private static void setUp(SelfTest.Seq s) {
        s.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.SURVIVAL);
            p.getAbilities().mayfly = true;
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            p.teleportTo(p.serverLevel(), eye.x, eye.y, eye.z, 180, 30);
            ServerConfig.INSTANCE.animateBuilds = true;
        }).waitTicks(40);
        s.onServerRun(p -> scenery(p.serverLevel())).waitTicks(30);
        s.onServerRun(p -> {
            ServerLevel level = p.serverLevel();
            var cells = ((DriveBlockEntity) level.getBlockEntity(ME.east())).getInternalInventory();
            for (int i = 0; i < 6; i++) cells.addItems(AEItems.ITEM_CELL_64K.stack());
            var patterns = ((PatternProviderBlockEntity) level.getBlockEntity(ME.west())).getLogic().getPatternInv();
            Item plank = Items.SPRUCE_PLANKS;
            patterns.addItems(pattern(level, "spruce_planks", new ItemStack(plank, 4), Map.of(0, Items.SPRUCE_LOG)));
            patterns.addItems(pattern(level, "stick", new ItemStack(Items.STICK, 4), Map.of(0, plank, 3, plank)));
            patterns.addItems(pattern(level, "spruce_fence", new ItemStack(Items.SPRUCE_FENCE, 3),
                    Map.of(0, plank, 1, Items.STICK, 2, plank, 3, plank, 4, Items.STICK, 5, plank)));
            patterns.addItems(pattern(level, "spruce_slab", new ItemStack(Items.SPRUCE_SLAB, 6), Map.of(0, plank, 1, plank, 2, plank)));
            patterns.addItems(pattern(level, "spruce_stairs", new ItemStack(Items.SPRUCE_STAIRS, 4),
                    Map.of(0, plank, 3, plank, 4, plank, 6, plank, 7, plank, 8, plank)));
            patterns.addItems(pattern(level, "spruce_fence_gate", new ItemStack(Items.SPRUCE_FENCE_GATE),
                    Map.of(0, Items.STICK, 1, plank, 2, Items.STICK, 3, Items.STICK, 4, plank, 5, Items.STICK)));
            ((PatternProviderBlockEntity) level.getBlockEntity(ME.west())).getLogic().updatePatterns();
            var upgrades = ((MolecularAssemblerBlockEntity) level.getBlockEntity(ME.west(2))).getUpgrades();
            for (int i = 0; i < 5; i++) upgrades.addItems(AEItems.SPEED_CARD.stack());
            p.getInventory().setItem(0, new ItemStack(BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath("shapewright", "wright_hammer"))));
            ItemStack terminal = AEItems.WIRELESS_TERMINAL.stack();
            ((appeng.items.tools.powered.WirelessTerminalItem) terminal.getItem()).injectAEPower(terminal, 10000, appeng.api.config.Actionable.MODULATE);
            terminal.set(AEComponents.WIRELESS_LINK_TARGET, GlobalPos.of(level.dimension(), ME.above()));
            p.getInventory().setItem(8, terminal);
            p.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().setItem(2, new ItemStack(Items.IRON_AXE));
            p.getInventory().setItem(3, new ItemStack(Items.STONE_BRICKS, 64));
        }).waitTicks(120);
        s.onServerRun(p -> {
            everythingNeeded().forEach((item, n) -> insert(p, item, n));
            insert(p, Items.SPRUCE_LOG, 500);
        }).waitTicks(20);
    }

    private static void wallScene(SelfTest.Seq s) {
        say(s, "Draw a wall", "Survival mode: blocks come from your inventory, then your ME network");
        s.run(() -> {
            LivingClient.selectTool(Tool.WALL);
            LivingClient.selectMaterial(mc("stone_bricks"));
        });
        fly(s, () -> at(0, 10, 12), () -> at(-8.5, 0, -4.5), 50);
        use(s);
        s.waitTicks(10);
        aim(s, () -> at(0.5, 0, -9.5), 40);
        s.waitTicks(6).run(LivingClient::addWaypoint).waitTicks(8);
        aim(s, () -> at(9.5, 0, -4.5), 40);
        s.waitTicks(20);
        use(s);
        s.waitTicks(70);
        s.check("living-wall", () -> standing(Kind.WALL));
    }

    private static void openingScene(SelfTest.Seq s) {
        say(s, "Doors and windows", "Cut them anywhere. They move with the wall");
        s.run(() -> LivingClient.selectTool(Tool.OPENING));
        // The types cycle from the plain window; the door is three steps on
        fly(s, () -> at(0, 5, 4), () -> along(Kind.WALL, 0.5, 1), 40);
        s.run(() -> LivingClient.cycleStyle(Opening.Type.DOOR.ordinal())).waitTicks(25);
        use(s);
        s.waitTicks(30);
        s.run(() -> LivingClient.cycleStyle(Opening.Type.ARCHED_WINDOW.ordinal() - Opening.Type.DOOR.ordinal()));
        aim(s, () -> along(Kind.WALL, 0.22, 2), 30);
        s.waitTicks(12);
        use(s);
        s.waitTicks(25);
        aim(s, () -> along(Kind.WALL, 0.78, 2), 35);
        s.waitTicks(12);
        use(s);
        s.waitTicks(40);
        s.check("living-openings", () -> {
            Spec wall = spec(Kind.WALL);
            List<String> f = new ArrayList<>(standing(Kind.WALL));
            if (wall != null && wall.openings().size() != 3) f.add("expected 3 openings, got " + wall.openings());
            return f;
        });
    }

    private static final Spec[] before = new Spec[1];

    private static void grabScene(SelfTest.Seq s) {
        say(s, "Grab and bend", "Drag any handle. You only pay (or get back) the difference");
        s.run(() -> {
            LivingClient.selectTool(Tool.GRAB);
            before[0] = spec(Kind.WALL);
        });
        fly(s, () -> at(0, 12, 8), () -> handle(Kind.WALL, 1), 40);
        s.waitTicks(15);
        use(s);
        s.waitTicks(8);
        aim(s, () -> at(0.5, 0, -15.5), 45);
        aim(s, () -> at(2.5, 0, -2.5), 55);
        aim(s, () -> at(0.5, 0, -12.5), 35);
        s.waitTicks(10);
        use(s);
        s.waitTicks(50);
        s.check("living-bend", () -> {
            Spec wall = spec(Kind.WALL);
            List<String> f = new ArrayList<>(standing(Kind.WALL));
            if (wall != null && wall.points().equals(before[0].points())) f.add("the wall did not move");
            return f;
        });
        // Height handle
        aim(s, () -> handle(Kind.WALL, -1), 30);
        s.waitTicks(12);
        s.run(() -> before[0] = spec(Kind.WALL));
        use(s);
        s.waitTicks(8);
        aim(s, () -> look.add(0, 2.2, 0), 40);
        s.waitTicks(15);
        use(s);
        s.waitTicks(50);
        s.check("living-taller", () -> {
            Spec wall = spec(Kind.WALL);
            return wall != null && wall.height() > before[0].height() ? standing(Kind.WALL)
                    : List.of("height stayed " + (wall == null ? "?" : wall.height()));
        });
    }

    private static void restyleScene(SelfTest.Seq s) {
        say(s, "Restyle live", "Scroll through styles and materials on a finished build");
        s.run(() -> LivingClient.selectTool(Tool.STYLE));
        fly(s, () -> at(-6, 7, 5), () -> along(Kind.WALL, 0.36, 1), 40);
        s.waitTicks(10);
        for (int i = 0; i < 4; i++) act(s, v -> LivingClient.cycleStyle(1), 34);
        for (String material : List.of("deepslate_bricks", "sandstone", "bricks", "mossy_stone_bricks", "stone_bricks")) {
            act(s, v -> LivingClient.selectMaterial(mc(material)), 30);
        }
        act(s, v -> LivingClient.cycleStyle(2), 40);
        s.check("living-restyle", () -> standing(Kind.WALL));
    }

    private static void stairsScene(SelfTest.Seq s) {
        say(s, "Stairs", "Draw to where you want to be. The floor above opens by itself");
        s.run(() -> {
            LivingClient.selectTool(Tool.STAIRS);
            LivingClient.selectMaterial(mc("dark_oak_planks"));
        });
        fly(s, () -> at(28, 15, 9), () -> at(18.5, 0, 6.5), 60);
        s.waitTicks(8);
        use(s);
        s.waitTicks(10);
        aim(s, () -> at(18.5, 5, -5.5), 55);
        s.waitTicks(30);
        use(s);
        s.waitTicks(80);
        s.check("living-stairs", () -> standing(Kind.STAIRS));
        s.run(() -> LivingClient.selectTool(Tool.STYLE));
        aim(s, () -> along(Kind.STAIRS, 0.3, 0), 20);
        act(s, v -> LivingClient.cycleStyle(3), 40);
        act(s, v -> LivingClient.cycleStyle(1), 50);
    }

    private static void bridgeScene(SelfTest.Seq s) {
        say(s, "Bridges", "Two clicks across a gap");
        s.run(() -> {
            LivingClient.selectTool(Tool.BRIDGE);
            LivingClient.selectMaterial(mc("stone_bricks"));
        });
        fly(s, () -> at(-23, 12, 12), () -> at(-28.5, 4, -1.5), 70);
        s.waitTicks(8);
        use(s);
        s.waitTicks(10);
        aim(s, () -> at(-17.5, 4, -1.5), 45);
        s.waitTicks(30);
        use(s);
        s.waitTicks(80);
        s.check("living-bridge", () -> standing(Kind.BRIDGE));
        fly(s, () -> at(-33, 8, 9), () -> at(-23, 3, -2), 60);
        s.waitTicks(20);
    }

    private static final Map<Item, Integer> wanted = new LinkedHashMap<>();

    private static void craftScene(SelfTest.Seq s) {
        say(s, "Out of something? AE2 crafts it", "The network has spruce logs, but nothing made of spruce");
        s.run(() -> {
            LivingClient.selectTool(Tool.FENCE);
            LivingClient.selectMaterial(mc("spruce_planks"));
        });
        fly(s, () -> at(8, 7, 14), () -> at(-1.5, 0, 4.5), 70);
        use(s);
        s.waitTicks(10);
        aim(s, () -> at(7.5, 0, 6.5), 35);
        s.waitTicks(15);
        s.run(() -> {
            wanted.clear();
            wanted.putAll(Cost.total(Blueprint.of(Spec.of(Kind.FENCE,
                    List.of(O.offset(-2, 0, 4), O.offset(7, 0, 6)), mc("spruce_planks"))).blocks().values()));
        });
        use(s);
        s.waitTicks(70);
        s.run(() -> Services.NETWORK.sendPayloadToServer(LivingActionC2S.of(LivingActionC2S.Action.CRAFT_MISSING)));
        s.waitUntil(() -> SelfTest.onServer(p -> wanted.entrySet().stream()
                .allMatch(e -> stored(p, e.getKey()) >= e.getValue())), 1200, "AE2 never crafted the fence materials");
        s.waitTicks(20);
        use(s);
        s.waitTicks(60);
        s.check("living-ae2-craft", () -> standing(Kind.FENCE));
    }

    private static final Map<Item, Long> beforeRemoval = new LinkedHashMap<>();

    private static void removeScene(SelfTest.Seq s) {
        say(s, "Take it down", "Every block goes back where it came from");
        s.run(() -> LivingClient.selectTool(Tool.REMOVE));
        fly(s, () -> at(3, 8, 8), () -> along(Kind.WALL, 0.4, 1), 60);
        s.waitTicks(30);
        s.onServerRun(p -> {
            beforeRemoval.clear();
            beforeRemoval.put(Items.STONE_BRICKS, stored(p, Items.STONE_BRICKS) + p.getInventory().countItem(Items.STONE_BRICKS));
        });
        use(s);
        s.waitTicks(70);
        s.check("living-removed", () -> SelfTest.onServer(p -> {
            List<String> f = new ArrayList<>();
            if (LivingData.get(p.serverLevel()).all().stream().anyMatch(b -> b.spec().kind() == Kind.WALL)) {
                f.add("the wall is still registered");
            }
            long now = stored(p, Items.STONE_BRICKS) + p.getInventory().countItem(Items.STONE_BRICKS);
            if (now <= beforeRemoval.get(Items.STONE_BRICKS)) f.add("no stone bricks came back");
            return f;
        }));
        say(s, "Changed your mind?", "Ctrl+Z builds it again");
        s.run(() -> LivingClient.selectTool(Tool.WALL));
        s.waitTicks(15).run(LivingClient::onUndo).waitTicks(90);
        s.check("living-undo", () -> standing(Kind.WALL));
    }
}
