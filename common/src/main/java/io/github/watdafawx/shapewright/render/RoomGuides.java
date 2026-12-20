package io.github.watdafawx.shapewright.render;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.shape.RoomGuide;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The machine guide in the world: boxes round the empty machine spots near the player, in a locked preview of a themed
 * room and in rooms that were built, and the name of the machine for the spot looked at. A spot goes once something
 * stands on it. Rooms are remembered on this computer only ({@code config/shapewright-rooms.json}); one that was undone
 * shows nothing, since its blocks are gone.
 */
public final class RoomGuides {

    /** How far away spots are still outlined, and the most boxes drawn. */
    private static final double RANGE = 24;
    private static final int MAX_BOXES = 300;
    /** How often the world is asked again which spots are still empty. */
    private static final long REFRESH_MILLIS = 250;
    private static final int MAX_ROOMS = 32, SAMPLES = 64;

    /** A block of the building to tell whether it (still) stands. */
    private record Sample(int x, int y, int z, String block) {}

    private record Placed(String room, String dimension, RoomGuide.Frame frame, List<Sample> samples) {}

    /** An empty spot: its box in the world, both ends included. {@code built}: in the world, not a preview. */
    public record Spot(RoomGuide.Entry entry, int[] box, boolean built) {
        AABB bounds() { return new AABB(box[0], box[1], box[2], box[3] + 1, box[4] + 1, box[5] + 1); }
    }

    private static final Path FILE = Path.of("config", Constants.MOD_ID + "-rooms.json");
    private static @Nullable Map<String, List<Placed>> placed;

    private static List<Spot> near = List.of();
    private static long nearAt;
    private static @Nullable Level nearLevel;
    private static @Nullable ShapeParams frameShape;
    private static @Nullable RoomGuide.Frame frame;

    private RoomGuides() {}

    // ---- the rooms ------------------------------------------------------------------------------------

    /** Remembers a room that is being built with its anchor at {@code anchor}; other shapes are ignored. */
    public static void placed(@Nullable ShapeParams shape, BlockPos anchor) {
        Minecraft mc = Minecraft.getInstance();
        ThemedRooms.Room room = shape == null ? null : ThemedRooms.byName(shape.schematic());
        RoomGuide.Frame f = room == null ? null : RoomGuide.frame(room, shape);
        if (f == null || mc.level == null) return;
        RoomGuide.Frame where = f.at(anchor.getX(), anchor.getY(), anchor.getZ());
        String dimension = dimension(mc.level);
        List<Placed> rooms = here(mc); // of this world, whatever is open once the blocks are looked through
        CompletableFuture.supplyAsync(() -> samples(shape, anchor)).thenAcceptAsync(samples -> {
            Placed made = new Placed(room.id(), dimension, where, samples);
            rooms.removeIf(p -> p.room().equals(made.room()) && p.dimension().equals(dimension) && sameSpot(p.frame(), where));
            rooms.add(made);
            while (rooms.size() > MAX_ROOMS) rooms.removeFirst();
            nearAt = 0;
            save();
        }, mc).exceptionally(e -> {
            Constants.LOG.warn("[Shapewright] No machine guide for this room", e);
            return null;
        });
    }

    /** Blocks from all over the building. The biggest room has hundreds of thousands: not for the client thread. */
    private static List<Sample> samples(ShapeParams shape, BlockPos anchor) {
        Map<Cell, BlockState> blocks = ShapeMaterials.of(shape);
        List<Sample> samples = new ArrayList<>();
        int step = Math.max(1, blocks.size() / SAMPLES), i = 0;
        for (Map.Entry<Cell, BlockState> e : blocks.entrySet()) {
            if (i++ % step != 0 || e.getValue().isAir() || ShapeMaterials.isMissing(e.getValue()) || isMarker(e.getValue())) continue;
            Cell c = e.getKey();
            samples.add(new Sample(anchor.getX() + c.x(), anchor.getY() + c.y(), anchor.getZ() + c.z(), id(e.getValue())));
        }
        return samples;
    }

