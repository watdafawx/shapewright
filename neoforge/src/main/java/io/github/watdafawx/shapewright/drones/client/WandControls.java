package io.github.watdafawx.shapewright.drones.client;

import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient.AnchorTool;
import io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import io.github.watdafawx.shapewright.drones.PersonalArray;
import io.github.watdafawx.shapewright.drones.init.DroneItems;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.item.ArchitectsWandItem;
import io.github.watdafawx.shapewright.drones.network.PlaceBlueprintPacket;
import io.github.watdafawx.shapewright.hud.BuildHud;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The Architect's Wand moves its station's schematic the way Shapewright moves an anchored shape: while it is in hand
 * (and linked), the schematic shows as ghost blocks and the same tool bar appears. Hold the radial menu key and scroll
 * to pick Move / Up-Down / Position / Rotate, Ctrl+scroll to use it (+Shift, 5 blocks), the anchor nudge keys move it
 * too. Right-click puts it where you look with Position, and otherwise opens the station. Client side; every change
 * goes to the server as a {@link PlaceBlueprintPacket} with the new placement, shown at once and corrected if refused.
 */
public final class WandControls implements ExternalAnchor {

    public static final WandControls INSTANCE = new WandControls();

    /** The tools, in tool bar order. */
    public static final List<AnchorTool> TOOLS = List.of(AnchorTool.MOVE, AnchorTool.LIFT, AnchorTool.POSITION, AnchorTool.ROTATE, AnchorTool.VIEW);

    private static AnchorTool tool = AnchorTool.MOVE;
    /** How far away Position picks a spot in the air (Ctrl held). */
    private static int positionDistance = 10;
    private static final double POINT_RANGE = 200;
    private static final int MIN_POSITION_RANGE = 75;

    private WandControls() {}

    /** Client setup: the tool bar takes the anchor controls while the wand is out, and the wand's right-click comes here. */
    public static void install() {
        ExternalAnchor.Holder.set(INSTANCE);
        ArchitectsWandItem.clientUse = WandControls::rightClick;
    }

    public static AnchorTool tool() {
        return tool;
    }

    // ------------------------------------------------------------------ which station

