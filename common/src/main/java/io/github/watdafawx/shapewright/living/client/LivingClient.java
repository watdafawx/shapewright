package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.hud.HudModel;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.watdafawx.shapewright.item.WrightHammerItem;
import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.LivingPath;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.LivingActionC2S;
import io.github.watdafawx.shapewright.living.net.LivingCrumbleS2C;
import io.github.watdafawx.shapewright.living.net.LivingStatusS2C;
import io.github.watdafawx.shapewright.living.net.LivingStockS2C;
import io.github.watdafawx.shapewright.living.net.LivingSyncS2C;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Client side of the Wright's Hammer. The common mixins, render hooks and packet handlers call only the
 * static methods here; drawing, HUD and effects live in the other classes of this package.
 * <p>
 * Everything is aimed from the player's look direction at the moment of the call, so a script that sets yaw and
 * pitch and then calls {@link #onUse()} works exactly like a player.
 */
public final class LivingClient {

    private LivingClient() {}

    static final ResourceLocation DEFAULT_MATERIAL = ResourceLocation.withDefaultNamespace("stone_bricks");
    /** How long a restyle waits for more scrolling before it is sent. */
    private static final long STYLE_DEBOUNCE_NANOS = 200_000_000L;
    /** How long a sent edit's ghost stays if no answer comes. */
    private static final long PENDING_NANOS = 4_000_000_000L;
    /** Builds further away than this get no handles. */
    static final double HANDLE_RANGE = 72;

    // ---- choices ------------------------------------------------------------------------------------

    private static Tool tool = Tool.WALL;
    private static @Nullable ResourceLocation material;
    private static boolean materialPicked;
    private static final int[] STYLE = new int[Kind.values().length];
    private static final int[] HEIGHT = new int[Kind.values().length];
    private static final int[] WIDTH = new int[Kind.values().length];
    private static int openingType;

    static {
        for (Kind k : Kind.values()) {
            HEIGHT[k.ordinal()] = k.defaultHeight;
            WIDTH[k.ordinal()] = k.defaultWidth;
        }
    }

    // ---- drawing ------------------------------------------------------------------------------------

    private static final List<BlockPos> drawPoints = new ArrayList<>();
    /** Where the next point would go (follows the crosshair), or null when nothing is aimed at. */
    private static @Nullable BlockPos cursor;
    private static int drawLift;

    // ---- grabbing -----------------------------------------------------------------------------------

    /**
     * A handle being dragged.
     *
     * @param point index into {@code spec.points()} being moved, or -1 for the height handle
     */
    record Drag(UUID id, Spec original, int handle, int point, Spec start, Set<BlockPos> ownCells) {}

    private static @Nullable Drag drag;
    private static @Nullable Spec dragSpec;
    private static int dragLift;
    /** Where the handle is drawn: glides after the target so the motion looks smooth. */
    private static @Nullable Vec3 dragShown;
    private static final List<Vec3> trail = new ArrayList<>();

    // ---- what is aimed at (refreshed every tick and every frame) ----------------------------------

    record Handle(UUID id, int index, Vec3 pos) {}

    private static @Nullable Aim.BuildHit buildHit;
    private static @Nullable Handle hoverHandle;
    private static List<Handle> handles = List.of();
    private static @Nullable Opening hoverOpening;
    private static @Nullable Opening openingPreview;

    // ---- restyling ----------------------------------------------------------------------------------

    private static @Nullable UUID styleId;
    private static @Nullable Spec styleSpec;
    private static long styleChangedAt;
    private static boolean styleSent;

    // ---- edits sent, shown as ghosts until the server answers ---------------------------------------

    record Pending(@Nullable Spec before, @Nullable Spec after, long sentAt, LivingActionC2S.Action action) {}

    private static final Map<UUID, Pending> pending = new LinkedHashMap<>();
    /** The points of a CREATE in flight, to give back if the server refuses it. */
    private static final Map<UUID, List<BlockPos>> createdPoints = new HashMap<>();

    // ---- server answers -----------------------------------------------------------------------------

    record CraftOffer(List<LivingStatusS2C.Missing> missing, long at) {}

    private static @Nullable CraftOffer craftOffer;

    // ---- housekeeping -------------------------------------------------------------------------------

    private static @Nullable ClientLevel lastLevel;
    private static boolean wasHolding;
    private static int ticksHeld;
    private static final Map<Integer, Integer> keyHeld = new HashMap<>();
    private static boolean enterWasDown;

    /** One line on the hammer's HUD, for messages that belong to the mod as a whole. */
    public static void toast(Component text, HudModel.Tone tone) {
        LivingHud.toast(text, tone);
    }

    public static boolean isHoldingHammer() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && !mc.player.isSpectator()
                && mc.player.getMainHandItem().getItem() instanceof WrightHammerItem;
    }

    // =================================================================================================
    // Public API (also driven by the scripted demo and tests)
    // =================================================================================================

    public static void selectTool(Tool t) {
        if (t == tool) return;
        Tool old = tool;
        tool = t;
        if (!t.draws()) {
            drawPoints.clear();
            drawLift = 0;
        }
        if (drag != null) cancelDrag();
        if (old == Tool.STYLE) flushStyle();
        refresh(1f);
    }

    public static Tool tool() {
        return tool;
    }

    /** Next/previous style: of what is drawn, of the build under the crosshair (STYLE), or the opening type. */
    public static void cycleStyle(int step) {
        if (step == 0) return;
        switch (tool) {
            case STYLE -> editTarget(s -> s.withStyle(s.style() + step));
            case OPENING -> {
                openingType = Math.floorMod(openingType + step, Opening.Type.values().length);
                Sfx.tick(1.2f + openingType * 0.1f);
                refresh(1f);
            }
            default -> {
                Kind k = drawKind();
                STYLE[k.ordinal()] = Math.floorMod(STYLE[k.ordinal()] + step, k.styleCount());
                Sfx.restyle();
            }
        }
    }

    public static void cycleMaterial(int step) {
        if (step == 0) return;
        List<Stock.Choice> list = Stock.choices();
        if (list.isEmpty()) {
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.no_materials"), HudModel.Tone.BAD);
            Sfx.error();
            return;
        }
        if (tool == Tool.STYLE) {
            editTarget(s -> {
                int i = Stock.indexOf(s.material());
                int next = i < 0 ? (step > 0 ? 0 : list.size() - 1) : Math.floorMod(i + step, list.size());
                return s.withMaterial(list.get(next).id());
            });
            return;
        }
        int i = Stock.indexOf(material());
        int next = i < 0 ? (step > 0 ? 0 : list.size() - 1) : Math.floorMod(i + step, list.size());
        material = list.get(next).id();
        materialPicked = true;
        Sfx.material();
    }

    public static void selectMaterial(ResourceLocation id) {
        if (tool == Tool.STYLE && aimedEditable() != null) {
            editTarget(s -> s.withMaterial(id));
            return;
        }
        material = id;
        materialPicked = true;
    }

    /** Taller/shorter (wider/narrower for stairs and bridges). Raises the handle while dragging. */
    public static void resize(int step) {
        if (step == 0) return;
        if (drag != null) {
            lift(step);
            return;
        }
        if (tool == Tool.STYLE) {
            editTarget(s -> resized(s, step));
            return;
        }
        Kind k = drawKind();
        if (usesWidth(k)) WIDTH[k.ordinal()] = Math.clamp(WIDTH[k.ordinal()] + step, k.minWidth, k.maxWidth);
        else HEIGHT[k.ordinal()] = Math.clamp(HEIGHT[k.ordinal()] + step, k.minHeight, k.maxHeight);
        Sfx.tick(1f + Math.signum(step) * 0.2f);
    }

    /** Raises or lowers the grabbed handle (or the point being drawn). */
    public static void lift(int step) {
        if (step == 0) return;
        if (drag != null) {
            dragLift = Math.clamp(dragLift + step, -32, 32);
            Sfx.tick(1f + dragLift * 0.04f);
            refresh(1f);
        } else if (tool.draws() && !drawPoints.isEmpty()) {
            drawLift = Math.clamp(drawLift + step, -32, 32);
            Sfx.tick(1f + drawLift * 0.04f);
            refresh(1f);
        }
    }

    /** Adds a bend at the crosshair and keeps drawing (what sneak + use does). Starts a line if none is drawn. */
    public static void addWaypoint() {
        if (!tool.draws()) return;
        refresh(1f);
        if (cursor == null) {
            Sfx.error();
            return;
        }
        if (!drawPoints.isEmpty() && drawPoints.getLast().equals(cursor)) return;
        if (drawPoints.size() >= Spec.MAX_POINTS - 1) {
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.too_many_points", Spec.MAX_POINTS), HudModel.Tone.BAD);
            Sfx.error();
            return;
        }
        drawPoints.add(cursor);
        drawLift = 0;
        Sfx.point(Vec3.atCenterOf(cursor), drawPoints.size());
    }

    /** Drawing a line, or holding a handle. */
    public static boolean isBusy() {
        return !drawPoints.isEmpty() || drag != null;
    }

    /** Every build the server told us about nearby, by id. Read-only. */
    public static Map<UUID, Spec> builds() {
        return Builds.specs();
    }

    /**
     * Where a build's handle is drawn. Indices: control point {@code i} = i, middle of segment {@code i} = 100 + i,
     * height = -1. Null when the build or handle does not exist.
     */
    public static @Nullable Vec3 handlePosition(UUID id, int handleIndex) {
        Spec spec = Builds.specs().get(id);
        return spec == null ? null : handlePos(spec, handleIndex);
    }

    // =================================================================================================
    // Input (only called while isHoldingHammer())
    // =================================================================================================

    /** Use key went down (called once per press). */
    public static void onUse() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (menuHeld() && !Screen.hasShiftDown()) {
            LivingHud.nextLook();
            Sfx.tool();
            return;
        }
        refresh(1f);
        switch (tool) {
            case WALL, FENCE, STAIRS, BRIDGE -> useDraw(mc.player.isShiftKeyDown());
            case GRAB -> useGrab();
            case OPENING -> useOpening();
            case STYLE -> {
                // Use applies right away instead of waiting for the pause
                if (styleSpec != null && !styleSent) sendStyle();
                else if (aimedEditable() == null) hintNoTarget();
            }
            case REMOVE -> useRemove();
        }
    }

    /** Attack key went down (called once per press). */
    public static void onAttack() {
        refresh(1f);
        switch (tool) {
            case WALL, FENCE, STAIRS, BRIDGE -> {
                if (!drawPoints.isEmpty()) {
                    drawPoints.removeLast();
                    drawLift = 0;
                    Sfx.unpoint();
                }
            }
            case GRAB -> {
                if (drag != null) {
                    cancelDrag();
                    Sfx.unpoint();
                }
            }
            case OPENING -> {
                Builds.Build b = aimedEditable();
                if (b != null && hoverOpening != null) {
                    List<Opening> left = new ArrayList<>(b.spec().openings());
                    left.remove(hoverOpening);
                    send(LivingActionC2S.Action.UPDATE, b.id(), b.spec(), b.spec().withOpenings(left));
                    Sfx.unpoint();
                }
            }
            case STYLE -> {
                if (styleSpec != null && !styleSent) {
                    styleId = null;
                    styleSpec = null;
                    Sfx.unpoint();
                }
            }
            case REMOVE -> {}
        }
    }

    /** Mouse wheel. Return true to keep vanilla from switching hotbar slots. */
    public static boolean onScroll(double amount) {
        if (amount == 0) return false;
        int up = amount > 0 ? 1 : -1;
        // Lists go the way the hotbar does: wheel down moves right / down
        int step = -up;
        boolean ctrl = Screen.hasControlDown(), shift = Screen.hasShiftDown();
        if (menuHeld() && !shift) {
            selectTool(tool.next(step));
            Sfx.tool();
            return true;
        }
        if (ctrl && shift) {
            resize(up);
            return true;
        }
        if (ctrl) {
            cycleStyle(step);
            return true;
        }
        if (shift) {
            cycleMaterial(step);
            return true;
        }
        if (drag != null) {
            lift(up);
            return true;
        }
        if (tool == Tool.STYLE && aimedEditable() != null) {
            cycleStyle(step);
            return true;
        }
        if (tool == Tool.OPENING && aimedWall() != null) {
            cycleStyle(step);
            return true;
        }
        return false;
    }

    /** Ctrl+Z / Ctrl+Y bindings. Return true if the hammer handled undo. */
    public static boolean onUndo() {
        if (drag != null) {
            cancelDrag();
            return true;
        }
        if (!drawPoints.isEmpty()) {
            drawPoints.removeLast();
            Sfx.unpoint();
            return true;
        }
        Services.NETWORK.sendPayloadToServer(LivingActionC2S.of(LivingActionC2S.Action.UNDO));
        Sfx.unpoint();
        return true;
    }

    // =================================================================================================
    // Every client tick / frame
    // =================================================================================================

    /** Every client tick while in a world, whether or not the hammer is held. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != lastLevel) {
            lastLevel = mc.level;
            Builds.clear();
            Crumble.clear();
            Stock.clear();
            pending.clear();
            createdPoints.clear();
            resetWork();
            wasHolding = false;
        }
        boolean holding = isHoldingHammer();
        if (holding && !wasHolding) {
            request(LivingActionC2S.Action.SYNC);
            request(LivingActionC2S.Action.STOCK);
            ticksHeld = 0;
        } else if (!holding && wasHolding) {
            flushStyle();
            resetWork();
            LivingRender.freeAll();
        }
        wasHolding = holding;
        long now = System.nanoTime();
        pending.values().removeIf(p -> now - p.sentAt() > PENDING_NANOS);
        if (styleSpec != null && !styleSent && now - styleChangedAt >= STYLE_DEBOUNCE_NANOS) sendStyle();
        if (craftOffer != null && now - craftOffer.at() > 20_000_000_000L) craftOffer = null;
        if (!holding) return;

        ticksHeld++;
        if (ticksHeld % 60 == 0) request(LivingActionC2S.Action.STOCK);
        if (ticksHeld % 100 == 50) request(LivingActionC2S.Action.SYNC);
        if (!materialPicked && Stock.received()) material = Stock.preferred(DEFAULT_MATERIAL);
        keys(mc);
        refresh(1f);
    }

    public static void renderHud(GuiGraphics graphics) {
        if (!isHoldingHammer()) return;
        try {
            LivingHud.render(graphics);
        } catch (RuntimeException e) {
            // Never break the HUD over a hammer overlay
        }
    }

    public static void renderWorld(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                   double camX, double camY, double camZ) {
        try {
            Crumble.render(poseStack, buffers, camX, camY, camZ);
        } catch (RuntimeException ignored) {
            // A broken effect must not take the frame down
        }
        boolean holding = isHoldingHammer();
        if (!holding && pending.isEmpty()) return;
        try {
            if (holding) refresh(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true));
            LivingRender.render(poseStack, buffers, camX, camY, camZ, holding);
        } catch (RuntimeException ignored) {
            // A broken effect must not take the frame down
        }
    }

    // =================================================================================================
    // From the server
    // =================================================================================================

    public static void onSync(LivingSyncS2C packet) {
        Builds.replace(packet);
        // Edits the server has now applied need no ghost any more
        pending.entrySet().removeIf(e -> {
            Spec now = Builds.specs().get(e.getKey());
            Pending p = e.getValue();
            return p.after() == null ? now == null : p.after().equals(now);
        });
        if (styleSent && styleId != null && styleSpec != null && styleSpec.equals(Builds.specs().get(styleId))) {
            styleId = null;
            styleSpec = null;
            styleSent = false;
        }
        if (drag != null && !Builds.specs().containsKey(drag.id())) cancelDrag();
    }

    public static void onStatus(LivingStatusS2C packet) {
        pending.remove(packet.id());
        if (styleSent && packet.id().equals(styleId)) {
            // The restyle is done (or refused): the synced build shows it from here
            styleId = null;
            styleSpec = null;
            styleSent = false;
        }
        List<BlockPos> created = createdPoints.remove(packet.id());
        if (packet.ok()) {
            craftOffer = null;
            LivingHud.onStatus(packet);
            Sfx.ok();
        } else {
            if (styleId != null && styleId.equals(packet.id())) {
                styleId = null;
                styleSpec = null;
                styleSent = false;
            }
            // A refused new build comes back to the pen, so nothing is lost
            if (created != null && drawPoints.isEmpty() && tool.draws()) drawPoints.addAll(created.subList(0, created.size() - 1));
            craftOffer = packet.missing().isEmpty() ? null : new CraftOffer(List.copyOf(packet.missing()), System.nanoTime());
            LivingHud.onStatus(packet);
            Sfx.error();
        }
        request(LivingActionC2S.Action.STOCK);
    }

    public static void onStock(LivingStockS2C packet) {
        Stock.update(packet);
    }

    public static void onCrumble(LivingCrumbleS2C packet) {
        Crumble.add(packet);
    }

    // =================================================================================================
    // Internals
    // =================================================================================================

    /** The mod's menu key (default Left Alt) is held: the wheel picks tools. */
    static boolean menuHeld() {
        return !KeyBindings.openRadialMenu.isUnbound() && KeyBindings.isKeyDown(KeyBindings.openRadialMenu);
    }

    static Kind drawKind() {
        return tool.kind != null ? tool.kind : Kind.WALL;
    }

    static boolean usesWidth(Kind k) {
        return k == Kind.STAIRS || k == Kind.BRIDGE;
    }

    static ResourceLocation material() {
        if (material == null) material = Stock.received() ? Stock.preferred(DEFAULT_MATERIAL) : DEFAULT_MATERIAL;
        return material;
    }

    static int styleOf(Kind k) {
        return STYLE[k.ordinal()];
    }

    static int heightOf(Kind k) {
        return HEIGHT[k.ordinal()];
    }

    static int widthOf(Kind k) {
        return WIDTH[k.ordinal()];
    }

    static Opening.Type openingType() {
        return Opening.Type.values()[openingType];
    }

    static List<BlockPos> drawPoints() {
        return drawPoints;
    }

    static @Nullable BlockPos cursor() {
        return cursor;
    }

    static @Nullable Drag drag() {
        return drag;
    }

    static @Nullable Spec dragSpec() {
        return dragSpec;
    }

    static @Nullable Vec3 dragShown() {
        return dragShown;
    }

    static List<Vec3> trail() {
        return trail;
    }

    static List<Handle> handles() {
        return handles;
    }

    static @Nullable Handle hoverHandle() {
        return hoverHandle;
    }

    static @Nullable Opening hoverOpening() {
        return hoverOpening;
    }

    static @Nullable CraftOffer craftOffer() {
        return craftOffer;
    }

    static Map<UUID, Pending> pending() {
        return pending;
    }

    static @Nullable UUID styleId() {
        return styleId;
    }

    static @Nullable Spec styleSpec() {
        return styleSpec;
    }

    static @Nullable Aim.BuildHit buildHit() {
        return buildHit;
    }

    /** The build under the crosshair, if the player may change it. */
    static @Nullable Builds.Build aimedEditable() {
        Builds.Build b = aimed();
        return b != null && b.editable() ? b : null;
    }

    static @Nullable Builds.Build aimed() {
        return buildHit == null ? null : Builds.get(buildHit.id());
    }

    private static @Nullable Builds.Build aimedWall() {
        Builds.Build b = aimedEditable();
        return b != null && b.spec().kind() == Kind.WALL ? b : null;
    }

    /** What the hammer would make right now if used: the spec being drawn, with the crosshair as its last point. */
    static @Nullable Spec drawSpec() {
        if (!tool.draws() || drawPoints.isEmpty()) return null;
        List<BlockPos> pts = new ArrayList<>(drawPoints);
        if (cursor != null && !cursor.equals(pts.getLast())) pts.add(cursor);
        if (pts.size() < 2) return null;
        Kind k = drawKind();
        return new Spec(k, pts, HEIGHT[k.ordinal()], WIDTH[k.ordinal()], STYLE[k.ordinal()], material(), List.of());
    }

    /** The build being edited right now and how it would look: drives the ghost and the cost line. */
    record Preview(@Nullable UUID id, @Nullable Spec before, @Nullable Spec after, boolean removing) {}

    static @Nullable Preview preview() {
        switch (tool) {
            case WALL, FENCE, STAIRS, BRIDGE -> {
                Spec s = drawSpec();
                return s == null ? null : new Preview(null, null, s, false);
            }
            case GRAB -> {
                if (drag == null || dragSpec == null) return null;
                return new Preview(drag.id(), drag.original(), dragSpec, false);
            }
            case OPENING -> {
                Builds.Build b = aimedWall();
                if (b == null || openingPreview == null) return null;
                List<Opening> list = new ArrayList<>(b.spec().openings());
                if (hoverOpening != null) list.remove(hoverOpening);
                list.add(openingPreview);
                return new Preview(b.id(), b.spec(), b.spec().withOpenings(list), false);
            }
            case STYLE -> {
                if (styleId != null && styleSpec != null) {
                    Builds.Build b = Builds.get(styleId);
                    if (b != null && !b.spec().equals(styleSpec)) return new Preview(b.id(), b.spec(), styleSpec, false);
                }
                return null;
            }
            case REMOVE -> {
                Builds.Build b = aimedEditable();
                return b == null ? null : new Preview(b.id(), b.spec(), null, true);
            }
        }
        return null;
    }

    // ---- aiming -------------------------------------------------------------------------------------

    /** Works out everything that depends on where the player looks. Cheap: one block ray and a cell walk. */
    static void refresh(float partialTick) {
        Aim.Ray ray = Aim.ray(partialTick);
        if (ray == null) return;
        buildHit = tool.draws() || tool == Tool.GRAB && drag != null ? null : Aim.build(ray);

        if (tool.draws()) {
            Integer plane = drawPoints.isEmpty() ? null : drawPoints.getLast().getY();
            Aim.Target t = Aim.target(ray, null, plane);
            cursor = t == null ? null : t.cell().above(drawPoints.isEmpty() ? 0 : drawLift);
        } else {
            cursor = null;
        }

        handles = tool == Tool.GRAB ? findHandles() : List.of();
        hoverHandle = null;
        if (tool == Tool.GRAB && drag == null) {
            double best = Double.MAX_VALUE;
            for (Handle h : handles) {
                double dist = h.pos().distanceTo(ray.from());
                double miss = Aim.miss(ray, h.pos());
                double tolerance = Math.max(0.55, dist * 0.035);
                if (miss <= tolerance && miss / tolerance < best) {
                    best = miss / tolerance;
                    hoverHandle = h;
                }
            }
        }
        if (drag != null) updateDrag(ray);

        hoverOpening = null;
        openingPreview = null;
        if (tool == Tool.OPENING) {
            Builds.Build b = aimedWall();
            if (b != null && buildHit != null) {
                LivingPath path = paths(b.spec());
                double at = Math.round(path.nearest(buildHit.point()) * 2) / 2.0;
                for (Opening o : b.spec().openings()) {
                    if (Math.abs(o.at() - at) <= o.type().width / 2.0 + 0.5) {
                        hoverOpening = o;
                        break;
                    }
                }
                openingPreview = new Opening(openingType(), (float) at);
                if (hoverOpening != null && hoverOpening.type() == openingType()) openingPreview = null;
            }
        }
    }

    private static final Map<Spec, LivingPath> PATHS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Spec, LivingPath> eldest) {
            return size() > 300;
        }
    };

    static LivingPath paths(Spec spec) {
        return PATHS.computeIfAbsent(spec, s -> LivingPath.of(s.points()));
    }

    private static List<Handle> findHandles() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return List.of();
        Vec3 eye = mc.player.getEyePosition();
        List<Handle> out = new ArrayList<>();
        for (Builds.Build b : Builds.all()) {
            if (!b.editable()) continue;
            if (b.box().distanceToSqr(eye) > HANDLE_RANGE * HANDLE_RANGE) continue;
            Spec spec = drag != null && drag.id().equals(b.id()) && dragSpec != null ? dragSpec : b.spec();
            int n = spec.points().size();
            for (int i = 0; i < n; i++) add(out, b.id(), spec, i);
            for (int i = 0; i + 1 < n; i++) add(out, b.id(), spec, 100 + i);
            add(out, b.id(), spec, -1);
        }
        return out;
    }

    private static void add(List<Handle> out, UUID id, Spec spec, int index) {
        Vec3 p = handlePos(spec, index);
        if (p != null) out.add(new Handle(id, index, p));
    }

    /** Height of the handles above a point's cell. */
    private static double handleRise(Spec spec) {
        return switch (spec.kind()) {
            case WALL, FENCE -> spec.height() + 0.55;
            case STAIRS, BRIDGE -> 0.6;
        };
    }

    static @Nullable Vec3 handlePos(Spec spec, int index) {
        List<BlockPos> pts = spec.points();
        if (pts.isEmpty()) return null;
        if (index >= 0 && index < pts.size()) return LivingPath.centre(pts.get(index)).add(0, handleRise(spec), 0);
        if (index >= 100 && index - 100 + 1 < pts.size()) {
            LivingPath path = paths(spec);
            int i = index - 100;
            return path.at((path.pointDistance(i) + path.pointDistance(i + 1)) / 2).add(0, handleRise(spec), 0);
        }
        if (index == -1 && pts.size() >= 2) {
            LivingPath path = paths(spec);
            Vec3 mid = path.at(path.length() / 2);
            return switch (spec.kind()) {
                case WALL, FENCE -> mid.add(0, spec.height() + 1.7, 0);
                case BRIDGE -> mid.add(0, -1.5 - spec.height(), 0);
                case STAIRS -> null;
            };
        }
        return null;
    }

    // ---- drawing ------------------------------------------------------------------------------------

    private static void useDraw(boolean sneaking) {
        if (cursor == null) {
            Sfx.error();
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.no_target"), HudModel.Tone.BAD);
            return;
        }
        if (drawPoints.isEmpty() || sneaking) {
            addWaypoint();
            return;
        }
        Spec spec = drawSpec();
        if (spec == null) return;
        if (!spec.isBuildable()) {
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.too_long", (int) Spec.MAX_LENGTH), HudModel.Tone.BAD);
            Sfx.error();
            return;
        }
        UUID id = UUID.randomUUID();
        createdPoints.put(id, new ArrayList<>(spec.points()));
        send(LivingActionC2S.Action.CREATE, id, null, spec);
        Sfx.build(Vec3.atCenterOf(spec.points().getLast()));
        drawPoints.clear();
        drawLift = 0;
    }

    // ---- grabbing -----------------------------------------------------------------------------------

    private static void useGrab() {
        if (drag != null) {
            dropDrag();
            return;
        }
        Handle h = hoverHandle;
        if (h == null) {
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.no_handle"), HudModel.Tone.QUIET);
            Sfx.error();
            return;
        }
        Builds.Build b = Builds.get(h.id());
        if (b == null) return;
        Spec start = b.spec();
        int point = h.index();
        if (h.index() >= 100) {
            // Grabbing the middle of a segment puts a new point there: that is how a straight wall gets bent
            if (start.points().size() >= Spec.MAX_POINTS) {
                LivingHud.toast(Component.translatable("shapewright.living.ui.toast.too_many_points", Spec.MAX_POINTS), HudModel.Tone.BAD);
                Sfx.error();
                return;
            }
            int seg = h.index() - 100;
            LivingPath path = paths(start);
            Vec3 mid = path.at((path.pointDistance(seg) + path.pointDistance(seg + 1)) / 2);
            BlockPos inserted = BlockPos.containing(mid.x, Math.round(mid.y), mid.z);
            List<BlockPos> pts = new ArrayList<>(start.points());
            if (pts.contains(inserted)) inserted = inserted.above();
            pts.add(seg + 1, inserted);
            start = start.withPoints(pts);
            point = seg + 1;
        } else if (h.index() < 0) {
            point = -1;
        }
        drag = new Drag(b.id(), b.spec(), h.index(), point, start, Set.copyOf(b.blueprint().blocks().keySet()));
        dragSpec = start;
        dragLift = 0;
        dragShown = h.pos();
        trail.clear();
        Sfx.pickUp(h.pos());
        refresh(1f);
    }

    private static void updateDrag(Aim.Ray ray) {
        Drag d = drag;
        if (d == null) return;
        Spec s = d.start();
        Vec3 target;
        if (d.point() < 0) {
            Vec3 base = handlePos(d.original(), -1);
            if (base == null) return;
            double y = Aim.heightOnVertical(ray, base);
            Kind k = s.kind();
            int h = k == Kind.BRIDGE
                    ? (int) Math.round(d.original().height() + (base.y - y)) + dragLift
                    : (int) Math.round(d.original().height() + (y - base.y)) + dragLift;
            dragSpec = s.withHeight(h);
            Vec3 shown = handlePos(dragSpec, -1);
            target = shown != null ? shown : base;
        } else {
            BlockPos was = s.points().get(d.point());
            Predicate<BlockPos> skip = pos -> d.ownCells().contains(pos);
            Aim.Target t = Aim.target(ray, skip, was.getY());
            if (t != null) {
                BlockPos next = t.cell().above(dragLift);
                List<BlockPos> pts = new ArrayList<>(s.points());
                pts.set(d.point(), next);
                boolean clash = (d.point() > 0 && pts.get(d.point() - 1).equals(next))
                        || (d.point() + 1 < pts.size() && pts.get(d.point() + 1).equals(next));
                if (!clash) dragSpec = s.withPoints(pts);
            }
            Vec3 shown = dragSpec == null ? null : handlePos(dragSpec, d.point());
            target = shown != null ? shown : LivingPath.centre(was);
        }
        // Glide towards the target: smooth even though the build snaps to whole blocks
        dragShown = dragShown == null ? target : dragShown.lerp(target, 0.35);
        trail.add(dragShown);
        while (trail.size() > 24) trail.removeFirst();
    }

    private static void dropDrag() {
        Drag d = drag;
        Spec next = dragSpec;
        Vec3 at = dragShown;
        drag = null;
        dragSpec = null;
        dragShown = null;
        trail.clear();
        if (d == null || next == null) return;
        if (next.equals(d.original())) {
            Sfx.unpoint();
            return;
        }
        if (!next.isBuildable()) {
            LivingHud.toast(Component.translatable("shapewright.living.ui.toast.too_long", (int) Spec.MAX_LENGTH), HudModel.Tone.BAD);
            Sfx.error();
            return;
        }
        send(LivingActionC2S.Action.UPDATE, d.id(), d.original(), next);
        if (at != null) Sfx.drop(at);
    }

    private static void cancelDrag() {
        drag = null;
        dragSpec = null;
        dragShown = null;
        dragLift = 0;
        trail.clear();
    }

    // ---- openings, restyling, removing ----------------------------------------------------------------

    private static void useOpening() {
        Builds.Build b = aimedWall();
        if (b == null) {
            hintNoTarget();
            return;
        }
        if (openingPreview == null) return;
        List<Opening> list = new ArrayList<>(b.spec().openings());
        if (hoverOpening != null) list.remove(hoverOpening);
        if (list.size() >= Spec.MAX_OPENINGS) {
            Sfx.error();
            return;
        }
        list.add(openingPreview);
        send(LivingActionC2S.Action.UPDATE, b.id(), b.spec(), b.spec().withOpenings(list));
        if (buildHit != null) Sfx.build(buildHit.point());
    }

    private static void useRemove() {
        Builds.Build b = aimedEditable();
        if (b == null) {
            hintNoTarget();
            return;
        }
        send(LivingActionC2S.Action.REMOVE, b.id(), b.spec(), null);
        Sfx.remove(buildHit != null ? buildHit.point() : b.box().getCenter());
    }

    /** Changes the aimed build's spec live (STYLE tool); sent after a short pause. */
    private static void editTarget(java.util.function.UnaryOperator<Spec> change) {
        Builds.Build b = aimedEditable();
        // Keep working on the build already being restyled while its change is waiting
        if (styleId != null && styleSpec != null && !styleSent && (b == null || !b.id().equals(styleId))) {
            Builds.Build current = Builds.get(styleId);
            if (current != null && b == null) b = current;
            else flushStyle();
        }
        if (b == null) {
            if (aimed() != null) {
                LivingHud.toast(Component.translatable("shapewright.living.ui.toast.not_yours"), HudModel.Tone.BAD);
                Sfx.error();
            } else {
                hintNoTarget();
            }
            return;
        }
        Spec base = styleId != null && styleId.equals(b.id()) && styleSpec != null ? styleSpec : b.spec();
        Spec next = change.apply(base);
        if (next.equals(base)) return;
        styleId = b.id();
        styleSpec = next;
        styleSent = false;
        styleChangedAt = System.nanoTime();
        Sfx.restyle();
    }

    private static Spec resized(Spec s, int step) {
        return usesWidth(s.kind()) ? s.withWidth(s.width() + step) : s.withHeight(s.height() + step);
    }

    private static void sendStyle() {
        if (styleId == null || styleSpec == null) return;
        Builds.Build b = Builds.get(styleId);
        styleSent = true;
        if (b == null || b.spec().equals(styleSpec)) {
            styleId = null;
            styleSpec = null;
            return;
        }
        send(LivingActionC2S.Action.UPDATE, styleId, b.spec(), styleSpec);
    }

    private static void flushStyle() {
        if (styleSpec != null && !styleSent) sendStyle();
        styleId = null;
        styleSpec = null;
        styleSent = false;
    }

    private static void hintNoTarget() {
        LivingHud.toast(Component.translatable("shapewright.living.ui.toast.aim_at_build"), HudModel.Tone.QUIET);
        Sfx.error();
    }

    private static void resetWork() {
        drawPoints.clear();
        drawLift = 0;
        cancelDrag();
        styleId = null;
        styleSpec = null;
        styleSent = false;
        cursor = null;
        buildHit = null;
        hoverHandle = null;
        handles = List.of();
    }

    // ---- network ------------------------------------------------------------------------------------

    private static void send(LivingActionC2S.Action action, UUID id, @Nullable Spec before, @Nullable Spec after) {
        Spec payload = after != null ? after : before;
        Services.NETWORK.sendPayloadToServer(new LivingActionC2S(action, id,
                action == LivingActionC2S.Action.REMOVE || payload == null ? new net.minecraft.nbt.CompoundTag() : payload.save()));
        pending.put(id, new Pending(before, after, System.nanoTime(), action));
    }

    private static void request(LivingActionC2S.Action action) {
        try {
            Services.NETWORK.sendPayloadToServer(LivingActionC2S.of(action));
        } catch (RuntimeException ignored) {
            // Not connected to a server that knows living builds
        }
    }

    // ---- keys ---------------------------------------------------------------------------------------

    private static void keys(Minecraft mc) {
        long window = mc.getWindow().getWindow();
        boolean enter = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_ENTER) || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_KP_ENTER);
        if (enter && !enterWasDown && mc.screen == null && craftOffer != null) {
            boolean any = craftOffer.missing().stream().anyMatch(LivingStatusS2C.Missing::craftable);
            if (any) {
                request(LivingActionC2S.Action.CRAFT_MISSING);
                LivingHud.toast(Component.translatable("shapewright.living.ui.toast.crafting"), HudModel.Tone.GOOD);
                Sfx.ok();
                craftOffer = null;
            }
        }
        enterWasDown = enter;
        if (mc.screen != null) {
            keyHeld.clear();
            return;
        }
        repeat(KeyBindings.anchorLeft, () -> cycleStyle(-1));
        repeat(KeyBindings.anchorRight, () -> cycleStyle(1));
        repeat(KeyBindings.anchorForward, () -> cycleMaterial(-1));
        repeat(KeyBindings.anchorBack, () -> cycleMaterial(1));
        repeat(KeyBindings.anchorUp, () -> {
            if (drag != null || !drawPoints.isEmpty()) lift(1);
            else resize(1);
        });
        repeat(KeyBindings.anchorDown, () -> {
            if (drag != null || !drawPoints.isEmpty()) lift(-1);
            else resize(-1);
        });
    }

    /** Fires on press, then repeats while held, like typing. */
    private static void repeat(net.minecraft.client.KeyMapping key, Runnable action) {
        int id = System.identityHashCode(key);
        if (key.isUnbound() || !KeyBindings.isKeyDown(key)) {
            keyHeld.remove(id);
            return;
        }
        int held = keyHeld.merge(id, 1, Integer::sum);
        if (held == 1 || (held > 8 && held % 2 == 0)) action.run();
    }
}