    private static boolean sameSpot(RoomGuide.Frame a, RoomGuide.Frame b) {
        return a.dx() == b.dx() && a.dy() == b.dy() && a.dz() == b.dz();
    }

    /** How many copies of this room are remembered in this world. */
    public static int count(ThemedRooms.Room room) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? 0 : (int) here(mc).stream().filter(p -> p.room().equals(room.id())).count();
    }

    /** Stops showing the guide in every copy of this room in this world. */
    public static void forget(ThemedRooms.Room room) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !here(mc).removeIf(p -> p.room().equals(room.id()))) return;
        nearAt = 0;
        save();
    }

    private static List<Placed> here(Minecraft mc) {
        if (placed == null) placed = load();
        String world = "?";
        if (mc.getSingleplayerServer() != null) {
            world = "save:" + mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
        } else if (mc.getCurrentServer() != null) {
            world = "server:" + mc.getCurrentServer().ip;
        }
        return placed.computeIfAbsent(world, k -> new ArrayList<>());
    }

    private static Map<String, List<Placed>> load() {
        Map<String, List<Placed>> out = new HashMap<>();
        if (!Files.exists(FILE)) return out;
        try {
            Map<String, List<Placed>> read = new Gson().fromJson(Files.readString(FILE), new TypeToken<Map<String, List<Placed>>>() {}.getType());
            if (read != null) read.forEach((world, rooms) -> {
                List<Placed> good = new ArrayList<>();
                for (Placed p : rooms) {
                    if (p != null && p.room() != null && p.dimension() != null && p.frame() != null && p.frame().keep() != null
                            && p.frame().keep().length == 6 && p.samples() != null) good.add(p);
                }
                out.put(world, good);
            });
        } catch (IOException | RuntimeException e) {
            Constants.LOG.warn("[Shapewright] Cannot read the placed rooms: {}", e.getMessage());
        }
        return out;
    }

    private static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, new Gson().toJson(placed));
        } catch (IOException e) {
            Constants.LOG.warn("[Shapewright] Cannot save the placed rooms: {}", e.getMessage());
        }
    }

    private static String dimension(Level level) { return level.dimension().location().toString(); }

    private static String id(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(); }

    /** Whether the building is there: some of the blocks it should have, among those this game has loaded. */
    private static boolean stands(Level level, Placed p) {
        int asked = 0, right = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Sample s : p.samples()) {
            if (!level.hasChunk(s.x() >> 4, s.z() >> 4)) continue;
            asked++;
            if (id(level.getBlockState(pos.set(s.x(), s.y(), s.z()))).equals(s.block())) right++;
        }
        return asked < 4 || right * 6 >= asked;
    }

    // ---- the spots ------------------------------------------------------------------------------------

    /** The colored glass and carpet the marked version of a room puts on a spot. */
    private static boolean isMarker(BlockState state) {
        return state.is(Blocks.YELLOW_STAINED_GLASS) || state.is(Blocks.WHITE_STAINED_GLASS) || state.is(Blocks.ORANGE_STAINED_GLASS)
                || state.is(Blocks.WHITE_CARPET);
    }

    /** The spots near the player that still need their machine. */
    public static List<Spot> near() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientConfig.INSTANCE.shouldShowRoomGuide()) return List.of();
        long now = System.currentTimeMillis();
        if (now - nearAt < REFRESH_MILLIS && nearLevel == mc.level) return near;
        nearAt = now;
        nearLevel = mc.level;
        List<Spot> out = new ArrayList<>();
        Vec3 eye = mc.player.getEyePosition();
        BuildPipelineClient.AnchoredShape locked = BuildPipelineClient.getAnchoredShape();
        ThemedRooms.Room room = locked == null ? null : ThemedRooms.byName(locked.shape().schematic());
        if (room != null) {
            if (!locked.shape().equals(frameShape)) {
                frameShape = locked.shape();
                frame = RoomGuide.frame(room, frameShape);
            }
            BlockPos at = locked.origin();
            if (frame != null) collect(out, mc.level, eye, RoomGuide.of(room), frame.at(at.getX(), at.getY(), at.getZ()), false);
        }
        String dimension = dimension(mc.level);
        for (Placed p : here(mc)) {
            int[] k = p.frame().keep();
            if (!p.dimension().equals(dimension) || distance(eye, k) > RANGE || !stands(mc.level, p)) continue;
            for (ThemedRooms.Room r : ThemedRooms.all()) {
                if (r.id().equals(p.room())) collect(out, mc.level, eye, RoomGuide.of(r), p.frame(), true);
            }
        }
        if (out.size() > MAX_BOXES) {
            out.sort(java.util.Comparator.comparingDouble(s -> distance(eye, s.box())));
            out = new ArrayList<>(out.subList(0, MAX_BOXES));
        }
        return near = out;
    }

    private static void collect(List<Spot> out, Level level, Vec3 eye, RoomGuide guide, RoomGuide.Frame frame, boolean built) {
        for (RoomGuide.Entry e : guide.entries()) {
            for (int i = 0; i < e.boxes(); i++) {
                int[] box = frame.box(e.box(i));
                if (box == null || distance(eye, box) > RANGE) continue;
                if (built) box = open(level, box, e);
                if (box != null) out.add(new Spot(e, box, built));
            }
        }
    }

    /** What is left to fill of a spot: all of one big machine until any of it stands, else round the empty blocks of a run. */
    private static int @Nullable [] open(Level level, int[] b, RoomGuide.Entry e) {
        boolean whole = e.whole();
        ResourceLocation id = e.id() == null ? null : ResourceLocation.tryParse(e.id());
        // A terminal is no block: it hangs on the cable next to its spot, which stays empty
        Item part = id == null || BuiltInRegistries.BLOCK.containsKey(id) ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        int[] left = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = b[1]; y <= b[4]; y++) for (int z = b[2]; z <= b[5]; z++) for (int x = b[0]; x <= b[3]; x++) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!state.canBeReplaced() && !isMarker(state)) {
                if (whole) return null;
                continue;
            }
            if (part != null && AE2Integration.hangsInto(level, pos, part)) continue;
            if (left == null) left = new int[]{x, y, z, x, y, z};
            left[0] = Math.min(left[0], x); left[1] = Math.min(left[1], y); left[2] = Math.min(left[2], z);
            left[3] = Math.max(left[3], x); left[4] = Math.max(left[4], y); left[5] = Math.max(left[5], z);
        }
        return left;
    }

    private static double distance(Vec3 p, int[] b) {
        double dx = Math.max(0, Math.max(b[0] - p.x, p.x - b[3] - 1)), dy = Math.max(0, Math.max(b[1] - p.y, p.y - b[4] - 1)),
                dz = Math.max(0, Math.max(b[2] - p.z, p.z - b[5] - 1));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The spot under the crosshair: the nearest one not behind a block (a preview has none to hide it). */
    public static @Nullable Spot looked() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        Vec3 eye = mc.player.getEyePosition(1f), end = eye.add(mc.player.getViewVector(1f).scale(RANGE));
        HitResult hit = mc.player.pick(RANGE, 1f, false);
        double wall = hit.getType() == HitResult.Type.MISS ? RANGE : hit.getLocation().distanceTo(eye);
        Spot best = null;
        double nearest = Double.MAX_VALUE;
        for (Spot s : near()) {
            AABB bounds = s.bounds();
            double d = bounds.contains(eye) ? 0.5 : bounds.clip(eye, end).map(eye::distanceTo).orElse(Double.MAX_VALUE);
            if (d < nearest && (!s.built() || d <= wall + 0.1)) {
                nearest = d;
                best = s;
            }
        }
        return best;
    }

    // ---- what a machine is called ---------------------------------------------------------------------

    /** Whether this game has the block (or cable part) an entry asks for. Things that are no block always count as there. */
    public static boolean installed(RoomGuide.Entry e) {
        ResourceLocation id = e.id() == null ? null : ResourceLocation.tryParse(e.id());
        return id == null || BuiltInRegistries.BLOCK.containsKey(id) || BuiltInRegistries.ITEM.containsKey(id);
    }

    public static String name(RoomGuide.Entry e) {
        ResourceLocation id = e.id() == null ? null : ResourceLocation.tryParse(e.id());
        if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
            String key = BuiltInRegistries.BLOCK.get(id).getDescriptionId();
            return I18n.exists(key) ? I18n.get(key) : e.name();
        }
        return id != null && BuiltInRegistries.ITEM.containsKey(id) ? icon(e).getHoverName().getString() : e.name();
    }

    /** The item that stands for an entry; empty when its mod is missing or it is no block. */
    public static ItemStack icon(RoomGuide.Entry e) {
        String item = e.item() != null ? e.item() : e.id();
        ResourceLocation id = item == null ? null : ResourceLocation.tryParse(item);
        return id == null || !BuiltInRegistries.ITEM.containsKey(id) ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(id));
    }

    public static int color(RoomGuide.Entry e) {
        return switch (e.kind()) {
            case "belt" -> 0xFFFFFF;
            case "drive" -> 0xFF9A3C;
            case "chalk" -> 0xD9B8FF;
            case "decor" -> 0x8FD3FF;
            default -> 0xFFD83D;
        };
    }

    // ---- drawing --------------------------------------------------------------------------------------

    static void render(PoseStack pose, MultiBufferSource.BufferSource buffers, double camX, double camY, double camZ) {
        if (Minecraft.getInstance().options.hideGui) return;
        List<Spot> spots = near();
        if (spots.isEmpty()) return;
        Spot looked = looked();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        for (Spot s : spots) {
            int c = color(s.entry());
            AABB box = s.bounds().move(-camX, -camY, -camZ).inflate(s == looked ? 0.02 : -0.04);
            LevelRenderer.renderLineBox(pose, lines, box, (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, s == looked ? 1f : 0.55f);
        }
        buffers.endBatch(RenderType.lines());
    }

    /** The machine's name under the crosshair. */
    static void renderHud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || mc.player == null) return;
        Spot s = looked();
        if (s == null) return;
        Font font = mc.font;
        RoomGuide.Entry e = s.entry();
        String name = name(e);
        List<String> about = new ArrayList<>();
        if (e.id() != null) about.add(Services.PLATFORM.modName(e.id().substring(0, e.id().indexOf(':'))));
        int[] b = s.box();
        int w = b[3] - b[0] + 1, h = b[4] - b[1] + 1, l = b[5] - b[2] + 1;
        if (w * h * l > 1) about.add(w + " × " + l + " × " + h);
        if (!installed(e)) about.add(I18n.get("shapewright.room_guide.not_installed"));
        String second = String.join(" · ", about);
        ItemStack icon = icon(e);
        int left = icon.isEmpty() ? 0 : 20, width = left + Math.max(font.width(name), font.width(second)) + 8;
        int x = (g.guiWidth() - width) / 2, y = g.guiHeight() / 2 + 14, height = second.isEmpty() ? 16 : 26;
        g.fill(x, y, x + width, y + height, 0xC0101014);
        g.fill(x, y, x + 1, y + height, 0xFF000000 | color(e));
        if (!icon.isEmpty()) g.renderItem(icon, x + 4, y + (height - 16) / 2);
        g.drawString(font, name, x + 4 + left, y + 4, 0xFFFFFFFF);
        if (!second.isEmpty()) g.drawString(font, second, x + 4 + left, y + 14, 0xFFA8A8B0);
    }
}