    /** The wand in either hand, or empty. */
    private static ItemStack wand(Player player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.getItem() instanceof ArchitectsWandItem) return stack;
        }
        return ItemStack.EMPTY;
    }

    /** The station the wand in hand is linked to, if it is loaded and within the wand's range; else null. */
    public static @Nullable DroneStationBlockEntity linkedStation() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.level == null) return null;
        BlockPos pos = ArchitectsWandItem.linkedStation(wand(player));
        if (pos == null || !mc.level.isLoaded(pos)) return null;
        if (!(mc.level.getBlockEntity(pos) instanceof DroneStationBlockEntity station)) return null;
        double max = StationConfig.maxWandDistance();
        if (distanceToSchematicSqr(player.position(), station) > max * max) return null;
        return station;
    }

    /** Squared distance from {@code p} to the nearest edge of the station's schematic (or station block if none). */
    public static double distanceToSchematicSqr(Vec3 p, DroneStationBlockEntity station) {
        var bp = station.getBlueprint();
        if (bp == null) return p.distanceToSqr(Vec3.atCenterOf(station.getBlockPos()));
        BlockPos origin = station.getBlockPos().offset(station.getPreviewOffset());
        BlockPos dims = bp.dimensions();
        boolean swap = station.getPreviewRotation() == Rotation.CLOCKWISE_90 || station.getPreviewRotation() == Rotation.COUNTERCLOCKWISE_90;
        int sx = swap ? dims.getZ() : dims.getX();
        int sz = swap ? dims.getX() : dims.getZ();
        double minX = Math.min(origin.getX(), station.getBlockPos().getX());
        double minY = Math.min(origin.getY(), station.getBlockPos().getY());
        double minZ = Math.min(origin.getZ(), station.getBlockPos().getZ());
        double maxX = Math.max(origin.getX() + sx, station.getBlockPos().getX() + 1);
        double maxY = Math.max(origin.getY() + dims.getY(), station.getBlockPos().getY() + 1);
        double maxZ = Math.max(origin.getZ() + sz, station.getBlockPos().getZ() + 1);
        double dx = Math.max(0, Math.max(minX - p.x, p.x - maxX));
        double dy = Math.max(0, Math.max(minY - p.y, p.y - maxY));
        double dz = Math.max(0, Math.max(minZ - p.z, p.z - maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    /** The linked station when its schematic can be moved now, else null. */
    public static @Nullable DroneStationBlockEntity movableStation() {
        DroneStationBlockEntity station = linkedStation();
        return station != null && station.getBlueprint() != null && !station.isBuilding && !station.isPaused() ? station : null;
    }

    public static boolean personal() {
        var p = Minecraft.getInstance().player;
        if (p == null || DroneItems.ARRAY == null) return false;
        ItemStack stack = p.getMainHandItem();
        return stack.getItem() instanceof ArchitectsWandItem && ArchitectsWandItem.linkedStation(stack) == null
            && PersonalArray.worn(p, false);
    }

    public static boolean stationSelected() {
        return tool == AnchorTool.VIEW || movableStation() == null;
    }

    @Override
    public boolean active() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen == null && mc.player != null && ArchitectsWandItem.linkedStation(wand(mc.player)) != null;
    }

    // ------------------------------------------------------------------ input

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || ExternalAnchor.Holder.active() != INSTANCE) return;
        boolean menu = isToolMenuHeld();
        boolean ctrl = Screen.hasControlDown();
        double scroll = event.getScrollDeltaY();
        if ((!menu && !ctrl) || scroll == 0) return;
        int direction = scroll > 0 ? 1 : -1;
        if (movableStation() == null) return;
        if (menu) cycle(direction);
        else use(direction, Screen.hasShiftDown());
        event.setCanceled(true);
    }

    /** Whether the tool bar has the focus: the radial menu key held (with Shift, the menu opens instead). */
    public static boolean isToolMenuHeld() {
        return !Screen.hasShiftDown() && KeyBindings.isKeyDown(KeyBindings.openRadialMenu);
    }

    public static void cycle(int direction) {
        int i = Math.max(0, TOOLS.indexOf(tool));
        tool = TOOLS.get(Math.floorMod(i + (direction > 0 ? -1 : 1), TOOLS.size())); // scroll up = previous, as Shapewright
    }

    /** Uses the selected tool once; {@code direction} is +1 or -1, {@code big} goes 5 blocks. */
    public static void use(int direction, boolean big) {
        DroneStationBlockEntity station = movableStation();
        Player player = Minecraft.getInstance().player;
        if (station == null || player == null) return;
        int n = direction * (big ? 5 : 1);
        switch (tool) {
            case MOVE -> {
                Direction face = pointedFace();
                Direction push = face != null ? face.getOpposite() : player.getDirection();
                move(station, push.getStepX() * n, 0, push.getStepZ() * n);
            }
            case LIFT -> move(station, 0, n, 0);
            case POSITION -> positionDistance = Math.max(1, Math.min(100, positionDistance + n));
            case ROTATE -> place(station, station.getPreviewOffset(),
                station.getPreviewRotation().getRotated(direction > 0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90));
            default -> { }
        }
    }

    @Override
    public void nudgeRelative(int forward, int right, int up) {
        DroneStationBlockEntity station = movableStation();
        Player player = Minecraft.getInstance().player;
        if (station == null || player == null) return;
        Direction facing = player.getDirection(), side = facing.getClockWise();
        move(station, facing.getStepX() * forward + side.getStepX() * right, up, facing.getStepZ() * forward + side.getStepZ() * right);
    }

    /**
     * Right-click with the wand (not sneaking): with Position, the schematic goes where you look; otherwise the
     * linked station's screen opens, wherever it is. Returns whether the click was used.
     */
    public static boolean openLinked() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || wand(mc.player).isEmpty()) return false;
        BlockPos pos = ArchitectsWandItem.linkedStation(wand(mc.player));
        if (pos == null) return rightClick();
        if (mc.player.distanceToSqr(Vec3.atCenterOf(pos)) > Math.pow(StationConfig.maxWandDistance(), 2)) {
            mc.player.displayClientMessage(Component.literal("Station outside wand range (" + (int) StationConfig.maxWandDistance() + " blocks)."), true);
        } else if (mc.level.isLoaded(pos)) {
            if (!(mc.level.getBlockEntity(pos) instanceof DroneStationBlockEntity)) return rightClick();
            mc.setScreen(new DroneStationScreen(pos));
        } else {
            DroneStationScreen.openRemote(pos);
        }
        return true;
    }

    public static boolean rightClick() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null) return false;
        if (personal()) {
            mc.setScreen(new ShapeGeneratorScreen());
            return true;
        }
        DroneStationBlockEntity station = linkedStation();
        if (station == null) {
            BlockPos pos = ArchitectsWandItem.linkedStation(wand(player));
            String reason = pos == null ? "Sneak + right-click a Drone Station to link the wand."
                : mc.level == null || !mc.level.isLoaded(pos) ? "Station chunk outside view. Move closer to " + pos.toShortString()
                : !(mc.level.getBlockEntity(pos) instanceof DroneStationBlockEntity) ? "No station at " + pos.toShortString() + " in this dimension."
                : "Move within " + (int) StationConfig.maxWandDistance() + " blocks of the schematic or empty station.";
            player.displayClientMessage(Component.literal(reason).withStyle(ChatFormatting.YELLOW), true);
            return true;
        }
        if (!Screen.hasAltDown() && tool == AnchorTool.POSITION && movableStation() != null) {
            BlockPos offset = positionOffset();
            if (offset != null) {
                place(station, offset, station.getPreviewRotation());
                return true;
            }
        }
        mc.setScreen(new DroneStationScreen(station.getBlockPos()));
        return true;
    }

    // ------------------------------------------------------------------ placement

    private static void move(DroneStationBlockEntity station, int dx, int dy, int dz) {
        if (dx == 0 && dy == 0 && dz == 0) return;
        place(station, station.getPreviewOffset().offset(dx, dy, dz), station.getPreviewRotation());
    }

    private static void place(DroneStationBlockEntity station, BlockPos offset, Rotation rotation) {
        station.clientPredictPlacement(offset, rotation);
        PacketDistributor.sendToServer(new PlaceBlueprintPacket(station.getBlockPos(), offset, rotation));
    }

    /** The box around the schematic as placed now, once its ghost blocks are ready; else null. */
    private static @Nullable AABB bounds(DroneStationBlockEntity station) {
        var model = StationGhosts.model(station);
        if (model == null) return null;
        BlockPos origin = station.getBlockPos().offset(station.getPreviewOffset());
        BlockPos min = origin.offset(model.min()), max = origin.offset(model.max());
        return new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
    }

    /** The upright side of the schematic under the crosshair while Move is out, else null. */
    public static @Nullable Direction pointedFace() {
        Player player = Minecraft.getInstance().player;
        DroneStationBlockEntity station = movableStation();
        if (tool != AnchorTool.MOVE || player == null || station == null) return null;
        AABB box = bounds(station);
        Vec3 eye = player.getEyePosition();
        if (box == null || box.contains(eye)) return null;
        BlockHitResult hit = AABB.clip(List.of(box), eye, eye.add(player.getLookAngle().scale(POINT_RANGE)), BlockPos.ZERO);
        return hit != null && hit.getDirection().getAxis().isHorizontal() ? hit.getDirection() : null;
    }

    /**
     * Where Position would put the schematic (its new offset from the station), or null: its bottom middle goes to the
     * block in front of the looked-at face, or with Ctrl to a spot in the air the scroll wheel sets.
     */
    public static @Nullable BlockPos positionOffset() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        DroneStationBlockEntity station = movableStation();
        if (tool != AnchorTool.POSITION || player == null || mc.level == null || station == null) return null;
        var model = ClientConfig.ghostBlocks() ? StationGhosts.model(station) : null;
        Vec3 eye = player.getEyePosition();
        BlockPos target;
        if (Screen.hasControlDown()) {
            target = BlockPos.containing(eye.add(player.getLookAngle().scale(positionDistance)));
        } else {
            double range = Math.max(ServerConfig.INSTANCE.getReach(player), MIN_POSITION_RANGE);
            BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(range)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) return null;
            target = hit.getBlockPos().relative(hit.getDirection());
        }
        BlockPos min, max;
        if (model != null) {
            min = model.min();
            max = model.max();
        } else {
            // Wireframe mode never creates a ghost mesh. Transform the two opposite corners instead.
            var dims = station.getBlueprint().dimensions();
            var placement = new Placement(dims, BlockPos.ZERO, station.getPreviewRotation());
            min = placement.relative(0, 0, 0);
            max = placement.relative(dims.getX() - 1, 0, dims.getZ() - 1);
        }
        BlockPos bottomMiddle = new BlockPos((min.getX() + max.getX()) / 2, min.getY(), (min.getZ() + max.getZ()) / 2);
        BlockPos offset = target.subtract(station.getBlockPos()).subtract(bottomMiddle);
        return offset.equals(station.getPreviewOffset()) ? null : offset;
    }

    // ------------------------------------------------------------------ tool bar

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || ExternalAnchor.Holder.active() != INSTANCE) return;
        boolean onlyStation = movableStation() == null;
        boolean focused = !onlyStation && isToolMenuHeld();
        if (onlyStation || tool == AnchorTool.VIEW) {
            BuildHud.toolBar(event.getGuiGraphics(), (onlyStation ? List.of(AnchorTool.VIEW) : TOOLS).stream().map(BuildHud::icon).toList(),
                onlyStation ? 0 : TOOLS.indexOf(tool), focused, Component.literal("Open Station"),
                Component.literal("Right-click to open the linked Drone Station"),
                onlyStation ? Component.literal("Alt + right-click opens station") : Component.translatable("shapewright.anchor_tool.hint_focused", KeyBindings.openRadialMenu.getTranslatedKeyMessage()), List.of());
            return;
        }
        Component key = KeyBindings.openRadialMenu.getTranslatedKeyMessage();
        Component hint = Component.translatable(focused ? "shapewright.anchor_tool.hint_focused"
            : tool == AnchorTool.POSITION ? "shapewright.drone_wand.hint_position" : "shapewright.drone_wand.hint", key);
        BuildHud.toolBar(event.getGuiGraphics(), TOOLS.stream().map(BuildHud::icon).toList(),
            TOOLS.indexOf(tool), focused, Component.translatable(tool.getNameKey()),
            Component.translatable(tool.getDescriptionKey()), hint, java.util.List.of());
    }
}
