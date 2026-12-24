package io.github.watdafawx.shapewright.drones.block.entity;

import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.util.AECableType;
import com.mojang.serialization.Codec;
import io.github.watdafawx.shapewright.drones.Drones;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.drones.BlueprintParser;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.schematic.BlueprintStore;
import io.github.watdafawx.shapewright.drones.ae2.MaterialCost;
import io.github.watdafawx.shapewright.drones.ae2.StationLogistics;
import io.github.watdafawx.shapewright.drones.ae2.StationNodeListener;
import io.github.watdafawx.shapewright.drones.ae2.StationStatus;
import io.github.watdafawx.shapewright.drones.block.DroneStationBlock;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.drones.construction.DropCapture;
import io.github.watdafawx.shapewright.drones.construction.EdgeBlend;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import io.github.watdafawx.shapewright.drones.construction.StationChunkLoader;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.api.event.DroneStationEvent;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.upgrades.UpgradeInventories;
import io.github.watdafawx.shapewright.drones.construction.AccelCards;
import io.github.watdafawx.shapewright.drones.construction.ServerLoad;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import java.util.HashMap;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlockEntities;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.drones.network.DroneLaunchPacket;
import io.github.watdafawx.shapewright.drones.network.BlueprintDownloads;
import io.github.watdafawx.shapewright.drones.network.BlueprintTransfers;
import io.github.watdafawx.shapewright.drones.network.MaterialsPacket;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.drones.security.StationAccess;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.network.PacketDistributor;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The heart of the mod: one per Drone Station, on both sides.
 *
 * <p><b>Server.</b> Holds the schematic (the raw .litematic bytes, plus a parsed copy made on a background thread and
 * dropped again when the station sits idle), its placement (offset and rotation), the owner and access mode, the AE2
 * grid node, and the build. A build moves through {@link BuildPhase}: SURVEY reads the area a slice per tick to
 * find what to clear and place and what it will cost; CLEAR and BUILD launch drones; PHYSICS gives the placed blocks
 * their neighbour updates at a capped rate. Drones are not entities: each launch is an {@code ActiveDelivery} that
 * lands at a precomputed game tick, and clients get one {@link DroneLaunchPacket} and animate the flight from game
 * time. Every block a drone places or breaks is done as a fake player with the builder's UUID, so claim mods apply.
 *
 * <p>Materials, power and auto-crafting go through {@link StationLogistics}; limits and permission checks through
 * {@link DroneSecurity}; all tuning values come from {@link StationConfig}. Other mods and KubeJS scripts hear about
 * builds through {@link DroneStationEvent} (NeoForge event bus), and can cancel starts and single blocks.
 *
 * <p><b>Saving.</b> A build that is running when the chunk saves comes back paused; resuming re-surveys the area, so it
 * carries on where it stopped. Materials in flight are saved and handed back after loading. The client sync tag never
 * contains the schematic (it could overflow a chunk packet); the file is sent separately by
 * {@link BlueprintTransfers}.
 *
 * <p><b>Client.</b> Keeps the drones in flight for the renderer, the hologram ({@link Hologram}) and the time-left
 * estimate.
 */
public class DroneStationBlockEntity extends BlockEntity implements IUpgradeableObject, IInWorldGridNodeHost {


    // Drone tuning (launch interval, drones per launch, speed, sync radius, per-tick work budgets) is in the
    // server config, see StationConfig. The client's cap on drawn drones is in ClientConfig.

    /** Placement flags during the build: tell clients, but skip neighbour updates (the physics phase does those). */
    private static final int BUILD_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** After a reload, how long to wait for the ME network to boot before dropping in-flight cargo as items. */
    private static final int REFUND_GRACE_TICKS = 100;
    /** Status changes are synced to clients at most this often. */
    private static final int STATUS_SYNC_INTERVAL = 10;
    /** Most blocks of a skipped material dropped from the queue per launch, so a huge skip can't stall a tick. */
    private static final int MAX_SKIPS_PER_LAUNCH = 256;
    /** Materials list sent to a GUI is recomputed at most this often. */
    private static final int MATERIALS_CACHE_TICKS = 10;
    /**
     * "Hasn't happened yet" marker for game-time fields. Never use Long.MIN_VALUE for this:
     * {@code now - Long.MIN_VALUE} overflows to a negative number and every cooldown check passes/fails forever.
     */
    private static final long NEVER = -1;

    // --- NBT keys ---
    private static final String TAG_BLUEPRINT = "Blueprint"; // the whole file, in saves from before the schematic store
    private static final String TAG_BLUEPRINT_REF = "BlueprintRef";
    private static final String TAG_BLUEPRINT_SIZE = "BlueprintSize";
    private static final String TAG_OFF_X = "OffsetX", TAG_OFF_Y = "OffsetY", TAG_OFF_Z = "OffsetZ";
    private static final String TAG_ROTATION = "Rotation";
    private static final String TAG_BUILDING = "Building";
    private static final String TAG_PREVIEWING = "Previewing";
    private static final String TAG_BLUEPRINT_NAME = "BlueprintName";
    private static final String TAG_BUILD_TOTAL = "BuildTotal";
    private static final String TAG_BUILD_LAUNCHED = "BuildLaunched";
    private static final String TAG_STATION_OWNER = "StationOwner";
    private static final String TAG_STATION_OWNER_NAME = "StationOwnerName";
    private static final String TAG_ACCESS = "Access";
    private static final String TAG_STATUS = "Status";
    private static final String TAG_STATUS_KEY = "StatusKey";
    private static final String TAG_STATUS_AMOUNT = "StatusAmount";
    private static final String TAG_CREATIVE = "CreativeBuild";
    private static final String TAG_PAUSED = "Paused";
    private static final String TAG_PAUSE_REASON = "PauseReason";
    private static final String TAG_PHASE = "Phase";
    private static final String TAG_SURVEY = "Survey";
    // Server-only (disk)
    private static final String TAG_BUILDER = "Builder";
    private static final String TAG_BUILDER_NAME = "BuilderName";
    private static final String TAG_RESUME = "ResumeBuild";
    private static final String TAG_CLEAR_AREA = "ClearArea"; // pre-ObstacleMode saves
    private static final String TAG_OBSTACLES = "Obstacles";
    private static final String TAG_DRAIN_FLUIDS = "DrainFluids";
    private static final String TAG_MOVE_MOBS = "MoveMobs";
    private static final String TAG_LOAD = "ServerLoad";
    private static final String TAG_CARDS = "Upgrades";
    /** Most drones of one tick that players see fly; the rest of a fast station's work goes unseen. */
    private static final int VISUAL_DRONES_PER_TICK = 8;
    /** Blocks whose drops a station with cards works out once and reuses (see {@link #clearingDrops}). */
    private static final TagKey<Block> PLAIN_TERRAIN =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("shapewright", "plain_terrain"));
    private static final String TAG_EDGE_WIDTH = "EdgeWidth";
    private static final String TAG_REFUNDS = "PendingRefunds";
    private static final String TAG_GRID_NODE = "gridnode";
    private static final String TAG_REPLACEMENTS = "Replacements";
    /** Most unknown blocks a station remembers a stand-in for. */
    private static final int MAX_REPLACEMENTS = 256;

    // ---------------------------------------------------------------- blueprint & preview state

    /**
     * The schematic file. On the server it may be empty while a schematic is set: the file lives in the world's
     * {@link BlueprintStore} and is read back in the background when needed (see {@link #blueprintSize}).
     */
    private byte[] rawBlueprintData = new byte[0];
    /** Size in bytes of the current schematic file, 0 if none. Known even while the file itself isn't in memory. */
    private int blueprintSize = 0;
    /** Server: hex SHA-256 naming the file in the {@link BlueprintStore}, "" if none. This is what's saved, not the file. */
    private String storedHash = "";
    /** Server: the store has the file on disk (false between an upload and its background write, or for an old save). */
    private boolean storeWritten = true;
    /** Server: reading the file back from the store. */
    @Nullable private CompletableFuture<byte[]> storeLoad = null;
    /** File name of the loaded schematic (e.g. "house.litematic"), "" if none. Synced. */
    private String blueprintName = "";
    private BlockPos previewOffset = BlockPos.ZERO;
    private Rotation previewRotation = Rotation.NONE;
    @Nullable private Blueprint cachedBlueprint = null;
    /**
     * What to build instead of blocks this game doesn't have: their id to a block id. Kept when another schematic is
     * loaded, so a stand-in is only chosen once. Synced: client and server parse the schematic the same way.
     */
    private final Map<String, String> replacements = new java.util.TreeMap<>();
    /** The stored blueprint failed to parse; don't retry until new data arrives. */
    private boolean blueprintParseFailed = false;
    /** Background parse of {@code parseFutureData} (always the current raw data, or stale and ignored). */
    @Nullable private CompletableFuture<Blueprint> parseFuture = null;
    @Nullable private byte[] parseFutureData = null;
    /**
     * Server: changes with every accepted upload; identifies a schematic transfer to clients
     * (see {@link io.github.watdafawx.shapewright.drones.network.BlueprintTransfers}).
     */
    private int blueprintRevision = 0;
    private static final AtomicInteger NEXT_REVISION = new AtomicInteger();

    /** Server: an upload whose file is being checked on the background thread. */
    private record PendingUpload(UUID uploaderId, String name, byte[] data, CompletableFuture<Blueprint> parse) {}
    @Nullable private PendingUpload pendingUpload = null;

    /** Client: this station's hologram (built in the background, see {@link Hologram}). */
    @Nullable private Hologram hologram = null;
    /** SHA-256 of the raw schematic, for download caching ({@link BlueprintTransfers}). Computed when first needed. */
    @Nullable private byte[] blueprintHash = null;

    /**
     * Game time the parsed schematic was last asked for. A station nobody is looking at lets go of the parsed copy
     * (up to 16 MB for the biggest builds) and keeps only the file, reading it again when it's next needed.
     */
    private long lastBlueprintUse = NEVER;
    /** Server: how long an idle station keeps its parsed schematic. */
    private static final int SERVER_IDLE_DROP_TICKS = 20 * 60 * 5;
    /** Client: how long a station that isn't showing a hologram keeps its parsed schematic and hologram. */
    private static final int CLIENT_IDLE_DROP_TICKS = 20 * 60;

    /** Server: a build was asked for while the schematic was still being read; it starts as soon as it's ready. */
    private record PendingStart(UUID playerId, ObstacleMode mode, boolean creative, long deadline) {}
    @Nullable private PendingStart pendingStart = null;
    private static final int PENDING_START_TIMEOUT_TICKS = 20 * 30;

    // ---------------------------------------------------------------- build state (server)

    /**
     * A drone in flight. Placement/destruction happens when the game time reaches arriveTick.
     * {@code cell}/{@code companionCell} are schematic cells (companion -1 if none), for the physics pass.
     */
    private record ActiveDelivery(int cell, BlockPos targetPos, @Nullable BlockState stateToPlace,
                                  int companionCell, @Nullable BlockPos companionPos, @Nullable BlockState companionState,
                                  List<GenericStack> cargo, long arriveTick) {}

    private final List<ActiveDelivery> activeDeliveries = new ArrayList<>();
    private int buildTimer = 0;
    // Adaptive launching (see launchBudgetNanos): the game tick being counted, the build time spent in it (a time wand
    // ticks the station several times per game tick: they all share one budget), drones sent in it, and what landing
    // one block costs on average.
    private long budgetTick = NEVER;
    private long budgetUsedNanos;
    private int launchedThisTick;
    private double landNanosPerBlock = 100_000; // 0.1 ms until measured
    private ObstacleMode obstacleMode = ObstacleMode.STOP;
    /** Build option: drain water, lava, oil... from the build area (into ME), or leave fluids where they are. */
    private boolean drainFluids = true;
    /** Build option: move animals and mobs out before a block lands on them, or let them take their chances. */
    private boolean moveMobs = true;
    private ServerLoad load = ServerLoad.LOW;
    private final IUpgradeInventory cards =
            UpgradeInventories.forMachine(DroneBlocks.DRONE_STATION.get(), AccelCards.SLOTS, this::onCardsChanged);
    private final Map<BlockState, Item> plainDrops = new HashMap<>();
    /** Build option: shape the terrain this many blocks round the build into a slope (0: leave the box's sharp edges). */
    private int edgeWidth = 0;
    /** The edge work found by the survey (see {@link EdgeBlend}); null when there is none. */
    @Nullable private EdgeBlend.Plan edgePlan = null;
    /** EDGE_CUT / EDGE_FILL: next index into the plan's cuts / fills. */
    private int edgeCursor = 0;
    /** Times the area was swept for fluids that got in during clearing (capped: a spring outside could feed it forever). */
    private int sweepRounds = 0;
    private int sweepFound = 0;
    private static final int MAX_SWEEP_ROUNDS = 3;
    /** Blocks left out of the current build because the player skipped their material. */
    private int skippedBlocks = 0;
    /** Blocks left out because something was in the way ("Build around them"). */
    private int obstructedSkips = 0;
    /** Blocks left out because their spot holds an unbreakable block or part of an ME network. */
    private int protectedSkips = 0;
    /** Blocks left out because a BlockPlaced / BlockCleared event listener (another mod, a KubeJS script) cancelled them. */
    private int eventSkips = 0;
    /** Spots a claim, spawn protection or a mod (Lootr chests...) wouldn't let the drones touch; left alone. */
    private int refusedSkips = 0;
    /** Animals, mobs, armor stands and vehicles moved out of the build area because a block was about to land on them. */
    private int pushedEntities = 0;
    /** Next tick a player standing where a block goes is told the drones are waiting for them. */
    private long nextWaitNotice = 0;
    @Nullable private BlockPos firstRefused = null;
    /** OP override build: no network, power or items involved. Synced so the GUI and floating text can show it. */
    private boolean creativeBuild = false;

    /**
     * The build was interrupted (its chunk unloaded, part of the build area unloaded, the server restarted).
     * Nothing is queued while paused: resuming re-plans from the world, so blocks already placed are skipped
     * and it carries on from where it stopped. Synced. {@link #isBuilding} is false while paused.
     */
    private boolean paused = false;
    private String pauseReason = "";
    /** Materials that were in the air when the world was saved; returned to the network after loading. */
    private final List<GenericStack> pendingRefunds = new ArrayList<>();
    private long refundDeadline = Long.MIN_VALUE;

    /** The player who started the current/last build. Drones act as this player (for claim mods). */
    @Nullable private UUID builderId = null;
    private String builderName = "";
    /** Set when a refused drone stopped the build; reported to the builder once the physics pass finishes. */
    @Nullable private String haltMessage = null;
    /** Game time before which this station refuses another upload (rate limiting; scales with file size). */
    private long uploadCooldownUntil = 0;

    // ---------------------------------------------------------------- ownership (synced)

    @Nullable private UUID stationOwnerId = null;
    private String stationOwnerName = "";
    private StationAccess.Mode accessMode = StationAccess.Mode.PRIVATE;

    // ---------------------------------------------------------------- AE2

    private final StationLogistics logistics = new StationLogistics(this);
    private final IManagedGridNode mainNode = GridHelper.createManagedNode(this, StationNodeListener.INSTANCE)
        .setFlags(GridFlags.REQUIRE_CHANNEL)
        .setIdlePowerUsage(StationConfig.idlePower())
        .setInWorldNode(true)
        .setTagName(TAG_GRID_NODE)
        .addService(ICraftingRequester.class, this.logistics);
    private boolean nodeCreated = false;

    private StationStatus status = StationStatus.NO_NETWORK;
    @Nullable private AEKey statusKey = null;
    private long statusAmount = 0;
    private boolean statusDirty = false;
    private long lastStatusSync = NEVER;

    @Nullable private List<MaterialsPacket.Entry> materialsCache = null;
    private long materialsCacheTick = NEVER;
    @Nullable private KeyCounter previewBill = null;
    @Nullable private Blueprint previewBillFor = null;

    // ---------------------------------------------------------------- client-side state

    /**
     * Client-side: everything needed to animate one drone. The flight is fully deterministic from
     * game time, so it needs no further syncing after launch.
     * Outbound leg: startTick .. startTick+travelTicks. Return leg: the same duration again.
     *
     * @param cargo the block the drone carries. For construction drones it is carried on the way out;
     *              for destruction drones it is the removed block, carried on the way back.
     */
    public record ClientDrone(BlockPos target, BlockState cargo, long startTick, int travelTicks, boolean destruction) {
        public long endTick() { return this.startTick + 2L * this.travelTicks; }
    }

    private final List<ClientDrone> clientDrones = new ArrayList<>();

    /** Synced to clients: the preview wireframe is shown to every nearby player. */
    public boolean isPreviewing = false;
    /**
     * Client only: stations whose hologram the player hid for the current build, from the station screen (see
     * HologramRenderer). Kept outside the block entity because walking away unloads the chunk and the client's block
     * entity with it, which used to bring the preview back. The value names the build, so a build that ended while
     * the player was away doesn't hide the next one.
     */
    private static final java.util.Map<String, String> CLIENT_HIDDEN = new java.util.HashMap<>();

    private String clientHideKey() {
        return (this.level == null ? "" : this.level.dimension().location().toString()) + "@" + this.worldPosition.asLong();
    }

    private String clientBuildName() {
        return this.blueprintName + "|" + this.previewOffset.asLong() + "|" + this.previewRotation; // not the total: survey and sweep change it mid-build
    }

    public boolean isClientHideHologram() {
        return clientBuildName().equals(CLIENT_HIDDEN.get(clientHideKey()));
    }

    public void setClientHideHologram(boolean hide) {
        if (hide) CLIENT_HIDDEN.put(clientHideKey(), clientBuildName());
        else CLIENT_HIDDEN.remove(clientHideKey());
    }
    /** Synced to clients. */
    public boolean isBuilding = false;

    // Build progress: drones launched out of the total for this build (server-authoritative, mirrored on clients).
    private int buildTotal = 0;
    private int buildLaunched = 0;
    @Nullable private BlockState clientNextBlock = null;
    private boolean clientNextIsDestruction = false;
    private long clientBuildFinishedTick = NEVER;

    public DroneStationBlockEntity(BlockPos pos, BlockState state) {
        super(DroneBlockEntities.DRONE_STATION.get(), pos, state);
        this.mainNode.setVisualRepresentation(DroneBlocks.DRONE_STATION.get());
    }

    // ---------------------------------------------------------------- AE2 node lifecycle

    public IManagedGridNode getMainNode() {
        return this.mainNode;
    }

    @Override
    @Nullable
    public IGridNode getGridNode(Direction dir) {
        return this.mainNode.getNode();
    }

    /** Smart-cable style connection, so cables show the station's channel (the default draws a thin, power-only looking link). */
    @Override
    public AECableType getCableConnectionType(Direction dir) {
        return AECableType.SMART;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (this.level == null) return;
        if (this.level.isClientSide()) {
            BlueprintDownloads.claimPending(this);
            CLIENT_STATIONS.add(this);
        } else {
            GridHelper.onFirstTick(this, DroneStationBlockEntity::createNode);
            // Only if it has none yet: a station placed at runtime loads a tick after it exists, and a schematic set in
            // that tick was already offered under its revision. A new one here would make that offer's request drop.
            if (this.blueprintRevision == 0) this.blueprintRevision = NEXT_REVISION.incrementAndGet();
            // A paused build will want its schematic: start reading it now. Otherwise it's read when first needed.
            if (this.paused) getBlueprint();
        }
    }

    private void createNode() {
        if (this.nodeCreated || this.isRemoved() || this.level == null) return;
        this.nodeCreated = true;
        this.mainNode.setIdlePowerUsage(StationConfig.idlePower()); // the config is surely loaded by now
        this.mainNode.create(this.level, this.worldPosition);
        this.refundDeadline = this.level.getGameTime() + REFUND_GRACE_TICKS;
        updateNetworkStatus();
    }

    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
        this.mainNode.destroy();
        CLIENT_STATIONS.remove(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        this.mainNode.destroy();
        this.clientDrones.clear();
        CLIENT_STATIONS.remove(this);
    }

    /**
     * Client: every loaded station, so the hologram is drawn from a world-render event instead of the block entity
     * renderer. That renderer only runs once the station's chunk section has been on screen, so a build towering over a
     * station you never looked at would stay invisible. Weak, so a world dropped without unload events leaks nothing.
     */
    private static final java.util.Set<DroneStationBlockEntity> CLIENT_STATIONS =
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** Client, render thread: the loaded stations (see {@link #CLIENT_STATIONS}). */
    public static java.util.Collection<DroneStationBlockEntity> clientStations() {
        return CLIENT_STATIONS;
    }

    /**
     * The station block is being broken: return everything the drones were carrying.
     * Called from {@link DroneStationBlock#onRemove} (1.21.1 has no preRemoveSideEffects hook on block entities).
     */
    public void onStationBroken(BlockPos pos) {
        if (this.level instanceof ServerLevel) {
            ejectCards(null);
            if (this.isBuilding || this.paused) postFinished(DroneStationEvent.Outcome.CANCELLED, "the Drone Station was broken", this.buildTotal);
            for (ActiveDelivery delivery : this.activeDeliveries) this.logistics.refund(delivery.cargo(), pos);
            this.activeDeliveries.clear();
            this.logistics.refund(this.pendingRefunds, pos);
            this.pendingRefunds.clear();
            this.logistics.endBuild(true);
            releaseChunks();
            io.github.watdafawx.shapewright.drones.security.StationSessions.clear(this.level, pos);
        }
    }

    /** Called by AE2 when power/channel/grid changes. */
    public void onGridStateChanged() {
        if (this.level != null && !this.level.isClientSide() && !this.isBuilding) updateNetworkStatus();
    }

    private void updateNetworkStatus() {
        setStatus(this.logistics.networkStatus(), null, 0);
    }

    private void setStatus(StationStatus newStatus, @Nullable AEKey key, long amount) {
        if (newStatus == this.status && java.util.Objects.equals(key, this.statusKey) && amount == this.statusAmount) return;
        this.status = newStatus;
        this.statusKey = key;
        this.statusAmount = amount;
        this.statusDirty = true;
    }

    public StationStatus getStatus() { return this.status; }
    @Nullable public AEKey getStatusKey() { return this.statusKey; }
    public long getStatusAmount() { return this.statusAmount; }

    // ---------------------------------------------------------------- ownership

    @Nullable public UUID getStationOwnerId() { return this.stationOwnerId; }
    public String getStationOwnerName() { return this.stationOwnerName; }
    public StationAccess.Mode getAccessMode() { return this.accessMode; }

    /** Called when the block is placed, or by the first player to use a station that has no owner yet. */
    public void claimOwnership(Player player) {
        if (player instanceof FakePlayer) return; // machines never own a station
        this.stationOwnerId = player.getUUID();
        this.stationOwnerName = player.getGameProfile().getName();
        this.mainNode.setOwningPlayer(player);
        forceSync();
    }

    public void setAccessMode(StationAccess.Mode mode) {
        this.accessMode = mode;
        forceSync();
    }

    // ---------------------------------------------------------------- save / load / sync

    /** Writes {@code value} with a codec that may need registry access (AE2 keys and stacks). */
    private static <T> void storeCodec(CompoundTag tag, String key, Codec<T> codec, T value, HolderLookup.Provider registries) {
        codec.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), value).result().ifPresent(t -> tag.put(key, t));
    }

    private static <T> java.util.Optional<T> readCodec(CompoundTag tag, String key, Codec<T> codec, HolderLookup.Provider registries) {
        Tag raw = tag.get(key);
        if (raw == null) return java.util.Optional.empty();
        return codec.parse(registries.createSerializationContext(NbtOps.INSTANCE), raw).result();
    }

    @Override
    protected void saveAdditional(CompoundTag output, HolderLookup.Provider registries) {
        super.saveAdditional(output, registries);
        writeSharedData(output);

        // Server-only below: never part of the client sync tag.
        this.mainNode.saveToNBT(output);
        this.logistics.save(output, registries);
        if (this.builderId != null) {
            output.putUUID(TAG_BUILDER, this.builderId);
            output.putString(TAG_BUILDER_NAME, this.builderName);
        }
        output.putInt(TAG_OBSTACLES, this.obstacleMode.ordinal());
        output.putBoolean(TAG_DRAIN_FLUIDS, this.drainFluids);
        output.putBoolean(TAG_MOVE_MOBS, this.moveMobs);
        output.putInt(TAG_LOAD, this.load.ordinal());
        this.cards.writeToNBT(output, TAG_CARDS, registries);
        output.putInt(TAG_EDGE_WIDTH, this.edgeWidth);
        // A build that's running when the chunk saves comes back paused: the player resumes it from where it stopped.
        // (A halted build is only finishing its physics pass, so it isn't resumable.)
        boolean pausedOnDisk = this.paused || (this.isBuilding && this.haltMessage == null);
        if (pausedOnDisk) {
            output.putBoolean(TAG_PAUSED, true);
            output.putString(TAG_PAUSE_REASON, this.paused ? this.pauseReason : REASON_UNLOADED);
            output.putInt(TAG_BUILD_TOTAL, this.buildTotal);
            output.putInt(TAG_BUILD_LAUNCHED, Math.max(0, this.buildLaunched - this.activeDeliveries.size()));
        }
        // Anything in the air right now would be lost by an unload: save it to hand back after loading.
        List<GenericStack> refunds = new ArrayList<>(this.pendingRefunds);
        for (ActiveDelivery delivery : this.activeDeliveries) refunds.addAll(delivery.cargo());
        if (!refunds.isEmpty()) storeCodec(output, TAG_REFUNDS, GenericStack.FAULT_TOLERANT_LIST_CODEC, refunds, registries);
    }

    /**
     * Creative pick-block with data (Ctrl + middle-click) copies the saved data onto the item. Strip everything
     * station-specific: a schematic of up to 2 MB inside an item would overflow item packets (disconnecting whoever
     * gets sent it), and copying refunds, crafting jobs or a paused build would duplicate them.
     */
    @Override
    @SuppressWarnings("deprecation")
    public void removeComponentsFromTag(CompoundTag output) {
        super.removeComponentsFromTag(output);
        for (String key : new String[]{TAG_BLUEPRINT, TAG_BLUEPRINT_REF, TAG_BLUEPRINT_SIZE, TAG_BLUEPRINT_NAME, TAG_OFF_X, TAG_OFF_Y, TAG_OFF_Z, TAG_ROTATION, TAG_PREVIEWING,
                TAG_PAUSED, TAG_PAUSE_REASON, TAG_BUILD_TOTAL, TAG_BUILD_LAUNCHED, TAG_CREATIVE, TAG_STATION_OWNER, TAG_STATION_OWNER_NAME,
                TAG_ACCESS, TAG_BUILDER, TAG_BUILDER_NAME, TAG_RESUME, TAG_CLEAR_AREA, TAG_OBSTACLES, TAG_REFUNDS, TAG_GRID_NODE,
                TAG_REPLACEMENTS, TAG_CARDS,
                "CraftingJobs", "SkippedMaterials"}) {
            output.remove(key);
        }
    }

    /** Fields that go both to disk and to clients. */
    private void writeSharedData(CompoundTag output) {
        output.putInt(TAG_OFF_X, this.previewOffset.getX());
        output.putInt(TAG_OFF_Y, this.previewOffset.getY());
        output.putInt(TAG_OFF_Z, this.previewOffset.getZ());
        output.putString(TAG_ROTATION, this.previewRotation.name());
        output.putBoolean(TAG_PREVIEWING, this.isPreviewing);
        output.putString(TAG_BLUEPRINT_NAME, this.blueprintName);
        output.put(TAG_REPLACEMENTS, replacementsTag());
        output.putInt(TAG_ACCESS, this.accessMode.ordinal());
        output.putBoolean(TAG_CREATIVE, this.creativeBuild);
        if (this.stationOwnerId != null) {
            output.putUUID(TAG_STATION_OWNER, this.stationOwnerId);
            output.putString(TAG_STATION_OWNER_NAME, this.stationOwnerName);
        }
        if (this.blueprintSize > 0 && !this.storedHash.isEmpty()) {
            // Only the fingerprint goes into the chunk; the file itself is in the world's schematic store.
            if (!this.storeWritten && this.rawBlueprintData.length > 0) {
                BlueprintStore.saveNow(this.storedHash, this.rawBlueprintData);
                this.storeWritten = true;
            }
            output.putString(TAG_BLUEPRINT_REF, this.storedHash);
            output.putInt(TAG_BLUEPRINT_SIZE, this.blueprintSize);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag input, HolderLookup.Provider registries) {
        super.loadAdditional(input, registries);
        // Every field is optional so partial update packets never wipe data they don't carry.
        if (input.contains(TAG_BLUEPRINT_REF, Tag.TAG_STRING)) {
            String hash = input.getString(TAG_BLUEPRINT_REF);
            if (BlueprintStore.isValidHash(hash)) {
                setRawBlueprintData(new byte[0]);
                this.storedHash = hash;
                this.blueprintSize = Math.max(0, input.getInt(TAG_BLUEPRINT_SIZE));
                this.storeWritten = true;
            }
        } else if (input.contains(TAG_BLUEPRINT, Tag.TAG_BYTE_ARRAY)) {
            // A save from before the schematic store: the file is in the chunk. It moves to the store on the next save.
            byte[] data = input.getByteArray(TAG_BLUEPRINT);
            setRawBlueprintData(data);
            if (data.length > 0) {
                this.storedHash = BlueprintStore.hex(BlueprintDownloads.sha256(data));
                this.storeWritten = false;
            }
        }
        if (input.contains(TAG_OFF_X)) {
            this.previewOffset = clampedOffset(
                new BlockPos(input.getInt(TAG_OFF_X), input.getInt(TAG_OFF_Y), input.getInt(TAG_OFF_Z)), this.previewRotation, this.cachedBlueprint);
        }
        if (input.contains(TAG_ROTATION)) {
            try { this.previewRotation = Rotation.valueOf(input.getString(TAG_ROTATION)); } catch (IllegalArgumentException ignored) {}
        }
        if (input.hasUUID(TAG_STATION_OWNER)) this.stationOwnerId = input.getUUID(TAG_STATION_OWNER);
        if (input.contains(TAG_STATION_OWNER_NAME)) this.stationOwnerName = input.getString(TAG_STATION_OWNER_NAME);
        if (input.contains(TAG_ACCESS)) this.accessMode = StationAccess.Mode.byOrdinal(input.getInt(TAG_ACCESS));
        if (input.contains(TAG_CREATIVE)) this.creativeBuild = input.getBoolean(TAG_CREATIVE);

        boolean wasBuilding = this.isBuilding;
        if (input.contains(TAG_BUILDING)) this.isBuilding = input.getBoolean(TAG_BUILDING);
        if (input.contains(TAG_PAUSED)) this.paused = input.getBoolean(TAG_PAUSED);
        if (input.contains(TAG_PAUSE_REASON)) this.pauseReason = input.getString(TAG_PAUSE_REASON);
        if (input.contains(TAG_PHASE)) this.phase = BuildPhase.byOrdinal(input.getInt(TAG_PHASE)); // only in client sync data
        if (input.contains(TAG_SURVEY)) this.surveyPercent = input.getInt(TAG_SURVEY);
        if (input.contains(TAG_BUILD_TOTAL)) this.buildTotal = input.getInt(TAG_BUILD_TOTAL);
        if (input.contains(TAG_BUILD_LAUNCHED)) this.buildLaunched = input.getInt(TAG_BUILD_LAUNCHED);
        if (this.level != null && this.level.isClientSide()) {
            if (this.isBuilding && !wasBuilding) { this.clientNextBlock = null; this.clientBuildFinishedTick = NEVER; resetClientEta(); }
            if (!this.isBuilding && wasBuilding) {
                // Only a real finish shows "BUILD COMPLETE"; a pause shows "PAUSED" instead.
                this.clientBuildFinishedTick = this.paused ? NEVER : this.level.getGameTime();
                resetClientEta();
            }
        }
        if (input.contains(TAG_PREVIEWING)) this.isPreviewing = input.getBoolean(TAG_PREVIEWING);
        if (input.contains(TAG_BLUEPRINT_NAME)) this.blueprintName = input.getString(TAG_BLUEPRINT_NAME);
        if (input.contains(TAG_REPLACEMENTS, Tag.TAG_COMPOUND)) {
            CompoundTag saved = input.getCompound(TAG_REPLACEMENTS);
            Map<String, String> read = new java.util.TreeMap<>();
            for (String key : saved.getAllKeys()) read.put(key, saved.getString(key));
            if (!read.equals(this.replacements)) {
                this.replacements.clear();
                this.replacements.putAll(read);
                forgetParsed();
            }
        }
        if (input.contains(TAG_STATUS)) {
            this.status = StationStatus.byOrdinal(input.getInt(TAG_STATUS));
            this.statusKey = readCodec(input, TAG_STATUS_KEY, AEKey.CODEC, registries).orElse(null);
            this.statusAmount = input.getLong(TAG_STATUS_AMOUNT);
        }

        // Server-only data (absent from client sync tags).
        this.mainNode.loadFromNBT(input);
        this.logistics.load(input, registries);
        if (input.hasUUID(TAG_BUILDER)) this.builderId = input.getUUID(TAG_BUILDER);
        if (input.contains(TAG_BUILDER_NAME)) this.builderName = input.getString(TAG_BUILDER_NAME);
        if (input.getBoolean(TAG_RESUME)) { // saved by an older version mid-build: comes back paused
            this.paused = true;
            this.pauseReason = REASON_UNLOADED;
            this.obstacleMode = input.getBoolean(TAG_CLEAR_AREA) ? ObstacleMode.CLEAR : ObstacleMode.STOP;
        }
        if (input.contains(TAG_OBSTACLES)) this.obstacleMode = ObstacleMode.byOrdinal(input.getInt(TAG_OBSTACLES));
        this.drainFluids = !input.contains(TAG_DRAIN_FLUIDS) || input.getBoolean(TAG_DRAIN_FLUIDS);
        this.moveMobs = !input.contains(TAG_MOVE_MOBS) || input.getBoolean(TAG_MOVE_MOBS);
        this.load = ServerLoad.byOrdinal(input.getInt(TAG_LOAD));
        if (input.contains(TAG_LOAD)) { // a full tag: an empty card inventory writes nothing
            for (int i = 0; i < this.cards.size(); i++) this.cards.setItemDirect(i, ItemStack.EMPTY);
            this.cards.readFromNBT(input, TAG_CARDS, registries);
        }
        this.edgeWidth = input.contains(TAG_EDGE_WIDTH) ? input.getInt(TAG_EDGE_WIDTH) : 0;
        readCodec(input, TAG_REFUNDS, GenericStack.FAULT_TOLERANT_LIST_CODEC, registries).ifPresent(list -> {
            this.pendingRefunds.clear();
            this.pendingRefunds.addAll(list);
        });
        // Earlier versions had a hidden 8-slot inventory that hoppers could fill. It's gone: anything that was
        // in it goes to the ME network (or drops) like any other refund.
        if (input.contains("Items", Tag.TAG_LIST)) {
            NonNullList<ItemStack> legacyItems = NonNullList.withSize(8, ItemStack.EMPTY);
            ContainerHelper.loadAllItems(input, legacyItems, registries);
            for (ItemStack stack : legacyItems) {
                GenericStack generic = stack.isEmpty() ? null : GenericStack.fromItemStack(stack);
                if (generic != null) this.pendingRefunds.add(generic);
            }
        }
    }

    /**
     * Small tag for clients. The schematic itself is never in here: this data goes out inside chunk packets,
     * which can't be split, so a big file would disconnect players. It's sent separately in pieces instead
     * (see {@link io.github.watdafawx.shapewright.drones.network.BlueprintTransfers}).
     */
    private CompoundTag createSyncTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt(TAG_OFF_X, this.previewOffset.getX());
        tag.putInt(TAG_OFF_Y, this.previewOffset.getY());
        tag.putInt(TAG_OFF_Z, this.previewOffset.getZ());
        tag.putString(TAG_ROTATION, this.previewRotation.name());
        tag.putBoolean(TAG_BUILDING, this.isBuilding);
        tag.putBoolean(TAG_PREVIEWING, this.isPreviewing);
        tag.putString(TAG_BLUEPRINT_NAME, this.blueprintName);
        tag.put(TAG_REPLACEMENTS, replacementsTag());
        tag.putInt(TAG_BUILD_TOTAL, this.buildTotal);
        tag.putInt(TAG_BUILD_LAUNCHED, this.buildLaunched);
        tag.putInt(TAG_ACCESS, this.accessMode.ordinal());
        tag.putBoolean(TAG_CREATIVE, this.creativeBuild);
        tag.putBoolean(TAG_PAUSED, this.paused);
        tag.putString(TAG_PAUSE_REASON, this.pauseReason);
        tag.putInt(TAG_PHASE, this.phase.ordinal());
        tag.putInt(TAG_SURVEY, this.surveyPercent);
        tag.putInt(TAG_LOAD, this.load.ordinal());
        this.cards.writeToNBT(tag, TAG_CARDS, registries);
        if (this.stationOwnerId != null) {
            tag.putUUID(TAG_STATION_OWNER, this.stationOwnerId);
            tag.putString(TAG_STATION_OWNER_NAME, this.stationOwnerName);
        }
        tag.putInt(TAG_STATUS, this.status.ordinal());
        tag.putLong(TAG_STATUS_AMOUNT, this.statusAmount);
        if (this.statusKey != null) {
            storeCodec(tag, TAG_STATUS_KEY, AEKey.CODEC, this.statusKey, registries);
        }
        return tag;
    }

    /** Sent when the chunk loads for a client. */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return createSyncTag(registries);
    }

    /** Sent on every forceSync(). */
    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this, (be, registries) -> createSyncTag(registries));
    }

    public void forceSync() {
        this.setChanged();
        if (this.level != null && !this.level.isClientSide()) {
            this.statusDirty = false;
            this.lastStatusSync = this.level.getGameTime();
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    // ---------------------------------------------------------------- stand-ins for unknown blocks

    /** Unknown block id to the id of the block built instead. */
    public Map<String, String> getReplacements() {
        return java.util.Collections.unmodifiableMap(this.replacements);
    }

    private Map<String, Block> replacementBlocks() {
        Map<String, Block> blocks = new java.util.HashMap<>();
        this.replacements.forEach((missing, id) -> {
            ResourceLocation key = ResourceLocation.tryParse(id);
            // A stand-in from a mod that has since been removed is simply not used
            if (key != null) BuiltInRegistries.BLOCK.getOptional(key).ifPresent(block -> blocks.put(missing, block));
        });
        return blocks;
    }

    private CompoundTag replacementsTag() {
        CompoundTag tag = new CompoundTag();
        this.replacements.forEach(tag::putString);
        return tag;
    }

    /**
     * Server: build {@code block} wherever the schematic wants the unknown block {@code missing}; null leaves it out
     * again.
     *
     * @return why not, or null once done
     */
    @Nullable
    public String setReplacement(String missing, @Nullable Block block) {
        if (this.level == null) return "Station not ready.";
        if (this.isBuilding) return "Can't replace blocks while building.";
        if (this.paused) return "This build is paused. Resume it or cancel it first.";
        if (this.pendingUpload != null || this.pendingStart != null) return "The station is busy - try again in a moment.";
        if (block == null) {
            if (missing.isEmpty()) {
                if (this.replacements.isEmpty()) return null;
                this.replacements.clear();
            } else if (this.replacements.remove(missing) == null) return null;
        } else {
            Blueprint blueprint = getBlueprint();
            if (blueprint == null) return "Still reading the schematic - try again in a moment.";
            Integer cells = blueprint.missing().get(missing);
            boolean known = false;
            if (cells == null) {
                for (BlockState s : blueprint.palette()) {
                    if (BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString().equals(missing)) {
                        known = true;
                        break;
                    }
                }
                if (!known && !this.replacements.containsKey(missing)) {
                    return "The loaded schematic has no block called " + missing + ".";
                }
            }
            if (!this.replacements.containsKey(missing)) {
                if (this.replacements.size() >= MAX_REPLACEMENTS) return "Too many replaced blocks on this station.";
                if (cells != null && (long) blueprint.blockCount() + cells > StationConfig.maxSchematicBlocks()) {
                    return "That would put the schematic over the server's block limit.";
                }
            }
            String target = BuiltInRegistries.BLOCK.getKey(block).toString();
            if (target.equals(missing)) this.replacements.remove(missing);
            else this.replacements.put(missing, target);
        }
        forgetParsed();
        forceSync();
        return null;
    }

    /**
     * Starts AE2 autocrafting on the station's ME network for one material ({@code key != null})
     * or every craftable missing material ({@code key == null}).
     */
    public void requestManualCraft(ServerPlayer player, @Nullable AEKey key, long amount) {
        if (!(this.level instanceof ServerLevel serverLevel)) return;
        IGrid grid = this.mainNode.isActive() ? this.mainNode.getGrid() : null;
        if (grid == null) {
            player.sendSystemMessage(Component.literal("Drone Station is not connected to an active ME network.").withStyle(ChatFormatting.RED));
            return;
        }
        var crafting = grid.getCraftingService();
        List<Map.Entry<AEKey, Long>> orders = new ArrayList<>();
        if (key != null) {
            if (amount > 0 && crafting.isCraftable(key)) orders.add(Map.entry(key, amount));
        } else {
            for (MaterialsPacket.Entry e : getMaterialsSnapshot()) {
                long short_ = e.remaining() - e.stored();
                if (short_ > 0 && e.craftable() && !e.crafting()) orders.add(Map.entry(e.key(), short_));
            }
        }
        if (orders.isEmpty()) {
            player.sendSystemMessage(Component.literal("Nothing craftable is missing.").withStyle(ChatFormatting.YELLOW));
            return;
        }
        var source = appeng.api.networking.security.IActionSource.ofPlayer(player);
        var sim = new appeng.api.networking.crafting.ICraftingSimulationRequester() {
            @Override public appeng.api.networking.security.IActionSource getActionSource() { return source; }
            @Override public appeng.api.networking.IGridNode getGridNode() { return DroneStationBlockEntity.this.mainNode.getNode(); }
        };
        var server = serverLevel.getServer();
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            int started = 0, noCpu = 0, missing = 0, failed = 0;
            for (var order : orders) {
                try {
                    var plan = crafting.beginCraftingCalculation(serverLevel, sim, order.getKey(), order.getValue(),
                        appeng.api.networking.crafting.CalculationStrategy.REPORT_MISSING_ITEMS).get(10, java.util.concurrent.TimeUnit.SECONDS);
                    if (plan == null) { failed++; continue; }
                    if (plan.simulation()) { missing++; continue; }
                    var fut = new java.util.concurrent.CompletableFuture<appeng.api.networking.crafting.ICraftingSubmitResult>();
                    server.execute(() -> {
                        IGrid live = this.mainNode.isActive() ? this.mainNode.getGrid() : null;
                        fut.complete(live == null ? null : live.getCraftingService().submitJob(plan, null, null, false, source));
                    });
                    var res = fut.get(5, java.util.concurrent.TimeUnit.SECONDS);
                    if (res != null && res.successful()) started++;
                    else if (res != null && res.errorCode() != null && res.errorCode().name().contains("CPU")) noCpu++;
                    else failed++;
                } catch (Exception e) {
                    failed++;
                }
            }
            int s = started, c = noCpu, m = missing, f = failed;
            server.execute(() -> {
                if (s > 0) player.sendSystemMessage(Component.literal("Started " + s + " AE2 crafting job(s).").withStyle(ChatFormatting.GREEN));
                if (c > 0) player.sendSystemMessage(Component.literal(c + " job(s) skipped: no free or large enough crafting CPU.").withStyle(ChatFormatting.YELLOW));
                if (m > 0) player.sendSystemMessage(Component.literal(m + " job(s) skipped: missing ingredients.").withStyle(ChatFormatting.YELLOW));
                if (f > 0 && s == 0 && c == 0 && m == 0) player.sendSystemMessage(Component.literal("Could not start crafting.").withStyle(ChatFormatting.RED));
                this.materialsCache = null;
                PacketDistributor.sendToPlayer(player, new MaterialsPacket(this.worldPosition, getMaterialsSnapshot()));
            });
        });
    }

    /** Drops everything read from the schematic, to be read again (the stand-ins changed). */
    private void forgetParsed() {
        this.cachedBlueprint = null;
        this.parseFuture = null;
        this.parseFutureData = null;
        this.blueprintParseFailed = false;
        this.previewBill = null;
        this.previewBillFor = null;
        this.materialsCache = null;
        this.hologram = null;
    }

    // ---------------------------------------------------------------- preview

    /** Server: show/hide the shared preview for everyone. Ignored while building or with no blueprint. */
    public void setPreviewing(boolean previewing) {
        if (previewing && (this.isBuilding || this.paused || !hasBlueprint())) return;
        if (this.isPreviewing == previewing) return;
        this.isPreviewing = previewing;
        forceSync();
    }

    /**
     * Client: the hologram to draw (while previewing, building or paused), or null if there's nothing to show yet.
     * Built on a background thread and kept within a line budget, see {@link Hologram}.
     */
    @Nullable
    public Hologram.Wireframe getWireframe() {
        if (this.level == null || !this.level.isClientSide()) return null;
        Blueprint blueprint = getBlueprint();
        if (blueprint == null) return null;
        if (this.hologram == null) this.hologram = new Hologram();
        return this.hologram.get(blueprint, this.previewOffset, this.previewRotation);
    }

    /** World-space box around the previewed build, or null if there is nothing to preview. */
    @Nullable
    public AABB getPreviewBounds() {
        Hologram.Wireframe wireframe = getWireframe();
        if (wireframe == null) return null;
        BlockPos o = this.worldPosition;
        return new AABB(
            o.getX() + wireframe.min().getX(), o.getY() + wireframe.min().getY(), o.getZ() + wireframe.min().getZ(),
            o.getX() + wireframe.max().getX() + 1, o.getY() + wireframe.max().getY() + 1, o.getZ() + wireframe.max().getZ() + 1);
    }

    // ---------------------------------------------------------------- client drones

    /** How long a delivered block takes to grow into place on clients. */
    private static final int GROW_TICKS = 8;

    /** Called on the client by {@link DroneLaunchPacket}. */
    public void addClientDrone(ClientDrone drone) {
        if (drone.cargo() == null) return;
        this.clientLastTravelTicks = drone.travelTicks();
        int cap = ClientConfig.maxVisibleDrones();
        while (this.clientDrones.size() >= cap) this.clientDrones.remove(0); // drop the oldest
        this.clientDrones.add(drone);
        if (!drone.destruction() && this.level != null) {
            // The block grows into its spot as the drone arrives, like Shapewright's build animation: half before the
            // landing tick (when the real block appears and takes over), from the client's own idea of the game time.
            long ticksToLanding = drone.startTick() + drone.travelTicks() - this.level.getGameTime();
            long start = System.nanoTime() + (ticksToLanding - GROW_TICKS / 2) * 50_000_000L;
            io.github.watdafawx.shapewright.render.BuildAnimations.schedule(drone.target(), drone.cargo(), start, GROW_TICKS * 50_000_000L);
        }
    }

    /** Called on the client by {@link DroneLaunchPacket}: progress for the floating status display. */
    public void updateClientProgress(int launched, int total, @Nullable BlockState next, boolean nextIsDestruction) {
        this.buildLaunched = launched;
        this.buildTotal = total;
        this.clientNextBlock = next;
        this.clientNextIsDestruction = nextIsDestruction;
        recordLaunchSample(launched);
    }

    // ---------------------------------------------------------------- time-left estimate (client)

    /** The launch rate is measured over this many recent ticks, so it follows slowdowns (crafting, low stock). */
    private static final int ETA_WINDOW_TICKS = 400;
    /** Don't guess until we've watched at least this long / this many launches. */
    private static final int ETA_MIN_SPAN_TICKS = 40;
    private static final int ETA_MIN_LAUNCHES = 4;
    /** The estimate is recomputed once a second and counts down smoothly in between. */
    private static final int ETA_REFRESH_TICKS = 20;
    private static final int ETA_MAX_SAMPLES = 512;

    /** (game time, drones launched so far) at each launch packet. Client only. */
    private final ArrayDeque<long[]> clientLaunchSamples = new ArrayDeque<>();
    private int clientLastTravelTicks = 0;
    private long clientEtaComputedTick = NEVER;
    private long clientEtaTicks = -1;

    private void recordLaunchSample(int launched) {
        if (this.level == null) return;
        long now = this.level.getGameTime();
        long[] last = this.clientLaunchSamples.peekLast();
        if (last != null && launched < last[1]) resetClientEta(); // a new build started
        this.clientLaunchSamples.addLast(new long[]{now, launched});
        while (this.clientLaunchSamples.size() > ETA_MAX_SAMPLES) this.clientLaunchSamples.pollFirst();
    }

    private void resetClientEta() {
        this.clientLaunchSamples.clear();
        this.clientEtaComputedTick = NEVER;
        this.clientEtaTicks = -1;
    }

    /**
     * Client: estimated ticks until the build is done, or -1 while there isn't enough to go on.
     * Based on how fast drones actually launched recently, plus one flight for the last drone to arrive.
     */
    public long getClientEtaTicks() {
        if (this.level == null || !this.isBuilding) return -1;
        long now = this.level.getGameTime();
        if (this.clientEtaComputedTick != NEVER && now - this.clientEtaComputedTick < ETA_REFRESH_TICKS) {
            return this.clientEtaTicks < 0 ? -1 : Math.max(0, this.clientEtaTicks - (now - this.clientEtaComputedTick));
        }
        this.clientEtaComputedTick = now;
        this.clientEtaTicks = computeClientEta(now);
        return this.clientEtaTicks;
    }

    private long computeClientEta(long now) {
        while (!this.clientLaunchSamples.isEmpty() && now - this.clientLaunchSamples.peekFirst()[0] > ETA_WINDOW_TICKS) {
            this.clientLaunchSamples.pollFirst();
        }
        long[] oldest = this.clientLaunchSamples.peekFirst();
        if (oldest == null) return -1;
        // Measured up to *now*, not the last launch: while the station is stalled the rate drops and the estimate grows.
        long span = now - oldest[0];
        long launchedSince = this.buildLaunched - oldest[1];
        if (span < ETA_MIN_SPAN_TICKS || launchedSince < ETA_MIN_LAUNCHES) return -1;
        long remaining = (long) this.buildTotal - this.buildLaunched;
        if (remaining <= 0) return -1;
        double ticksPerLaunch = (double) span / launchedSince;
        return (long) Math.ceil(remaining * ticksPerLaunch) + this.clientLastTravelTicks;
    }

    public int getBuildLaunched() { return this.buildLaunched; }
    public int getBuildTotal() { return this.buildTotal; }
    @Nullable public BlockState getClientNextBlock() { return this.clientNextBlock; }
    public boolean isClientNextDestruction() { return this.clientNextIsDestruction; }
    /** Client: did a build finish within the last {@code ticks} ticks? (Drives the "BUILD COMPLETE" display.) */
    public boolean clientBuildFinishedWithin(long ticks) {
        return this.clientBuildFinishedTick != NEVER && this.level != null
            && this.level.getGameTime() - this.clientBuildFinishedTick < ticks;
    }

    /** Live list used by the renderer (which also prunes finished drones). Client only. */
    public List<ClientDrone> getClientDrones() {
        return this.clientDrones;
    }

    // ---------------------------------------------------------------- blueprint / placement

    /**
     * Squared distance from {@code p} to the nearest edge of the box holding this station and its schematic (the
     * station alone with none). The wand's range: a big schematic is worked on far from its station.
     */
    public double distanceToSchematicSqr(Vec3 p) {
        Blueprint bp = getBlueprint();
        if (bp == null) return p.distanceToSqr(Vec3.atCenterOf(this.worldPosition));
        BlockPos origin = this.worldPosition.offset(this.previewOffset);
        BlockPos dims = bp.dimensions();
        boolean swap = this.previewRotation == Rotation.CLOCKWISE_90 || this.previewRotation == Rotation.COUNTERCLOCKWISE_90;
        int sx = swap ? dims.getZ() : dims.getX();
        int sz = swap ? dims.getX() : dims.getZ();
        double dx = gap(p.x, Math.min(origin.getX(), this.worldPosition.getX()), Math.max(origin.getX() + sx, this.worldPosition.getX() + 1));
        double dy = gap(p.y, Math.min(origin.getY(), this.worldPosition.getY()), Math.max(origin.getY() + dims.getY(), this.worldPosition.getY() + 1));
        double dz = gap(p.z, Math.min(origin.getZ(), this.worldPosition.getZ()), Math.max(origin.getZ() + sz, this.worldPosition.getZ() + 1));
        return dx * dx + dy * dy + dz * dz;
    }

    private static double gap(double at, double min, double max) {
        return Math.max(0, Math.max(min - at, at - max));
    }

    public BlockPos getPreviewOffset() { return this.previewOffset; }
    public Rotation getPreviewRotation() { return this.previewRotation; }

    /** Server: move the blueprint. Clamped to a fixed range around the station; ignored mid-build. */
    public boolean setPreviewOffset(BlockPos offset) {
        if (this.isBuilding || this.paused) return false;
        this.previewOffset = clampedOffset(offset, this.previewRotation);
        forceSync();
        return true;
    }

    /** Server: rotate the blueprint. Ignored mid-build. */
    public boolean setPreviewRotation(Rotation rot) {
        if (this.isBuilding || this.paused) return false;
        this.previewRotation = rot;
        this.previewOffset = clampedOffset(this.previewOffset, rot); // a long schematic turned may reach further
        forceSync();
        return true;
    }

    /**
     * Client: show the schematic where the wand just put it, before the server confirms (it sends its own values back,
     * clamped the same way, or puts it back when it refused).
     */
    public void clientPredictPlacement(BlockPos offset, Rotation rot) {
        if (this.level == null || !this.level.isClientSide() || this.isBuilding || this.paused) return;
        this.previewOffset = clampedOffset(offset, rot);
        this.previewRotation = rot;
    }

    /** The server's range limit, measured to the schematic's nearest edge (both sides run it, from synced config). */
    private BlockPos clampedOffset(BlockPos offset, Rotation rot) {
        return clampedOffset(offset, rot, getBlueprint());
    }

    /** Loading passes only what is already parsed: no parsing a huge file while a chunk loads. */
    private static BlockPos clampedOffset(BlockPos offset, Rotation rot, @Nullable Blueprint blueprint) {
        return DroneSecurity.clampOffset(offset, blueprint == null ? null : blueprint.dimensions(), rot);
    }

    public String getBlueprintName() { return this.blueprintName; }

    /**
     * Server: a player finished uploading a schematic. Quick checks happen here; the file itself is checked and parsed
     * on the background thread, and {@link #finishPendingUpload} applies it on a later tick.
     *
     * @return an error message for the uploader, or null if the file was accepted for checking
     */
    @Nullable
    public String setBlueprintData(ServerPlayer uploader, String name, byte[] data) {
        if (this.level == null) return "Station not ready.";
        if (this.isBuilding) return "Can't change the schematic while building.";
        if (this.paused) return "This build is paused. Resume it or cancel it first.";
        if (this.pendingUpload != null) return "Still reading the last schematic - try again in a moment.";
        if (this.pendingStart != null) return "A build is about to start.";
        long now = this.level.getGameTime();
        if (now < this.uploadCooldownUntil) {
            return String.format("Too fast - try again in %.1f s.", (this.uploadCooldownUntil - now) / 20.0);
        }
        if (data.length == 0 || data.length > StationConfig.maxSchematicBytes()) {
            return "Schematic file is too large (max " + DroneSecurity.formatSize(StationConfig.maxSchematicBytes()) + ").";
        }
        // Every attempt counts toward the cooldown (bigger files wait longer: each accepted one goes to every player nearby).
        this.uploadCooldownUntil = now + Math.max(StationConfig.uploadCooldownTicks(), data.length / DroneSecurity.UPLOAD_COOLDOWN_BYTES_PER_TICK);
        this.pendingUpload = new PendingUpload(uploader.getUUID(), sanitizeName(name), data,
            BlueprintParser.parseAsync(data, replacementBlocks()));
        return null;
    }

    /**
     * Server tick: an upload finished parsing. A bad file is reported to the uploader only (and their optimistic copy
     * undone); a good one replaces the schematic and is sent to everyone who can see the station.
     */
    private void finishPendingUpload(ServerLevel level) {
        PendingUpload upload = this.pendingUpload;
        if (upload == null || !upload.parse().isDone()) return;
        this.pendingUpload = null;
        ServerPlayer uploader = level.getServer().getPlayerList().getPlayer(upload.uploaderId());

        Blueprint parsed;
        try {
            parsed = upload.parse().join();
        } catch (RuntimeException e) {
            if (uploader != null) {
                uploader.sendSystemMessage(Component.literal("Invalid schematic: " + BlueprintParser.failureMessage(e)).withStyle(ChatFormatting.RED));
                BlueprintTransfers.sendTo(uploader, this);
            }
            return;
        }
        if (this.isBuilding || this.paused) { // a build started while the file was being read
            if (uploader != null) {
                uploader.sendSystemMessage(Component.literal("Can't change the schematic while building.").withStyle(ChatFormatting.RED));
                BlueprintTransfers.sendTo(uploader, this);
            }
            return;
        }

        replaceBlueprint(upload.name(), upload.data());
        this.cachedBlueprint = parsed;
        this.lastBlueprintUse = level.getGameTime();
        if (uploader != null) reportLoaded(uploader, parsed);
    }

    /**
     * Server: swaps in a new schematic file and tells every client that can see the station. The new revision is what
     * makes clients ask for the file again: an offer with the revision they already have is ignored.
     */
    public void replaceBlueprint(String name, byte[] data) {
        setBlueprintDataLocal(name, data);
        this.blueprintRevision = NEXT_REVISION.incrementAndGet();
        this.materialsCache = null;
        forceSync();                             // name, offset, rotation
        BlueprintTransfers.sendToTracking(this); // the file itself, in pieces
    }

    /** Tells the uploader what was read, and anything that was left out because this game doesn't have it. */
    private static void reportLoaded(ServerPlayer player, Blueprint blueprint) {
        player.sendSystemMessage(Component.literal(String.format("Loaded %s schematic: %d x %d x %d, %,d blocks.",
            blueprint.format().displayName(), blueprint.sizeX(), blueprint.sizeY(), blueprint.sizeZ(), blueprint.blockCount()))
            .withStyle(ChatFormatting.GRAY));
        if (blueprint.unknownCount() > 0) {
            player.sendSystemMessage(Component.literal(String.format(
                "%,d block(s) this game doesn't have will be left out (pick replacements in the Materials tab): %s",
                blueprint.unknownCount(), String.join(", ", blueprint.unknownBlocks()))).withStyle(ChatFormatting.YELLOW));
        }
    }

    /**
     * Server: the raw schematic file ({@code length == 0} if none, or if it's only in the store right now; see
     * {@link #rawDataAsync()}).
     */
    public byte[] getRawBlueprintData() { return this.rawBlueprintData; }

    /** Size of the schematic file in bytes, 0 if there is none. Doesn't need the file in memory. */
    public int getBlueprintSize() { return this.blueprintSize; }

    /**
     * Server: the schematic file, read back from the world's store in the background if it isn't in memory.
     * Completes on the store's thread; callers hop back to the server thread themselves.
     */
    public CompletableFuture<byte[]> rawDataAsync() {
        if (this.rawBlueprintData.length > 0 || this.blueprintSize == 0 || this.storedHash.isEmpty()) {
            return CompletableFuture.completedFuture(this.rawBlueprintData);
        }
        if (this.storeLoad == null) this.storeLoad = BlueprintStore.loadAsync(this.storedHash);
        return this.storeLoad;
    }

    /** Server: identifies the current schematic for transfers to clients. */
    public int getBlueprintRevision() { return this.blueprintRevision; }

    /** SHA-256 of the raw schematic (empty if none), so clients that already have the file skip the download. */
    public byte[] getBlueprintHash() {
        if (this.blueprintSize == 0) return new byte[0];
        if (this.blueprintHash == null) {
            if (!this.storedHash.isEmpty()) this.blueprintHash = java.util.HexFormat.of().parseHex(this.storedHash);
            else if (this.rawBlueprintData.length > 0) this.blueprintHash = BlueprintDownloads.sha256(this.rawBlueprintData);
            else return new byte[0];
        }
        return this.blueprintHash;
    }

    private static String sanitizeName(String name) {
        // Display-only name: strip control characters and path separators, keep everything else readable.
        String clean = name.replaceAll("[\\p{Cntrl}/\\\\]", "_");
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }

    /**
     * Sets the schematic and resets its placement. Called on the server when an upload is accepted, and instantly
     * on the uploader's client so the hologram doesn't wait for the round trip.
     */
    public void setBlueprintDataLocal(String name, byte[] data) {
        this.blueprintName = name;
        setRawBlueprintData(data);
        if (this.level instanceof ServerLevel serverLevel && data.length > 0) {
            // The file goes to the world's schematic store; the chunk only keeps its fingerprint.
            String hash = BlueprintStore.hex(getBlueprintHash());
            this.storedHash = hash;
            this.storeWritten = false;
            BlueprintStore.saveAsync(hash, data).thenRunAsync(() -> {
                if (hash.equals(this.storedHash)) this.storeWritten = true;
            }, serverLevel.getServer());
        }
        this.previewRotation = Rotation.NONE;
        if (this.getBlockState().hasProperty(DroneStationBlock.FACING)) {
            Direction facing = this.getBlockState().getValue(DroneStationBlock.FACING);
            this.previewOffset = new BlockPos(facing.getOpposite().getStepX() * 5, 3, facing.getOpposite().getStepZ() * 5);
        }
    }

    /**
     * Client: the server sent this station's schematic (empty = none). Placement and name come through the normal
     * sync, so they're left alone here.
     */
    public void applyServerBlueprint(byte[] data) {
        if (java.util.Arrays.equals(data, this.rawBlueprintData)) return; // e.g. our own upload coming back
        setRawBlueprintData(data);
    }

    private void setRawBlueprintData(byte[] data) {
        this.rawBlueprintData = data;
        this.blueprintSize = data.length;
        this.storedHash = "";
        this.storeWritten = true;
        this.storeLoad = null;
        this.blueprintHash = null;
        this.hologram = null;
        this.cachedBlueprint = null;
        this.blueprintParseFailed = false;
        this.parseFuture = null;
        this.parseFutureData = null;
    }

    /**
     * The parsed schematic, or null if there is none, it's invalid, or it's still being read. Reading the file back
     * from the store and parsing it both happen on background threads (started on first ask), so this never stalls
     * the server tick or a client's frame.
     */
    @Nullable
    public Blueprint getBlueprint() {
        if (this.level != null) this.lastBlueprintUse = this.level.getGameTime();
        if (this.cachedBlueprint != null) return this.cachedBlueprint;
        if (this.blueprintSize == 0 || this.blueprintParseFailed) return null;
        if (this.rawBlueprintData.length == 0) { // server: the file is in the store, not in memory
            CompletableFuture<byte[]> load = rawDataAsync();
            if (!load.isDone()) return null;
            this.storeLoad = null;
            try {
                this.rawBlueprintData = load.join();
            } catch (RuntimeException e) {
                this.blueprintParseFailed = true;
                com.mojang.logging.LogUtils.getLogger().error("Drone Station at {}: {}", this.worldPosition.toShortString(),
                    BlueprintParser.failureMessage(e));
                return null;
            }
        }
        if (this.parseFuture == null || this.parseFutureData != this.rawBlueprintData) {
            this.parseFutureData = this.rawBlueprintData;
            this.parseFuture = BlueprintParser.parseAsync(this.rawBlueprintData, replacementBlocks());
            return null;
        }
        if (!this.parseFuture.isDone()) return null;
        try {
            this.cachedBlueprint = this.parseFuture.join();
        } catch (RuntimeException e) {
            this.blueprintParseFailed = true; // remember, so a bad blob isn't re-parsed over and over
        }
        this.parseFuture = null;
        this.parseFutureData = null;
        return this.cachedBlueprint;
    }

    /** There's a schematic, but it's still being read in the background. */
    public boolean isBlueprintLoading() {
        return this.cachedBlueprint == null && this.blueprintSize > 0 && !this.blueprintParseFailed;
    }

    /** There's a (readable, as far as we know) schematic. Doesn't read it, so it's free to ask every frame. */
    public boolean hasBlueprint() {
        return this.cachedBlueprint != null || (this.blueprintSize > 0 && !this.blueprintParseFailed);
    }

    /**
     * Lets go of the parsed schematic (and the client's hologram); the file itself is kept and read again on demand.
     * On the server the file goes too once it's safely in the store. Build data goes once nothing needs it (no build
     * running, paused or finishing its physics pass).
     */
    private void dropParsedBlueprint() {
        this.cachedBlueprint = null;
        this.parseFuture = null;
        this.parseFutureData = null;
        this.previewBill = null;
        this.previewBillFor = null;
        this.materialsCache = null;
        this.hologram = null;
        boolean idleBuild = !this.isBuilding && !this.paused && this.placedCells == null;
        if (idleBuild) clearBuildData();
        if (idleBuild && this.level != null && !this.level.isClientSide() && this.storeWritten && !this.storedHash.isEmpty()
                && this.pendingUpload == null) {
            this.rawBlueprintData = new byte[0];
        }
    }

    private boolean idleFor(long now, int ticks) {
        return this.lastBlueprintUse == NEVER || now - this.lastBlueprintUse > ticks;
    }

    // ---------------------------------------------------------------- build logic (server)

    /** Shown when a build comes back from disk: it was running when its chunk unloaded or the server stopped. */
    private static final String REASON_UNLOADED = "the Drone Station was unloaded (its chunk unloaded or the server restarted)";

    /**
     * How a build moves along. SURVEY reads the area once, a slice per tick, to find what needs clearing and placing
     * (and what the materials bill is); CLEAR and BUILD send drones; PHYSICS updates the blocks that were placed.
     * Nothing is ever held per block except bits, so an 8M-block build stays cheap.
     */
    public enum BuildPhase {
        // New ones go last: the client is sent the ordinal
        NONE, SURVEY, CLEAR, BUILD, PHYSICS, EDGE_CUT, EDGE_FILL, SWEEP;

        private static final BuildPhase[] VALUES = values();

        public static BuildPhase byOrdinal(int ordinal) {
            return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : NONE;
        }
    }

    // The survey's per-tick budget (cells looked at, world lookups; air cells cost no lookup unless clearing) is in
    // the server config: building.surveyCellsPerTick / surveyLookupsPerTick.

    private BuildPhase phase = BuildPhase.NONE;
    /** Synced: survey progress 0-100, for the displays. */
    private int surveyPercent = 0;

    // Fixed for the whole build (the blueprint, offset and rotation can't change while building or paused).
    @Nullable private Blueprint buildBlueprint = null;
    @Nullable private Placement buildPlacement = null;
    /** Per palette entry: the rotated state, its cost (null = no item form), and flags. */
    @Nullable private BlockState[] buildPalette = null;
    @Nullable private List<GenericStack>[] buildCosts = null;
    @Nullable private boolean[] paletteForbidden = null;
    @Nullable private boolean[] paletteNoTarget = null;

    /** Cells the survey found need clearing / placing. Cleared top-down, built bottom-up. */
    @Nullable private BitSet toClear = null;
    @Nullable private BitSet toPlace = null;
    /** Cells the drones actually placed: these get the physics pass. Kept across a pause. */
    @Nullable private BitSet placedCells = null;
    /** SURVEY/BUILD: next cell (ascending). CLEAR: next cell (descending). */
    private int cursor = 0;
    private int physicsCursor = 0;

    // Survey results.
    private KeyCounter surveyBill = new KeyCounter();
    private final Set<AEKey> surveyOrder = new LinkedHashSet<>();
    private int surveyForbidden, surveyUnobtainable, surveyObstructed, surveyProtected;
    @Nullable private BlockPos surveyFirstObstructed = null;
    private boolean surveyResuming = false;
    private int surveyTotalBefore = 0, surveyLaunchedBefore = 0;
    private String surveyPauseReason = "";

    /** Synced: the build was interrupted and is waiting for a player to resume it. */
    public boolean isPaused() { return this.paused; }
    public String getPauseReason() { return this.pauseReason; }
    /** Synced. */
    public BuildPhase getBuildPhase() { return this.phase; }
    public int getSurveyPercent() { return this.surveyPercent; }

    /** The schematic's current placement (offset + rotation around its centre). */
    private Placement placement(Blueprint blueprint) {
        return new Placement(blueprint.dimensions(), this.previewOffset, this.previewRotation);
    }

    public ServerLoad getServerLoad() { return this.load; }

    /** May be changed at any time, also in the middle of a build. */
    public void setServerLoad(ServerLoad load) {
        this.load = load;
        setChanged();
        forceSync();
    }

    /** AE2's card slots: shift + right-click with a card puts it in. */
    @Override
    public IUpgradeInventory getUpgrades() { return this.cards; }

    /** How many times faster the installed cards make this station; 1 with none. */
    public int cardSpeed() { return AccelCards.multiplier(this.cards); }

    private void onCardsChanged() {
        setChanged();
        if (this.level != null && !this.level.isClientSide()) forceSync();
    }

    /** Takes one card slot's card out: to {@code player}, or onto the ground with none. */
    public void ejectCard(int slot, @Nullable Player player) {
        if (this.level == null || this.level.isClientSide() || slot < 0 || slot >= this.cards.size()) return;
        ItemStack card = this.cards.getStackInSlot(slot);
        if (card.isEmpty()) return;
        this.cards.setItemDirect(slot, ItemStack.EMPTY);
        if (player == null) Block.popResource(this.level, this.worldPosition, card);
        else player.getInventory().placeItemBackInInventory(card);
        onCardsChanged();
    }

    public void ejectCards(@Nullable Player player) {
        for (int i = 0; i < this.cards.size(); i++) ejectCard(i, player);
    }

    /**
     * Starts a new build, or resumes a paused one, on behalf of {@code player}. Every block the drones place or
     * break is done as a fake player carrying this player's UUID, so claim/protection mods apply exactly as if
     * they did it by hand. The build begins with a survey of the area, spread over a few ticks.
     *
     * @param mode     what to do about blocks in the way (a resumed build keeps its own)
     * @param creative OP override: build everything from nothing. No ME network, power, crafting or items
     *                 needed, and cleared blocks are deleted without drops. The caller must have checked that
     *                 the player is in creative mode or an operator. Claims and the obstacle rules still apply.
     *                 A resumed build keeps its own.
     */
    public void startBuildPhase(ObstacleMode mode, ServerPlayer player, boolean creative) {
        Blueprint blueprint = getBlueprint();
        if (blueprint == null || this.level == null || this.isBuilding) return;
        boolean resuming = this.paused;
        if (resuming) {
            mode = this.obstacleMode;
            creative = this.creativeBuild;
        }

        StationStatus network = this.logistics.networkStatus();
        if (!creative && network != StationStatus.OK) {
            player.sendSystemMessage(Component.literal(switch (network) {
                case NO_NETWORK -> "Connect the Drone Station to an ME network first.";
                case NO_POWER -> "The ME network has no power.";
                default -> "The Drone Station needs an ME channel.";
            }).withStyle(ChatFormatting.RED));
            return;
        }

        // Other mods and KubeJS scripts may refuse the build.
        if (this.level instanceof ServerLevel serverLevel) {
            var started = DroneStationEvent.post(new DroneStationEvent.BuildStarted(this, serverLevel, player, resuming, creative, mode));
            if (started.isCanceled()) {
                if (!started.getCancelMessage().isEmpty()) {
                    player.sendSystemMessage(Component.literal(started.getCancelMessage()).withStyle(ChatFormatting.RED));
                }
                return;
            }
        }

        this.builderId = player.getUUID();
        this.builderName = player.getGameProfile().getName();
        this.obstacleMode = mode;
        this.creativeBuild = creative;
        if (!resuming) this.skippedBlocks = 0;
        this.obstructedSkips = 0;
        this.protectedSkips = 0;
        this.eventSkips = 0;
        this.refusedSkips = 0;
        this.firstRefused = null;
        this.pushedEntities = 0;
        beginSurvey(blueprint, resuming);
        queueBuildChunks();

        this.isPreviewing = false;
        this.isBuilding = true;
        this.paused = false;
        this.pauseReason = "";
        setStatus(StationStatus.OK, null, 0);
        forceSync();
        if (blueprint.volume() > StationConfig.surveyCellsPerTick()) {
            player.sendSystemMessage(Component.literal("Checking the build area...").withStyle(ChatFormatting.GRAY));
        }
    }

    /**
     * Server: start (or resume) a build for {@code player}. If the schematic is still being read (an idle station lets
     * go of its parsed copy), the build starts by itself as soon as it's ready. Permission checks are the caller's.
     */
    /**
     * Server: the fluid and mob options for the next build (a paused build keeps the ones it started with, so callers
     * skip this when resuming).
     */
    public void setBuildOptions(boolean drainFluids, boolean moveMobs, int edgeWidth) {
        if (this.isBuilding || this.paused) return;
        this.drainFluids = drainFluids;
        this.moveMobs = moveMobs;
        this.edgeWidth = Math.clamp(edgeWidth, 0, StationConfig.maxEdgeWidth());
    }

    /** Edges are shaped only when the build clears its area: otherwise the ground inside stays and a slope would trench it. */
    private int effectiveEdgeWidth() {
        return this.obstacleMode == ObstacleMode.CLEAR ? Math.min(this.edgeWidth, StationConfig.maxEdgeWidth()) : 0;
    }

    public void requestBuild(ServerPlayer player, ObstacleMode mode, boolean creative) {
        if (this.level == null || this.isBuilding) return;
        if (getBlueprint() != null) {
            this.pendingStart = null;
            startBuildPhase(mode, player, creative);
            return;
        }
        if (!isBlueprintLoading()) {
            player.sendSystemMessage(Component.literal("No schematic loaded!").withStyle(ChatFormatting.RED));
            return;
        }
        this.pendingStart = new PendingStart(player.getUUID(), mode, creative, this.level.getGameTime() + PENDING_START_TIMEOUT_TICKS);
        player.sendSystemMessage(Component.literal("Reading the schematic - the build starts as soon as it's ready.").withStyle(ChatFormatting.GRAY));
    }

    private void tickPendingStart(ServerLevel level, long now) {
        PendingStart start = this.pendingStart;
        if (start == null) return;
        if (this.isBuilding) { this.pendingStart = null; return; }
        Blueprint blueprint = getBlueprint();
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(start.playerId());
        if (blueprint != null) {
            this.pendingStart = null;
            if (player != null) startBuildPhase(start.mode(), player, start.creative());
        } else if (!isBlueprintLoading() || now > start.deadline()) {
            this.pendingStart = null;
            if (player != null) {
                player.sendSystemMessage(Component.literal("Couldn't read the schematic, so the build didn't start.").withStyle(ChatFormatting.RED));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void beginSurvey(Blueprint blueprint, boolean resuming) {
        this.buildBlueprint = blueprint;
        this.buildPlacement = placement(blueprint);
        BlockState[] palette = blueprint.palette();
        this.buildPalette = new BlockState[palette.length];
        this.buildCosts = (List<GenericStack>[]) new List[palette.length];
        this.paletteForbidden = new boolean[palette.length];
        this.paletteNoTarget = new boolean[palette.length];
        for (int p = 0; p < palette.length; p++) {
            BlockState rotated = BuildGeometry.rotate(palette[p], this.previewRotation);
            this.buildPalette[p] = rotated;
            this.paletteForbidden[p] = DroneSecurity.isForbiddenInBlueprint(rotated);
            this.paletteNoTarget[p] = MaterialCost.isSkipped(rotated);
            this.buildCosts[p] = MaterialCost.of(rotated);
        }
        this.toClear = new BitSet();
        this.toPlace = new BitSet();
        if (this.placedCells == null) this.placedCells = new BitSet();
        this.activeDeliveries.clear();
        this.haltMessage = null;
        this.buildTimer = 0;

        this.surveyBill = new KeyCounter();
        this.surveyOrder.clear();
        this.surveyForbidden = 0;
        this.surveyUnobtainable = 0;
        this.surveyObstructed = 0;
        this.surveyProtected = 0;
        this.surveyFirstObstructed = null;
        this.surveyResuming = resuming;
        this.surveyTotalBefore = this.buildTotal;
        this.surveyLaunchedBefore = this.buildLaunched;
        this.surveyPauseReason = this.pauseReason;
        this.cursor = 0;
        this.surveyPercent = 0;
        this.sweepRounds = 0;
        this.phase = BuildPhase.SURVEY;
        this.materialsCache = null;
    }

    /**
     * A slice of the survey: for each cell, is there something to clear, is the right block already there, is
     * something in the way, and what will it cost. Reads at most {@code surveyLookupsPerTick} (config) blocks per tick
     * and never loads chunks: an unloaded part of the area pauses the build.
     */
    private void tickSurvey(ServerLevel level) {
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        if (blueprint == null || placement == null || this.toClear == null || this.toPlace == null) { stopBuild(); return; }
        if (!tickChunkQueue(level)) return; // still loading the build area
        long now = level.getGameTime();
        int volume = blueprint.volume();
        boolean clearing = this.obstacleMode == ObstacleMode.CLEAR;
        boolean draining = this.drainFluids;
        boolean clearingConflicts = this.obstacleMode == ObstacleMode.CLEAR_CONFLICTS; // only where a block goes
        boolean visitAll = clearing || draining; // air in the schematic may hold something to clear or drain
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int budget = StationConfig.surveyCellsPerTick(), lookups = StationConfig.surveyLookupsPerTick();
        boolean waiting = false;

        while (this.cursor < volume && budget-- > 0 && lookups > 0) {
            // Clearing visits every cell (air in the schematic may need clearing in the world); building only needs
            // the blocks, so it jumps over empty space a whole 16x16x16 section at a time.
            int cell = visitAll ? this.cursor : blueprint.nextBlock(this.cursor);
            if (cell < 0) { this.cursor = volume; break; }
            this.cursor = cell + 1;
            short p = blueprint.get(cell);
            boolean target = p >= 0 && !this.paletteNoTarget[p];
            if (!target && !visitAll) continue;
            placement.world(blueprint, cell, this.worldPosition, pos);
            if (pos.equals(this.worldPosition)) continue; // never build over (or clear) the station itself
            if (target && this.paletteForbidden[p]) {
                this.surveyForbidden++;
                target = false;
                if (!visitAll) continue;
            }
            if (!isInsideWorld(level, pos)) {
                // Can never be built. Queued anyway: when its drone's turn comes, the build stops and says why.
                if (target && !isRiderHalf(blueprint, cell, p)) this.toPlace.set(cell);
                continue;
            }
            if (!level.isLoaded(pos)) {
                if (waitForChunk(pos, now)) { this.cursor = cell; waiting = true; break; } // its chunk is on its way: look again next tick
                pauseBuild(notLoadedReason(pos));
                return;
            }
            lookups--;
            BlockState existing = level.getBlockState(pos);
            BlockState wanted = target ? this.buildPalette[p] : null;
            boolean right = BuildGeometry.matches(existing, wanted);
            if (!right && DroneSecurity.isProtectedBlock(level, pos, existing)) {
                // Bedrock, other unbreakable blocks and ME network blocks are never cleared or built over: skip the spot.
                if (target && !isRiderHalf(blueprint, cell, p)) this.surveyProtected++;
                continue;
            }
            // Fluids follow their own option (flowing ones included: with no updates they'd sit inside the finished
            // build), everything else "Blocks in the way".
            boolean fluid = existing.getBlock() instanceof LiquidBlock;
            if ((fluid ? draining : clearing || clearingConflicts && target) && !existing.isAir() && !right && !BuildGeometry.isSecondaryHalf(existing)) {
                this.toClear.set(cell); // the other half of a door/bed goes with its primary half
            }
            if (target) surveyPlacement(level, blueprint, placement, cell, p, existing, pos);
        }

        if (!waiting) this.chunkWaitStart = NEVER;
        this.surveyPercent = (int) (100L * this.cursor / Math.max(1, volume));
        this.statusDirty = true; // progress rides on the throttled status sync
        if (this.cursor >= volume) finishSurvey(level);
    }

    private void surveyPlacement(ServerLevel level, Blueprint blueprint, Placement placement, int cell, short p, BlockState existing, BlockPos pos) {
        BlockState local = blueprint.palette()[p];
        int partner = BuildGeometry.matchingPartner(blueprint, cell, local);
        if (partner >= 0 && BuildGeometry.isSecondaryHalf(local)) return; // placed together with its primary half
        BlockState wanted = this.buildPalette[p];

        BlockState partnerWanted = null, partnerExisting = null;
        BlockPos partnerPos = null;
        if (partner >= 0) {
            partnerWanted = this.buildPalette[blueprint.get(partner)];
            partnerPos = placement.world(blueprint, partner, this.worldPosition);
            if (isInsideWorld(level, partnerPos) && level.isLoaded(partnerPos)) partnerExisting = level.getBlockState(partnerPos);
        }
        boolean partnerRight = partnerExisting != null && BuildGeometry.matches(partnerExisting, partnerWanted);
        if (BuildGeometry.matches(existing, wanted) && (partner < 0 || partnerRight)) return; // already built
        if (partnerExisting != null && !partnerRight && DroneSecurity.isProtectedBlock(level, partnerPos, partnerExisting)) {
            this.surveyProtected++; // the other half's spot is bedrock or an ME block
            return;
        }

        if (!this.obstacleMode.breaks()
                && (isObstructed(existing, wanted) || (partnerExisting != null && isObstructed(partnerExisting, partnerWanted)))) {
            if (this.surveyObstructed++ == 0) this.surveyFirstObstructed = pos.immutable();
            return; // "Don't build": the build won't start. "Build around them": left out.
        }

        List<GenericStack> cost = this.buildCosts[p];
        if (cost == null) {
            if (!this.creativeBuild) { this.surveyUnobtainable++; return; }
            cost = List.of(); // OP override: blocks with no item form are made from nothing too
        }
        this.toPlace.set(cell);
        for (GenericStack stack : cost) {
            this.surveyBill.add(stack.what(), stack.amount());
            this.surveyOrder.add(stack.what());
        }
    }

    /** The upper half of a door or the head of a bed, whose primary half is in the schematic: it rides along with that. */
    private static boolean isRiderHalf(Blueprint blueprint, int cell, short p) {
        BlockState local = blueprint.palette()[p];
        return BuildGeometry.isSecondaryHalf(local) && BuildGeometry.matchingPartner(blueprint, cell, local) >= 0;
    }

    private void finishSurvey(ServerLevel level) {
        ServerPlayer builder = this.builderId == null ? null : level.getServer().getPlayerList().getPlayer(this.builderId);
        if (builder != null && !this.surveyResuming) {
            if (this.surveyForbidden > 0) {
                builder.sendSystemMessage(Component.literal(this.surveyForbidden + " restricted block(s) in this schematic will be skipped "
                    + "(command blocks, barriers, bedrock, spawners, Drone Stations...).").withStyle(ChatFormatting.YELLOW));
            }
            if (this.surveyUnobtainable > 0) {
                builder.sendSystemMessage(Component.literal(this.surveyUnobtainable + " block(s) have no item form (fire, portals...) and will be skipped.")
                    .withStyle(ChatFormatting.YELLOW));
            }
        }
        if (this.obstacleMode == ObstacleMode.STOP && this.surveyObstructed > 0) { // blocks in the way: the build doesn't start
            String message = obstructionMessage();
            if (builder != null) builder.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.RED));
            failSurvey();
            DroneStationEvent.post(new DroneStationEvent.BuildBlocked(this, level, this.builderId, DroneStationEvent.BlockedReason.OBSTRUCTED, message));
            return;
        }
        this.obstructedSkips = this.obstacleMode == ObstacleMode.BUILD_AROUND ? this.surveyObstructed : 0;
        this.protectedSkips = this.surveyProtected;
        if (builder != null && this.protectedSkips > 0) {
            builder.sendSystemMessage(Component.literal(this.protectedSkips + " block(s) will be skipped because their spot holds an unbreakable "
                + "block (like bedrock) or part of an ME network.").withStyle(ChatFormatting.YELLOW));
        }
        if (builder != null && this.obstructedSkips > 0) {
            BlockPos first = this.surveyFirstObstructed;
            builder.sendSystemMessage(Component.literal(this.obstructedSkips + " block(s) have something in the way"
                + (first == null ? "" : " (first at " + first.toShortString() + ")") + " and will be skipped.").withStyle(ChatFormatting.YELLOW));
        }

        this.edgePlan = null;
        this.edgeCursor = 0;
        int edge = effectiveEdgeWidth();
        if (edge > 0) {
            EdgeBlend.Plan plan = EdgeBlend.plan(level, this.buildBlueprint, this.buildPlacement, this.worldPosition, edge);
            if (!plan.isEmpty()) {
                this.edgePlan = plan;
                List<GenericStack> dirt = edgeFillCost();
                if (dirt != null) {
                    for (GenericStack stack : dirt) {
                        this.surveyBill.add(stack.what(), stack.amount() * plan.fills().length);
                        this.surveyOrder.add(stack.what());
                    }
                }
            }
        }
        int total = this.toClear.cardinality() + this.toPlace.cardinality()
            + (this.edgePlan == null ? 0 : this.edgePlan.cuts().length + this.edgePlan.fills().length);
        if (total == 0) {
            if (builder != null) {
                builder.sendSystemMessage(Component.literal(this.surveyResuming ? "Nothing left to build - the paused build is already complete."
                    : "Nothing to build - everything is already in place.").withStyle(ChatFormatting.GREEN));
            }
            this.toClear = null;
            this.toPlace = null;
            this.edgePlan = null;
            this.phase = BuildPhase.NONE;
            this.isBuilding = false;
            this.paused = false;
            this.logistics.endBuild(false);
            this.creativeBuild = false;
            this.buildTotal = 0;
            this.buildLaunched = 0;
            releaseChunks();
            updateNetworkStatus();
            forceSync();
            return;
        }

        this.logistics.beginBuild(this.surveyBill, new ArrayList<>(this.surveyOrder));
        this.surveyBill = new KeyCounter();
        this.surveyOrder.clear();
        if (this.surveyResuming) { // keep the progress bar continuous: what's left now, out of the original total
            this.buildTotal = Math.max(this.surveyTotalBefore, total);
            this.buildLaunched = this.buildTotal - total;
        } else {
            this.buildTotal = total;
            this.buildLaunched = 0;
        }
        this.phase = !this.toClear.isEmpty() ? BuildPhase.CLEAR : hasEdgeCuts() ? BuildPhase.EDGE_CUT : BuildPhase.BUILD;
        this.cursor = this.phase == BuildPhase.CLEAR ? this.buildBlueprint.volume() - 1 : 0;
        this.materialsCache = null;
        forceSync();
        if (builder != null) {
            Component message;
            if (this.surveyResuming) message = Component.literal("Build resumed - carrying on from where it stopped.").withStyle(ChatFormatting.GREEN);
            else if (this.creativeBuild) message = Component.literal("OP override: drones deployed, building from nothing!").withStyle(ChatFormatting.LIGHT_PURPLE);
            else message = Component.literal("Drones deployed!").withStyle(ChatFormatting.GREEN);
            builder.sendSystemMessage(message);
        }
    }

    /** The survey said no: a fresh build ends, a resumed one goes back to being paused as it was. */
    private void failSurvey() {
        releaseChunks();
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.phase = BuildPhase.NONE;
        this.isBuilding = false;
        if (this.surveyResuming) {
            this.paused = true;
            this.pauseReason = this.surveyPauseReason;
            this.buildTotal = this.surveyTotalBefore;
            this.buildLaunched = this.surveyLaunchedBefore;
            this.logistics.pauseBuild();
        } else {
            this.logistics.endBuild(false);
            this.creativeBuild = false;
            this.buildTotal = 0;
            this.buildLaunched = 0;
        }
        updateNetworkStatus();
        forceSync();
    }

    /**
     * Something went wrong that a player has to sort out (part of the area unloaded...): stop launching, return
     * everything in flight, and wait. Blocks placed so far still get their physics check. Resuming surveys the
     * area again, so it carries on from where it stopped.
     */
    private void pauseBuild(String reason) {
        for (ActiveDelivery delivery : this.activeDeliveries) this.logistics.refund(delivery.cargo(), this.worldPosition);
        int inFlight = this.activeDeliveries.size();
        this.activeDeliveries.clear();
        boolean surveying = this.phase == BuildPhase.SURVEY;
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.phase = BuildPhase.NONE;
        this.logistics.pauseBuild();
        releaseChunks();
        if (surveying && this.surveyResuming) {
            this.buildTotal = this.surveyTotalBefore;
            this.buildLaunched = this.surveyLaunchedBefore;
        } else {
            this.buildLaunched = Math.max(0, this.buildLaunched - inFlight);
        }
        this.isBuilding = false;
        this.paused = true;
        this.pauseReason = reason;
        this.materialsCache = null;
        updateNetworkStatus();
        forceSync();
        if (this.level instanceof ServerLevel serverLevel) {
            if (this.builderId != null) {
                ServerPlayer builder = serverLevel.getServer().getPlayerList().getPlayer(this.builderId);
                if (builder != null) {
                    builder.sendSystemMessage(Component.literal("Build paused: " + reason
                        + ". Open the Drone Station and press \"Resume Build\" to carry on from where it stopped.").withStyle(ChatFormatting.GOLD));
                }
            }
            DroneStationEvent.post(new DroneStationEvent.BuildBlocked(this, serverLevel, this.builderId, DroneStationEvent.BlockedReason.PAUSED, reason));
        }
    }

    private static boolean isInsideWorld(ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos.getY()) && level.getWorldBorder().isWithinBounds(pos);
    }


    private static String notLoadedReason(BlockPos pos) {
        return "part of the build area isn't loaded (" + pos.toShortString() + ")";
    }

    /** Synced: the running build is an OP override (materials made from nothing). */
    public boolean isCreativeBuild() { return this.creativeBuild; }

    private String obstructionMessage() {
        BlockPos first = this.surveyFirstObstructed;
        return this.surveyObstructed + " block(s) are in the way" + (first == null ? "" : " (first at " + first.toShortString() + ")")
            + ". Remove them, or set \"Blocks in the way\" to Build around them or Clear conflicts.";
    }

    /** Is something solid (that isn't the target already) sitting where we want to place? */
    private static boolean isObstructed(BlockState existing, @Nullable BlockState target) {
        return !existing.isAir() && !BuildGeometry.matches(existing, target) && !existing.canBeReplaced();
    }

    /**
     * Server: stop the current build, or cancel a paused one. In-flight materials go back to the network;
     * this station's crafting jobs are cancelled.
     *
     * @return false if there was nothing to stop
     */
    public boolean stopBuild() {
        if (!this.isBuilding && !this.paused) return false;
        int total = this.buildTotal;
        for (ActiveDelivery delivery : this.activeDeliveries) this.logistics.refund(delivery.cargo(), this.worldPosition);
        this.activeDeliveries.clear();
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.placedCells = null;
        this.phase = BuildPhase.NONE;
        this.logistics.endBuild(true);
        releaseChunks();
        clearBuildData();
        this.pendingStart = null;
        this.isBuilding = false;
        this.paused = false;
        this.pauseReason = "";
        this.creativeBuild = false;
        this.buildTotal = 0;
        this.buildLaunched = 0;
        this.materialsCache = null;
        updateNetworkStatus();
        forceSync();
        postFinished(DroneStationEvent.Outcome.CANCELLED, null, total);
        return true;
    }

    /** Tells listeners (other mods, KubeJS) that this station's build ended, with the current skip counters. */
    private void postFinished(DroneStationEvent.Outcome outcome, @Nullable String message, int total) {
        if (this.level instanceof ServerLevel serverLevel) {
            DroneStationEvent.post(new DroneStationEvent.BuildFinished(this, serverLevel, this.builderId, outcome, message, total,
                this.skippedBlocks, this.obstructedSkips, this.protectedSkips, this.eventSkips + this.refusedSkips));
        }
    }

    /**
     * Server: build without {@code key}. Whatever the network still holds gets used; once it runs out,
     * blocks that need it are left out instead of the build waiting. Re-running the build later fills them in.
     *
     * @return false if not building, the build doesn't use it, or it's already skipped
     */
    public boolean skipMaterial(AEKey key) {
        if (!this.isBuilding) return false;
        if (!this.logistics.skip(key)) return false;
        if (key.equals(this.statusKey)) setStatus(StationStatus.OK, null, 0);
        this.materialsCache = null;
        setChanged();
        return true;
    }

    // ---------------------------------------------------------------- protected world actions

    @Nullable
    private FakePlayer builder(ServerLevel level) {
        return this.builderId == null ? null : DroneSecurity.builderFor(level, this.builderId, this.builderName);
    }

    private static final String REFUSED_OBSTRUCTED = "something is in the way";
    /** Not a refusal: "Build around them" says leave this spot alone and carry on. */
    private static final String SKIP_OBSTRUCTED = "#skip-obstructed";
    /** Not a refusal: the spot holds bedrock (or another unbreakable block) or an ME network block. Leave it, carry on. */
    private static final String SKIP_PROTECTED = "#skip-protected";
    /** Not a refusal: a BlockPlaced / BlockCleared listener cancelled this drone. Leave the spot, carry on. */
    private static final String SKIP_EVENT = "#skip-event";
    /**
     * Not a refusal: the break or place event was cancelled (claims, spawn protection, Lootr keeping its chests).
     * One refused spot used to stop the whole build; now it is left alone and counted.
     */
    private static final String SKIP_REFUSED = "#skip-refused";
    private static final String REFUSED_OUTSIDE = "it's outside the world (above or below the build limit, or past the world border)";

    /**
     * Places a block (and its companion half) as the builder. The place event is fired exactly like a
     * player placing by hand; if any protection mod cancels it, the change is rolled back.
     *
     * @return null on success, otherwise why it was refused
     */
    @Nullable
    private String placeAsBuilder(ServerLevel level, FakePlayer builder, ActiveDelivery delivery) {
        BlockPos pos = delivery.targetPos();
        boolean withCompanion = delivery.companionPos() != null && delivery.companionState() != null;
        if (!DroneSecurity.isInsideWorld(level, pos) || (withCompanion && !DroneSecurity.isInsideWorld(level, delivery.companionPos()))) {
            return REFUSED_OUTSIDE;
        }
        // Other mods and KubeJS scripts may leave this block out (checked first, so nothing gets cleared for it).
        if (DroneStationEvent.post(new DroneStationEvent.BlockPlaced(this, level, this.builderId, pos, delivery.stateToPlace())).isCanceled()) {
            return SKIP_EVENT;
        }
        // Something is in the way (e.g. placed while the drone was flying): clear it first (as the builder, so
        // claims still apply), leave the spot alone, or stop - depending on the obstacle mode. Never overwrite it.
        String cleared = clearObstruction(level, builder, pos, delivery.stateToPlace());
        if (cleared != null) return cleared;
        if (withCompanion) {
            cleared = clearObstruction(level, builder, delivery.companionPos(), delivery.companionState());
            if (cleared != null) return cleared;
        }
        if (!DroneSecurity.mayAttemptPlace(level, builder, pos)) return SKIP_REFUSED;
        if (withCompanion && !DroneSecurity.mayAttemptPlace(level, builder, delivery.companionPos())) return SKIP_REFUSED;

        if (this.moveMobs) {
            pushEntitiesOut(level, pos, delivery.stateToPlace());
            if (withCompanion) pushEntitiesOut(level, delivery.companionPos(), delivery.companionState());
        }

        BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos, BUILD_FLAGS);
        BlockSnapshot companionSnapshot = withCompanion ? BlockSnapshot.create(level.dimension(), level, delivery.companionPos(), BUILD_FLAGS) : null;
        try {
            level.setBlock(pos, delivery.stateToPlace(), BUILD_FLAGS);
            if (withCompanion) level.setBlock(delivery.companionPos(), delivery.companionState(), BUILD_FLAGS);

            boolean cancelled = withCompanion
                ? EventHooks.onMultiBlockPlace(builder, List.of(snapshot, companionSnapshot), Direction.UP)
                : EventHooks.onBlockPlace(builder, snapshot, Direction.UP);
            if (cancelled) {
                if (companionSnapshot != null) companionSnapshot.restore();
                snapshot.restore();
                return SKIP_REFUSED;
            }
        } catch (RuntimeException e) {
            // Another mod failed mid-placement: put things back as they were, then let the caller stop the build.
            try {
                if (companionSnapshot != null) companionSnapshot.restore();
                snapshot.restore();
            } catch (RuntimeException ignored) {
            }
            throw e;
        }

        // Apply FramedBlocks camo or AE2 cable cover stored in the schematic's BlockEntities.
        if (this.cachedBlueprint != null && delivery.cell() >= 0) {
            String cover = this.cachedBlueprint.coverAt(delivery.cell());
            if (cover != null && !cover.isEmpty()) {
                if (FramedCompat.isFramed(delivery.stateToPlace())) {
                    FramedCompat.applyCamo(level, pos, cover);
                } else if (CableCompat.isBus(delivery.stateToPlace())) {
                    net.minecraft.world.item.Item cable = CableCompat.item(cover);
                    if (cable != null) CableCompat.place(level, pos, builder, cable);
                }
            }
        }

        // Only blocks the drones actually placed get the post-build physics check.
        if (this.placedCells != null) {
            if (delivery.cell() >= 0) this.placedCells.set(delivery.cell()); // -1: edge slope, needs no physics pass
            if (withCompanion && delivery.companionCell() >= 0) this.placedCells.set(delivery.companionCell());
        }
        return null;
    }

    /** Where the block (or its companion half) collides, in the world; empty for flowers, torches, fluids... */
    private static List<AABB> solidBoxes(ServerLevel level, BlockPos pos, @Nullable BlockState state) {
        if (state == null) return List.of();
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) return List.of();
        return List.of(shape.bounds().move(pos));
    }

    @Nullable
    private static Player playerInTheWay(ServerLevel level, ActiveDelivery delivery) {
        List<AABB> boxes = new ArrayList<>(solidBoxes(level, delivery.targetPos(), delivery.stateToPlace()));
        if (delivery.companionPos() != null) boxes.addAll(solidBoxes(level, delivery.companionPos(), delivery.companionState()));
        for (AABB box : boxes) {
            for (Player player : level.getEntitiesOfClass(Player.class, box, p -> !p.isSpectator() && !(p instanceof FakePlayer))) {
                return player;
            }
        }
        return null;
    }

    /** Living things, armor stands and boats/minecarts get moved; items pop out by themselves, frames and paintings drop. */
    private static boolean pushable(net.minecraft.world.entity.Entity entity) {
        if (entity instanceof Player || entity.isPassenger() || !entity.isAlive()) return false;
        return entity instanceof net.minecraft.world.entity.LivingEntity || entity instanceof net.minecraft.world.entity.vehicle.VehicleEntity;
    }

    /**
     * A solid block is about to land where an animal, mob or vehicle stands: move it to the nearest free spot just
     * outside the build area (the side it is closest to), so it neither suffocates nor ends up walled in.
     */
    private void pushEntitiesOut(ServerLevel level, BlockPos pos, @Nullable BlockState state) {
        for (AABB box : solidBoxes(level, pos, state)) {
            for (var entity : level.getEntities((net.minecraft.world.entity.Entity) null, box, DroneStationBlockEntity::pushable)) {
                AABB area = buildArea();
                if (area == null) return;
                var to = freeSpotOutside(level, entity, area);
                entity.teleportTo(to.x, to.y, to.z); // brings its passengers along
                entity.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                if (entity instanceof net.minecraft.world.entity.Mob mob) mob.getNavigation().stop();
                this.pushedEntities++;
            }
        }
    }

    /** The whole build box in the world, or null when no build is running. */
    @Nullable
    private AABB buildArea() {
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        if (blueprint == null || placement == null) return null;
        int ex = Math.max(0, blueprint.sizeX() - 1), ez = Math.max(0, blueprint.sizeZ() - 1);
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (int[] c : new int[][]{{0, 0}, {ex, 0}, {0, ez}, {ex, ez}}) {
            int x = placement.relX(c[0], c[1]), z = placement.relZ(c[0], c[1]);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        BlockPos o = this.worldPosition;
        int y0 = placement.relY(0);
        return new AABB(o.getX() + minX, o.getY() + y0, o.getZ() + minZ,
            o.getX() + maxX + 1, o.getY() + y0 + blueprint.sizeY(), o.getZ() + maxZ + 1);
    }

    /** Just past the nearest side of {@code area}, on the first spot (looking up, then down) the entity fits with ground under it. */
    private static net.minecraft.world.phys.Vec3 freeSpotOutside(ServerLevel level, net.minecraft.world.entity.Entity entity, AABB area) {
        var at = entity.position();
        double margin = entity.getBbWidth() / 2 + 0.6;
        double west = at.x - area.minX, east = area.maxX - at.x, north = at.z - area.minZ, south = area.maxZ - at.z;
        double best = Math.min(Math.min(west, east), Math.min(north, south));
        double x = at.x, z = at.z;
        if (best == west) x = area.minX - margin;
        else if (best == east) x = area.maxX + margin;
        else if (best == north) z = area.minZ - margin;
        else z = area.maxZ + margin;
        int startY = net.minecraft.util.Mth.floor(at.y);
        for (int i = 0; i <= 64; i++) {
            for (int y : i == 0 ? new int[]{startY} : new int[]{startY + i, startY - i}) {
                if (level.isOutsideBuildHeight(y)) continue;
                var moved = entity.getBoundingBox().move(x - at.x, y - at.y, z - at.z);
                if (!level.noCollision(entity, moved) || level.containsAnyLiquid(moved) && !(entity instanceof net.minecraft.world.entity.animal.WaterAnimal)) continue;
                BlockPos below = BlockPos.containing(x, y - 0.5, z);
                if (level.getBlockState(below).getCollisionShape(level, below).isEmpty() && !level.getFluidState(below).isSource()) continue;
                return new net.minecraft.world.phys.Vec3(x, y, z);
            }
        }
        return new net.minecraft.world.phys.Vec3(x, area.maxY + 1, z); // nowhere better: on top of the build box's edge
    }

    /**
     * Makes room at {@code pos} for {@code target}.
     *
     * @return null if the spot is free (or was cleared), otherwise why the drone has to give up
     */
    @Nullable
    private String clearObstruction(ServerLevel level, FakePlayer builder, BlockPos pos, BlockState target) {
        BlockState existing = level.getBlockState(pos);
        if (!isObstructed(existing, target)) return null;
        if (DroneSecurity.isProtectedBlock(level, pos, existing)) return SKIP_PROTECTED;
        return switch (this.obstacleMode) {
            case CLEAR, CLEAR_CONFLICTS -> breakAsBuilder(level, builder, pos);
            case BUILD_AROUND -> SKIP_OBSTRUCTED;
            case STOP -> REFUSED_OBSTRUCTED + " (\"Blocks in the way\" is set to Don't build)";
        };
    }

    /**
     * Breaks a block as the builder, firing the break event claim mods use. Drops are stored in the ME network.
     *
     * @return null on success, otherwise why it was refused
     */
    @Nullable
    private String breakAsBuilder(ServerLevel level, FakePlayer builder, BlockPos pos) {
        BlockState current = level.getBlockState(pos);
        if (current.isAir()) return null; // already gone (e.g. removed together with its other half)
        if (!DroneSecurity.isInsideWorld(level, pos)) return REFUSED_OUTSIDE;
        if (DroneSecurity.isProtectedBlock(level, pos, current)) return SKIP_PROTECTED; // never break bedrock or ME blocks
        if (DroneStationEvent.post(new DroneStationEvent.BlockCleared(this, level, this.builderId, pos.immutable(), current)).isCanceled()) {
            return SKIP_EVENT; // another mod or a KubeJS script wants this block kept
        }
        if (!DroneSecurity.mayBreak(level, builder, pos, current)) return SKIP_REFUSED;
        if (current.getBlock() instanceof LiquidBlock) {
            drainIntoNetwork(level, pos, current);
            return null;
        }
        // Next to water, lava...: no neighbour updates, or the fluid pours into the cleared area (and two sources
        // make more). The block's own water (waterlogged, kelp, seagrass) goes into the network instead of staying.
        boolean quiet = this.drainFluids && touchesFluid(level, pos);
        if (this.drainFluids && current.getFluidState().isSource() && !this.creativeBuild) {
            this.logistics.storeFluid(current.getFluidState().getType());
        }
        breakIntoNetwork(level, pos, current, builder, quiet || this.drainFluids && !current.getFluidState().isEmpty());
        if (this.drainFluids && !level.getFluidState(pos).isEmpty()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), BUILD_FLAGS);
        return null;
    }

    /**
     * A drone was refused: something is wrong (a claim, an obstruction, outside the world), so stop instead of
     * hammering at it. Everything still in flight goes back to the network, the rest of the work is dropped, this
     * station's crafting jobs are cancelled, and the blocks already placed still get their physics check.
     */
    private void haltBuild(BlockPos where, String reason) {
        for (ActiveDelivery delivery : this.activeDeliveries) this.logistics.refund(delivery.cargo(), this.worldPosition);
        this.activeDeliveries.clear();
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.logistics.endBuild(true);
        this.haltMessage = "Build stopped at " + where.toShortString() + ": " + reason + ".";
        this.phase = BuildPhase.PHYSICS;
        this.physicsCursor = 0;
        setChanged();
        if (this.level instanceof ServerLevel serverLevel) {
            DroneStationEvent.post(new DroneStationEvent.BuildBlocked(this, serverLevel, this.builderId, DroneStationEvent.BlockedReason.HALTED, this.haltMessage));
        }
    }

    /**
     * Removes a block and sends what it drops into the ME network (overflow drops in the world). That's the block's
     * own drops (unless the doTileDrops / block_drops game rule is off, or it's an OP override build, which breaks like
     * creative mode) plus whatever spills out while it breaks, like a chest's contents.
     */
    /**
     * Water, lava, oil and other modded fluids: a source goes into the ME network as one bucket of fluid (lost if the
     * network can't take it, like a bucket emptied into nothing), a flowing one just goes. Removed without neighbour
     * updates, so the fluid around the build area doesn't rush straight back in while the drones work.
     */
    private void drainIntoNetwork(ServerLevel level, BlockPos pos, BlockState state) {
        var fluid = state.getFluidState();
        if (fluid.isSource() && !this.creativeBuild) this.logistics.storeFluid(fluid.getType());
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), BUILD_FLAGS);
    }

    private static boolean touchesFluid(ServerLevel level, BlockPos pos) {
        BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
        for (Direction side : Direction.values()) {
            next.setWithOffset(pos, side);
            if (level.isLoaded(next) && !level.getFluidState(next).isEmpty()) return true;
        }
        return false;
    }

    /** @param quiet replace with air without neighbour updates (and without leaving the block's water behind) */
    private void breakIntoNetwork(ServerLevel level, BlockPos pos, BlockState state, @Nullable FakePlayer breaker, boolean quiet) {
        List<ItemStack> drops = new ArrayList<>();
        if (!this.creativeBuild && StationConfig.clearedBlocksDrop() && level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
            BlockEntity blockEntity = level.getBlockEntity(pos);
            drops.addAll(clearingDrops(level, pos, state, blockEntity, breaker));
        }
        drops.addAll(DropCapture.capture(level, pos, () -> {
            // What Level#destroyBlock does, but the breaking particles and sound only when the server wants them: a big
            // clear sends one to every nearby player per block, and drones already show what they take
            if (StationConfig.breakEffects()) level.levelEvent(2001, pos, Block.getId(state));
            if (quiet) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), BUILD_FLAGS);
            } else {
                level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
                level.gameEvent(net.minecraft.world.level.gameevent.GameEvent.BLOCK_DESTROY, pos,
                    net.minecraft.world.level.gameevent.GameEvent.Context.of(breaker, state));
            }
        }));
        if (!drops.isEmpty()) this.logistics.storeOrDrop(drops, pos);
    }

    /**
     * What a cleared block drops. Working that out runs every loot modifier the pack has, which is most of the cost of
     * clearing; with acceleration cards, plain terrain that came out as a single block is taken to do so every time.
     */
    private List<ItemStack> clearingDrops(ServerLevel level, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity,
                                          @Nullable FakePlayer breaker) {
        boolean plain = cardSpeed() > 1 && blockEntity == null && state.is(PLAIN_TERRAIN);
        Item known = plain ? this.plainDrops.get(state) : null;
        if (known != null) return List.of(new ItemStack(known));
        List<ItemStack> drops = Block.getDrops(state, level, pos, blockEntity, breaker, ItemStack.EMPTY);
        if (plain && drops.size() == 1) {
            ItemStack only = drops.get(0);
            if (only.getCount() == 1 && only.getItem() instanceof BlockItem && only.getComponentsPatch().isEmpty()) {
                this.plainDrops.put(state, only.getItem());
            }
        }
        return drops;
    }

    private void finishBuild(ServerLevel level) {
        this.isBuilding = false;
        this.paused = false;
        this.pauseReason = "";
        this.phase = BuildPhase.NONE;
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.placedCells = null;
        this.creativeBuild = false;
        this.logistics.endBuild(false);
        releaseChunks();
        clearBuildData();
        this.materialsCache = null;
        updateNetworkStatus();
        forceSync();
        if (this.builderId != null) {
            ServerPlayer builder = level.getServer().getPlayerList().getPlayer(this.builderId);
            if (builder != null) {
                if (this.haltMessage != null) {
                    builder.sendSystemMessage(Component.literal(this.haltMessage).withStyle(ChatFormatting.RED));
                } else {
                    builder.sendSystemMessage(Component.literal("Build complete" + (this.blueprintName.isEmpty() ? "" : ": " + this.blueprintName))
                        .withStyle(ChatFormatting.GREEN));
                    if (this.skippedBlocks > 0) {
                        builder.sendSystemMessage(Component.literal(this.skippedBlocks + " block(s) were left out because their materials were skipped. "
                            + "Run the build again once you have them to fill the gaps.").withStyle(ChatFormatting.YELLOW));
                    }
                    if (this.obstructedSkips > 0) {
                        builder.sendSystemMessage(Component.literal(this.obstructedSkips + " block(s) were skipped because something was in the way.")
                            .withStyle(ChatFormatting.YELLOW));
                    }
                    if (this.protectedSkips > 0) {
                        builder.sendSystemMessage(Component.literal(this.protectedSkips + " block(s) were skipped because their spot holds an unbreakable "
                            + "block (like bedrock) or part of an ME network.").withStyle(ChatFormatting.YELLOW));
                    }
                    if (this.pushedEntities > 0) {
                        builder.sendSystemMessage(Component.literal(this.pushedEntities + " animal(s), mob(s) or other entities were moved out of "
                            + "the build area.").withStyle(ChatFormatting.GRAY));
                    }
                    if (this.refusedSkips > 0) {
                        BlockPos first = this.firstRefused;
                        builder.sendSystemMessage(Component.literal(this.refusedSkips + " block(s) were left alone because the server wouldn't let "
                            + "the drones change them (a claim, spawn protection, or a protected block like a Lootr chest"
                            + (first == null ? "" : "; first at " + first.toShortString()) + ").").withStyle(ChatFormatting.YELLOW));
                    }
                    if (this.eventSkips > 0) {
                        builder.sendSystemMessage(Component.literal(this.eventSkips + " block(s) were skipped by the server's rules.")
                            .withStyle(ChatFormatting.YELLOW));
                    }
                }
            }
        }
        postFinished(this.haltMessage != null ? DroneStationEvent.Outcome.HALTED : DroneStationEvent.Outcome.COMPLETED,
            this.haltMessage, this.buildTotal);
        this.haltMessage = null;
    }

    /**
     * Blocks were placed without neighbour updates; check them at a hard-capped rate so huge builds can't lag
     * the server. Blocks that can't survive where they are (a torch whose wall was skipped...) are removed.
     *
     * @return true once every placed block has been checked
     */
    private boolean runPhysicsUpdates(ServerLevel level) {
        BitSet placed = this.placedCells;
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        if (placed == null || blueprint == null || placement == null) return true;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int budget = StationConfig.physicsUpdatesPerTick();
        while (budget-- > 0) {
            int cell = placed.nextSetBit(this.physicsCursor);
            if (cell < 0) return true;
            this.physicsCursor = cell + 1;
            placement.world(blueprint, cell, this.worldPosition, pos);
            if (!level.isLoaded(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            try {
                if (!state.canSurvive(level, pos)) breakIntoNetwork(level, pos.immutable(), state, null, false);
                else level.updateNeighborsAt(pos, state.getBlock());
            } catch (RuntimeException e) {
                Drones.LOGGER.error("Shapewright Drones: another mod threw an error while updating {} at {}", state, pos.toShortString(), e);
            }
        }
        return false;
    }

    public void tick() {
        if (this.level == null) return;
        if (this.level.isClientSide()) {
            tickClient(this.level.getGameTime());
            return;
        }
        ServerLevel serverLevel = (ServerLevel) this.level;
        try {
            tickServer(serverLevel);
        } catch (RuntimeException | LinkageError e) {
            // Last line of defence: whatever went wrong (another mod, a bad block, an AE2 API change), stop this
            // station's build cleanly instead of taking the whole server down.
            onTickError(serverLevel, e);
        }
    }

    private void tickServer(ServerLevel serverLevel) {
        long now = serverLevel.getGameTime();

        tickHousekeeping(serverLevel, now);
        finishPendingUpload(serverLevel);
        tickPendingStart(serverLevel, now);
        if (this.isBuilding) {
            if (now != this.budgetTick) {
                this.budgetTick = now;
                this.budgetUsedNanos = 0;
                this.launchedThisTick = 0;
            }
            long start = System.nanoTime();
            tickBuild(serverLevel, now, start);
            this.budgetUsedNanos += System.nanoTime() - start;
        } else {
            // Paused or interrupted mid-build: the blocks placed so far still get their physics check.
            if (this.placedCells != null && runPhysicsUpdates(serverLevel) && !this.paused) this.placedCells = null;
            if (now % 20 == 0) updateNetworkStatus();
            if (now % 200 == 0 && this.cachedBlueprint != null && !this.paused && this.placedCells == null
                    && this.pendingUpload == null && this.pendingStart == null && idleFor(now, SERVER_IDLE_DROP_TICKS)) {
                dropParsedBlueprint();
            }
        }

        if (this.statusDirty && (this.lastStatusSync == NEVER || now - this.lastStatusSync >= STATUS_SYNC_INTERVAL)) forceSync();
    }

    /** Client: a station that isn't showing its hologram lets go of the parsed schematic after a while. */
    private void tickClient(long now) {
        if (now % 100 != 0 || this.isPreviewing || this.isBuilding || this.paused) return;
        if ((this.cachedBlueprint != null || this.hologram != null || this.parseFuture != null) && idleFor(now, CLIENT_IDLE_DROP_TICKS)) {
            dropParsedBlueprint();
        }
    }

    private long lastTickErrorLog = NEVER;

    /**
     * The tick threw. Log it (at most every 10 s, so a repeating error can't flood the log) and, if a build is running,
     * paused or finishing, end it: in-flight materials go back, crafting jobs are cancelled, chunks are released.
     * Every step is guarded on its own, since the station may be in a half-updated state.
     */
    private void onTickError(ServerLevel level, Throwable error) {
        long now = level.getGameTime();
        boolean hadBuild = this.isBuilding || this.paused || this.placedCells != null;
        if (this.lastTickErrorLog == NEVER || now - this.lastTickErrorLog >= 200) {
            this.lastTickErrorLog = now;
            Drones.LOGGER.error("Shapewright Drones: the Drone Station at {} ran into an error{}",
                this.worldPosition.toShortString(), hadBuild ? " and stopped its build" : "", error);
        }
        if (!hadBuild) return;
        int total = this.buildTotal;

        for (ActiveDelivery delivery : this.activeDeliveries) {
            try { this.logistics.refund(delivery.cargo(), this.worldPosition); } catch (RuntimeException | LinkageError ignored) {}
        }
        this.activeDeliveries.clear();
        try { this.logistics.endBuild(true); } catch (RuntimeException | LinkageError ignored) {}
        try { releaseChunks(); } catch (RuntimeException | LinkageError ignored) {}
        this.toClear = null;
        this.toPlace = null;
        this.edgePlan = null;
        this.placedCells = null;
        clearBuildData();
        this.phase = BuildPhase.NONE;
        this.isBuilding = false;
        this.paused = false;
        this.pauseReason = "";
        this.creativeBuild = false;
        this.buildTotal = 0;
        this.buildLaunched = 0;
        this.haltMessage = null;
        this.pendingStart = null;
        this.materialsCache = null;
        try {
            setStatus(StationStatus.NO_NETWORK, null, 0);
            updateNetworkStatus();
        } catch (RuntimeException | LinkageError ignored) {}
        try { forceSync(); } catch (RuntimeException | LinkageError ignored) {}
        try {
            ServerPlayer builder = this.builderId == null ? null : level.getServer().getPlayerList().getPlayer(this.builderId);
            if (builder != null) {
                builder.sendSystemMessage(Component.literal("Build stopped: the Drone Station ran into an error (details are in the server log). "
                    + "Blocks already placed stay where they are; run the build again to finish it.").withStyle(ChatFormatting.RED));
            }
        } catch (RuntimeException | LinkageError ignored) {}
        try { postFinished(DroneStationEvent.Outcome.ERROR, String.valueOf(error.getMessage()), total); } catch (RuntimeException | LinkageError ignored) {}
    }

    /** Forgets everything the last build worked from (it can be a lot of memory for big schematics). */
    private void clearBuildData() {
        this.plainDrops.clear();
        this.buildBlueprint = null;
        this.buildPlacement = null;
        this.buildPalette = null;
        this.buildCosts = null;
        this.paletteForbidden = null;
        this.paletteNoTarget = null;
    }

    // ---------------------------------------------------------------- chunk loading (server)

    // Chunks per tick that aren't loaded yet and get loaded on the spot when ticketed (loading one can take a while),
    // and how long to wait for a ticketed chunk that still reads as unloaded before pausing: server config,
    // chunk_loading.chunkLoadsPerTick / chunkWaitTicks.
    /** Chunks per tick that are ticketed in total (already-loaded ones are cheap). */
    private static final int CHUNK_TICKETS_PER_TICK = 64;

    /** Chunks this station holds tickets for (packed x/z, see {@link #chunkKey}). */
    private final LongOpenHashSet forcedChunks = new LongOpenHashSet();
    /** Chunks still to ticket for the current build. */
    private final LongArrayList chunkQueue = new LongArrayList();
    private int chunkQueueIndex = 0;
    private long chunkWaitStart = NEVER;

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /**
     * Server setting on (the default): queue tickets for the station's own chunk and every chunk the build covers, so
     * the build keeps going with nobody around. They're added a few per tick before the survey starts.
     */
    private void queueBuildChunks() {
        this.chunkQueue.clear();
        this.chunkQueueIndex = 0;
        this.chunkWaitStart = NEVER;
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        if (blueprint == null || placement == null || !StationConfig.keepBuildAreaLoaded()) return;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int lx : new int[]{0, Math.max(0, blueprint.sizeX() - 1)}) {
            for (int lz : new int[]{0, Math.max(0, blueprint.sizeZ() - 1)}) {
                int x = this.worldPosition.getX() + placement.relX(lx, lz), z = this.worldPosition.getZ() + placement.relZ(lx, lz);
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            }
        }
        int edge = effectiveEdgeWidth(); // the slope round the build is worked on too
        minX -= edge; minZ -= edge; maxX += edge; maxZ += edge;
        LongOpenHashSet wanted = new LongOpenHashSet();
        wanted.add(chunkKey(this.worldPosition.getX() >> 4, this.worldPosition.getZ() >> 4)); // the station itself first
        this.chunkQueue.add(chunkKey(this.worldPosition.getX() >> 4, this.worldPosition.getZ() >> 4));
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long key = chunkKey(cx, cz);
                if (wanted.add(key)) this.chunkQueue.add(key);
            }
        }
    }

    /** Tickets a few more queued chunks. @return true once the whole queue is done (or there was none) */
    private boolean tickChunkQueue(ServerLevel level) {
        if (this.chunkQueueIndex >= this.chunkQueue.size()) return true;
        int loads = 0, tickets = 0;
        while (this.chunkQueueIndex < this.chunkQueue.size() && loads < StationConfig.chunkLoadsPerTick() && tickets < CHUNK_TICKETS_PER_TICK) {
            long key = this.chunkQueue.getLong(this.chunkQueueIndex++);
            int cx = (int) (key >> 32), cz = (int) key;
            if (!this.forcedChunks.contains(key)) {
                if (!level.hasChunk(cx, cz)) loads++;
                StationChunkLoader.force(level, this.worldPosition, cx, cz, true);
                this.forcedChunks.add(key);
            }
            tickets++;
        }
        if (this.chunkQueueIndex < this.chunkQueue.size()) return false;
        this.chunkQueue.clear();
        this.chunkQueueIndex = 0;
        return true;
    }

    /** Gives back every chunk ticket this station holds (build finished, stopped, paused, or the station was broken). */
    private void releaseChunks() {
        this.chunkQueue.clear();
        this.chunkQueueIndex = 0;
        this.chunkWaitStart = NEVER;
        if (this.forcedChunks.isEmpty()) return;
        if (this.level instanceof ServerLevel serverLevel) {
            for (long key : this.forcedChunks) StationChunkLoader.force(serverLevel, this.worldPosition, (int) (key >> 32), (int) key, false);
        }
        this.forcedChunks.clear();
    }

    /**
     * Part of the build area reads as unloaded. If this station is keeping that chunk loaded, it's on its way: wait
     * (up to the configured {@code chunkWaitTicks}) instead of pausing. @return true to wait and try again next tick
     */
    private boolean waitForChunk(BlockPos pos, long now) {
        if (!this.forcedChunks.contains(chunkKey(pos.getX() >> 4, pos.getZ() >> 4))) return false;
        if (this.chunkWaitStart == NEVER) this.chunkWaitStart = now;
        return now - this.chunkWaitStart < StationConfig.chunkWaitTicks();
    }

    /** Hands back cargo that was in the air when the world was saved, once the network is up (or after a grace period). */
    private void tickHousekeeping(ServerLevel level, long now) {
        if (!this.nodeCreated) return;
        boolean online = this.logistics.networkStatus() == StationStatus.OK;

        if (!this.pendingRefunds.isEmpty() && (online || now >= this.refundDeadline)) {
            this.logistics.refund(this.pendingRefunds, this.worldPosition);
            this.pendingRefunds.clear();
            setChanged();
        }
    }

    private void tickBuild(ServerLevel level, long now, long tickStart) {
        if (this.phase == BuildPhase.SURVEY) {
            tickSurvey(level);
            return;
        }
        FakePlayer builder = builder(level);
        if (builder == null || this.buildBlueprint == null || this.buildPlacement == null) { // shouldn't happen: never act anonymously
            stopBuild();
            return;
        }

        // 1. Land drones that have arrived. The first refusal stops the whole build.
        long landStart = System.nanoTime();
        int landed = 0;
        this.logistics.holdStores(); // one network insert per item for the whole tick, not one per block
        try {
        Iterator<ActiveDelivery> it = this.activeDeliveries.iterator();
        while (it.hasNext()) {
            ActiveDelivery delivery = it.next();
            if (now < delivery.arriveTick()) continue;
            BlockPos target = delivery.targetPos(), companion = delivery.companionPos();
            boolean unloaded = (isInsideWorld(level, target) && !level.isLoaded(target))
                || (companion != null && isInsideWorld(level, companion) && !level.isLoaded(companion));
            if (unloaded) { // the area unloaded under the drone
                if (waitForChunk(target, now)) continue; // it's being kept loaded: hover until it's back
                it.remove();
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                pauseBuild(notLoadedReason(target));
                return;
            }
            Player inTheWay = delivery.stateToPlace() == null ? null : playerInTheWay(level, delivery);
            if (inTheWay != null) { // never drop a block on a player: hover until they step aside
                if (now >= this.nextWaitNotice) {
                    this.nextWaitNotice = now + 40;
                    inTheWay.displayClientMessage(Component.literal("Drones are waiting for you to move out of the way.")
                        .withStyle(ChatFormatting.GOLD), true);
                }
                continue;
            }
            it.remove();
            landed++;
            String refusal;
            try {
                refusal = delivery.stateToPlace() != null
                    ? placeAsBuilder(level, builder, delivery)
                    : breakAsBuilder(level, builder, target);
            } catch (RuntimeException e) {
                // Another mod's placement/break code (or event listener) failed. Stop cleanly instead of crashing the server.
                Drones.LOGGER.error("Shapewright Drones: another mod threw an error while a drone was working at {}", target.toShortString(), e);
                String what = delivery.stateToPlace() != null ? "placing " + delivery.stateToPlace().getBlock().getName().getString() : "removing a block";
                refusal = "another mod threw an error while " + what + " (details in the server log)";
            }
            if (SKIP_OBSTRUCTED.equals(refusal)) { // "Build around them": leave it, carry on
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                this.obstructedSkips++;
                continue;
            }
            if (SKIP_PROTECTED.equals(refusal)) { // bedrock or an ME block turned up there: leave it, carry on
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                if (delivery.stateToPlace() != null) this.protectedSkips++;
                continue;
            }
            if (SKIP_REFUSED.equals(refusal)) { // a claim / protection / Lootr said no: leave it, carry on
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                this.refusedSkips++;
                if (this.firstRefused == null) this.firstRefused = target.immutable();
                continue;
            }
            if (SKIP_EVENT.equals(refusal)) { // a listener cancelled this block: leave it, carry on
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                this.eventSkips++;
                continue;
            }
            if (refusal != null) {
                this.logistics.refund(delivery.cargo(), this.worldPosition);
                haltBuild(target, refusal);
                break; // haltBuild already returned everything else in flight
            }
        }
        } finally {
            this.logistics.flushStores();
        }
        if (landed > 0) { // what a block costs to land, smoothed: the next launches are budgeted with it
            double perBlock = (double) (System.nanoTime() - landStart) / landed;
            this.landNanosPerBlock = this.landNanosPerBlock * 0.8 + perBlock * 0.2;
        }

        // 2. Keep the drones in the air and plan crafting ahead.
        boolean powered = this.creativeBuild || this.logistics.consumeDronePower(this.activeDeliveries.size());
        if (!this.creativeBuild && this.phase != BuildPhase.PHYSICS && this.logistics.shouldRunPlanner(now)) this.logistics.tickPlanner(level, now);

        // 3. Move on when a phase is done. PHYSICS: placed blocks get their neighbour updates at a capped rate.
        if (this.phase == BuildPhase.CLEAR && this.toClear != null && this.toClear.previousSetBit(this.cursor) < 0) {
            if (this.drainFluids && this.sweepRounds < MAX_SWEEP_ROUNDS) { // look for fluids that ran in meanwhile
                this.phase = BuildPhase.SWEEP;
                this.sweepFound = 0;
            } else {
                this.phase = hasEdgeCuts() ? BuildPhase.EDGE_CUT : BuildPhase.BUILD;
                this.edgeCursor = 0;
            }
            this.cursor = 0;
            this.statusDirty = true;
        }
        if (this.phase == BuildPhase.SWEEP) {
            if (this.activeDeliveries.isEmpty()) tickSweep(level); // once the last drones have landed
            return;
        }
        if (this.phase == BuildPhase.EDGE_CUT && (this.edgePlan == null || this.edgeCursor >= this.edgePlan.cuts().length)) {
            this.phase = BuildPhase.BUILD;
            this.cursor = 0;
            this.statusDirty = true;
        }
        if (this.phase == BuildPhase.BUILD && this.toPlace != null && this.toPlace.nextSetBit(this.cursor) < 0 && this.activeDeliveries.isEmpty()) {
            if (this.edgePlan != null && this.edgePlan.fills().length > 0) {
                this.phase = BuildPhase.EDGE_FILL;
                this.edgeCursor = 0;
            } else {
                this.phase = BuildPhase.PHYSICS;
                this.physicsCursor = 0;
            }
            this.statusDirty = true;
        }
        if (this.phase == BuildPhase.EDGE_FILL && (this.edgePlan == null || this.edgeCursor >= this.edgePlan.fills().length)
                && this.activeDeliveries.isEmpty()) {
            this.phase = BuildPhase.PHYSICS;
            this.physicsCursor = 0;
            this.statusDirty = true;
        }
        if (this.phase == BuildPhase.PHYSICS) {
            if (this.activeDeliveries.isEmpty() && runPhysicsUpdates(level)) finishBuild(level);
            return;
        }

        // 4. Every launchInterval ticks, launch up to dronesPerLaunch drones, if the network can supply them; and every
        // tick as many more as the time budget allows.
        boolean due = ++this.buildTimer >= StationConfig.launchInterval();
        if (due) this.buildTimer = 0;
        long spare = launchBudgetNanos(level);
        // Cards: that many times a plain station's drones, within the load setting even when the server is busy
        int speed = cardSpeed();
        int cardDrones = speed > 1 ? (int) Math.min(StationConfig.maxDronesPerTick(),
            Math.ceil(speed * (double) StationConfig.dronesPerLaunch() / StationConfig.launchInterval())) : 0;
        long carded = speed > 1 ? (long) (this.load.millis() * 1_000_000.0) : 0;
        if (!due && spare <= 0 && carded <= 0) return;

        if (!this.creativeBuild) {
            StationStatus network = this.logistics.networkStatus();
            if (network != StationStatus.OK) { setStatus(network, null, 0); return; }
            if (!powered) { setStatus(StationStatus.LOW_POWER, null, 0); return; }
        }
        int perLaunch = due ? StationConfig.dronesPerLaunch() : 0, maxInFlight = StationConfig.maxDronesInFlight();
        int maxPerTick = StationConfig.maxDronesPerTick();
        for (int i = 0; this.isBuilding; i++) {
            if (maxInFlight > 0 && this.activeDeliveries.size() >= maxInFlight) break;
            if (i >= perLaunch) { // past the fixed launch: only while the budget lasts
                long spent = this.budgetUsedNanos + (System.nanoTime() - tickStart);
                // Each drone sent now lands later, and that costs about the same as a landing now: count it here
                long cost = spent + (long) ((this.launchedThisTick + 1) * this.landNanosPerBlock);
                if (!(cost <= spare && this.launchedThisTick < maxPerTick)
                        && !(cost <= carded && this.launchedThisTick < cardDrones)) break;
            }
            BuildPhase before = this.phase;
            boolean launched = switch (before) {
                case CLEAR -> launchClear(level, now);
                case BUILD -> launchBuild(level, now);
                case EDGE_CUT -> launchEdgeCut(level, now);
                case EDGE_FILL -> launchEdgeFill(level, now);
                default -> false;
            };
            // Stop at the first drone that didn't go (waiting for items, paused, halted) or when the phase moved on.
            if (!launched || this.phase != before) break;
            this.launchedThisTick++;
        }
    }

    /**
     * This game tick's time for extra launches: tickBudgetMs while the server has room, less and less as its average
     * tick nears lagThresholdMs, none from there on.
     */
    private static long launchBudgetNanos(ServerLevel level) {
        double ms = StationConfig.tickBudgetMs();
        if (ms <= 0) return 0;
        double mspt = level.getServer().getAverageTickTimeNanos() / 1_000_000.0;
        double room = Math.clamp((StationConfig.lagThresholdMs() - mspt) / 10.0, 0.0, 1.0);
        return (long) (ms * room * 1_000_000.0);
    }

    /**
     * A slice of the sweep: cells holding a fluid the schematic doesn't want there (it ran in from a pocket the drones
     * opened, or a waterlogged block left its water) go back on the clearing list. Then clearing runs again, or the
     * build moves on when the area is dry.
     */
    private void tickSweep(ServerLevel level) {
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        BitSet clear = this.toClear;
        if (blueprint == null || placement == null || clear == null) { stopBuild(); return; }
        int volume = blueprint.volume();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int lookups = StationConfig.surveyLookupsPerTick();
        while (this.cursor < volume && lookups-- > 0) {
            int cell = this.cursor++;
            placement.world(blueprint, cell, this.worldPosition, pos);
            if (!isInsideWorld(level, pos) || !level.isLoaded(pos)) continue;
            BlockState existing = level.getBlockState(pos);
            if (existing.getFluidState().isEmpty()) continue;
            short p = blueprint.get(cell);
            BlockState wanted = p >= 0 && !this.paletteNoTarget[p] && !this.paletteForbidden[p] ? this.buildPalette[p] : null;
            if (BuildGeometry.matches(existing, wanted) || DroneSecurity.isProtectedBlock(level, pos, existing)) continue;
            if (!clear.get(cell)) {
                clear.set(cell);
                this.sweepFound++;
            }
        }
        if (this.cursor < volume) return;
        this.sweepRounds++;
        if (this.sweepFound > 0) {
            this.buildTotal += this.sweepFound;
            this.phase = BuildPhase.CLEAR;
            this.cursor = volume - 1;
        } else {
            this.phase = hasEdgeCuts() ? BuildPhase.EDGE_CUT : BuildPhase.BUILD;
            this.cursor = 0;
            this.edgeCursor = 0;
        }
        this.statusDirty = true;
        setChanged();
    }

    private boolean hasEdgeCuts() {
        return this.edgePlan != null && this.edgePlan.cuts().length > 0;
    }

    /** What one block of edge fill costs (dirt), or null if it has no item form. */
    @Nullable
    private static List<GenericStack> edgeFillCost() {
        return MaterialCost.of(Blocks.DIRT.defaultBlockState());
    }

    /** Sends a destruction drone to the next spot of the edge slope that still needs cutting. @return true if one went */
    private boolean launchEdgeCut(ServerLevel level, long now) {
        EdgeBlend.Plan plan = this.edgePlan;
        if (plan == null) return false;
        int skipped = 0;
        BlockPos.MutableBlockPos target = new BlockPos.MutableBlockPos();
        while (skipped < MAX_SKIPS_PER_LAUNCH && this.edgeCursor < plan.cuts().length) {
            target.set(plan.cuts()[this.edgeCursor]);
            if (!level.isLoaded(target)) {
                if (waitForChunk(target, now)) break; // being kept loaded: try again next launch
                this.edgeCursor++; // just the slope: leave that bit as it is
                this.buildLaunched++;
                skipped++;
                continue;
            }
            this.chunkWaitStart = NEVER;
            this.edgeCursor++;
            BlockState existing = level.getBlockState(target);
            if (existing.isAir() || !EdgeBlend.natural(level, target, existing)) { // gone already, or something was put there since
                this.buildLaunched++;
                skipped++;
                continue;
            }
            launchDrone(level, now, -1, target.immutable(), null, -1, null, null, List.of(), true, existing);
            return true;
        }
        if (skipped > 0) { this.statusDirty = true; setChanged(); }
        return false;
    }

    /** Sends a construction drone with dirt (grass on top) to the next spot of the edge slope to fill. @return true if one went */
    private boolean launchEdgeFill(ServerLevel level, long now) {
        EdgeBlend.Plan plan = this.edgePlan;
        if (plan == null) return false;
        int skipped = 0;
        BlockPos.MutableBlockPos target = new BlockPos.MutableBlockPos();
        List<GenericStack> cost = edgeFillCost();
        try {
            while (skipped < MAX_SKIPS_PER_LAUNCH && this.edgeCursor < plan.fills().length) {
                int index = this.edgeCursor;
                target.set(plan.fills()[index]);
                if (!level.isLoaded(target)) {
                    if (waitForChunk(target, now)) return false;
                    this.edgeCursor++;
                    this.buildLaunched++;
                    skipped++;
                    continue;
                }
                this.chunkWaitStart = NEVER;
                BlockState existing = level.getBlockState(target);
                if (!existing.isAir() && !(existing.canBeReplaced() && existing.getFluidState().isEmpty())) { // filled since
                    this.edgeCursor++;
                    this.buildLaunched++;
                    skipped++;
                    continue;
                }
                List<GenericStack> cargo = List.of();
                if (!this.creativeBuild) {
                    if (cost == null) { this.edgeCursor = plan.fills().length; return false; }
                    StationLogistics.SupplyResult supply = this.logistics.trySupply(cost);
                    if (!supply.ok()) {
                        if (supply.key() != null && this.logistics.isSkipped(supply.key())) { // the player skipped dirt: no fill
                            this.edgeCursor++;
                            this.logistics.onSkippedTask(cost);
                            this.skippedBlocks++;
                            this.buildLaunched++;
                            skipped++;
                            continue;
                        }
                        setStatus(supply.status(), supply.key(), supply.amount());
                        return false;
                    }
                    cargo = cost;
                }
                this.edgeCursor++;
                if (cost != null) this.logistics.onLaunched(cost);
                BlockState state = plan.grassFill().get(index) ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState();
                launchDrone(level, now, -1, target.immutable(), state, -1, null, null, cargo, false, state);
                return true;
            }
            return false;
        } finally {
            if (skipped > 0) {
                this.materialsCache = null;
                this.statusDirty = true;
                setChanged();
            }
        }
    }

    /** Sends a destruction drone to the next (highest) spot that still needs clearing. @return true if one went */
    private boolean launchClear(ServerLevel level, long now) {
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        BitSet clear = this.toClear;
        if (blueprint == null || placement == null || clear == null) return false;
        int skipped = 0;
        while (skipped < MAX_SKIPS_PER_LAUNCH) {
            int cell = clear.previousSetBit(this.cursor);
            if (cell < 0) break;
            this.cursor = cell - 1;
            BlockPos target = placement.world(blueprint, cell, this.worldPosition);
            if (!isInsideWorld(level, target)) { this.buildLaunched++; skipped++; continue; }
            if (!level.isLoaded(target)) {
                if (waitForChunk(target, now)) { this.cursor = cell; break; } // being kept loaded: try again next launch
                pauseBuild(notLoadedReason(target));
                return false;
            }
            this.chunkWaitStart = NEVER;
            BlockState existing = level.getBlockState(target);
            short p = blueprint.get(cell);
            BlockState wanted = p >= 0 && !this.paletteNoTarget[p] && !this.paletteForbidden[p] ? this.buildPalette[p] : null;
            if (existing.isAir() || BuildGeometry.matches(existing, wanted) || DroneSecurity.isProtectedBlock(level, target, existing)) {
                this.buildLaunched++; // already gone, already right, or never to be broken
                skipped++;
                continue;
            }
            launchDrone(level, now, cell, target, null, -1, null, null, List.of(), true, existing);
            return true;
        }
        if (skipped > 0) { this.statusDirty = true; setChanged(); }
        return false;
    }

    /**
     * Sends a construction drone to the next spot (bottom-up). Spots that turn out to be done already, or whose
     * material was skipped and isn't available, are passed over; a spot outside the world stops the build;
     * an unloaded one pauses it; anything else missing makes the station wait.
     *
     * @return true if a drone went
     */
    private boolean launchBuild(ServerLevel level, long now) {
        Blueprint blueprint = this.buildBlueprint;
        Placement placement = this.buildPlacement;
        BitSet place = this.toPlace;
        if (blueprint == null || placement == null || place == null) return false;
        int passed = 0;
        try {
            while (passed < MAX_SKIPS_PER_LAUNCH) {
                int cell = place.nextSetBit(this.cursor);
                if (cell < 0) return false;
                short p = blueprint.get(cell);
                BlockState wanted = this.buildPalette[p];
                int partner = BuildGeometry.matchingPartner(blueprint, cell, blueprint.palette()[p]);
                BlockState partnerWanted = partner >= 0 ? this.buildPalette[blueprint.get(partner)] : null;
                BlockPos target = placement.world(blueprint, cell, this.worldPosition);
                BlockPos partnerTarget = partner >= 0 ? placement.world(blueprint, partner, this.worldPosition) : null;

                // Checked per drone: a spot outside the world can never be built, so the build stops there.
                if (!isInsideWorld(level, target) || (partnerTarget != null && !isInsideWorld(level, partnerTarget))) {
                    haltBuild(target, REFUSED_OUTSIDE);
                    return false;
                }
                if (!level.isLoaded(target) || (partnerTarget != null && !level.isLoaded(partnerTarget))) {
                    if (waitForChunk(target, now)) return false; // being kept loaded: try again next launch
                    pauseBuild(notLoadedReason(target));
                    return false;
                }
                this.chunkWaitStart = NEVER;

                List<GenericStack> cost = this.buildCosts[p] != null ? this.buildCosts[p] : List.of(); // null only queued for OP override
                BlockState existing = level.getBlockState(target);
                BlockState partnerExisting = partnerTarget != null ? level.getBlockState(partnerTarget) : null;
                boolean right = BuildGeometry.matches(existing, wanted);
                boolean partnerRight = partnerExisting == null || BuildGeometry.matches(partnerExisting, partnerWanted);
                boolean blocked = (!right && DroneSecurity.isProtectedBlock(level, target, existing))
                    || (!partnerRight && DroneSecurity.isProtectedBlock(level, partnerTarget, partnerExisting));
                if ((right && partnerRight) || blocked) { // someone placed it since the survey, or bedrock / an ME block is there now
                    this.cursor = cell + 1;
                    this.logistics.onLaunched(cost);
                    this.buildLaunched++;
                    if (blocked) this.protectedSkips++;
                    passed++;
                    continue;
                }

                List<GenericStack> cargo = List.of(); // OP override: made up from nothing, so nothing to refund
                if (!this.creativeBuild) {
                    StationLogistics.SupplyResult supply = this.logistics.trySupply(cost);
                    if (!supply.ok()) {
                        if (supply.key() != null && this.logistics.isSkipped(supply.key())) { // the player skipped this material
                            this.cursor = cell + 1;
                            this.logistics.onSkippedTask(cost);
                            this.skippedBlocks++;
                            this.buildLaunched++;
                            passed++;
                            continue;
                        }
                        setStatus(supply.status(), supply.key(), supply.amount()); // wait here until the network has it
                        return false;
                    }
                    cargo = cost;
                }
                this.cursor = cell + 1;
                this.logistics.onLaunched(cost);
                launchDrone(level, now, cell, target, wanted, partnerTarget != null ? partner : -1, partnerTarget, partnerWanted, cargo, false, wanted);
                return true;
            }
            return false; // passed over MAX_SKIPS_PER_LAUNCH spots: carry on next launch
        } finally {
            if (passed > 0) {
                this.materialsCache = null;
                this.statusDirty = true; // progress rides on the throttled status sync
                setChanged();
            }
        }
    }

    private void launchDrone(ServerLevel level, long now, int cell, BlockPos target, @Nullable BlockState stateToPlace,
                             int companionCell, @Nullable BlockPos companionPos, @Nullable BlockState companionState,
                             List<GenericStack> cargo, boolean destruction, BlockState visualCargo) {
        setStatus(StationStatus.OK, null, 0);
        double dx = target.getX() - this.worldPosition.getX();
        double dy = target.getY() - this.worldPosition.getY();
        double dz = target.getZ() - this.worldPosition.getZ();
        int travelTicks = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / StationConfig.droneSpeed()));

        this.activeDeliveries.add(new ActiveDelivery(cell, target, stateToPlace, companionCell, companionPos, companionState, cargo, now + travelTicks));
        this.buildLaunched++;
        setChanged();

        // Peek at what comes next, for the status display.
        int nextStateId = -1;
        boolean nextIsDestruction = false;
        Blueprint blueprint = this.buildBlueprint;
        boolean edgeWork = this.phase == BuildPhase.EDGE_CUT || this.phase == BuildPhase.EDGE_FILL;
        if (blueprint != null && this.buildPlacement != null && !edgeWork) {
            if (this.phase == BuildPhase.CLEAR && this.toClear != null) {
                int next = this.toClear.previousSetBit(this.cursor);
                if (next >= 0) {
                    BlockPos nextPos = this.buildPlacement.world(blueprint, next, this.worldPosition);
                    if (level.isLoaded(nextPos)) {
                        nextStateId = Block.getId(level.getBlockState(nextPos));
                        nextIsDestruction = true;
                    }
                }
            }
            if (nextStateId < 0 && this.toPlace != null) {
                int next = this.toPlace.nextSetBit(this.phase == BuildPhase.CLEAR ? 0 : this.cursor);
                if (next >= 0) nextStateId = Block.getId(this.buildPalette[blueprint.get(next)]);
            }
        }

        if (this.launchedThisTick >= VISUAL_DRONES_PER_TICK) return; // hundreds a second would choke players' games
        PacketDistributor.sendToPlayersNear(level, null,
            this.worldPosition.getX() + 0.5, this.worldPosition.getY() + 0.5, this.worldPosition.getZ() + 0.5,
            // Players near the far side of a big build see the drones too
            StationConfig.droneSyncRadius() + Math.sqrt(this.worldPosition.distSqr(target)),
            new DroneLaunchPacket(this.worldPosition, target, Block.getId(visualCargo), now, travelTicks, destruction,
                this.buildLaunched, this.buildTotal, nextStateId, nextIsDestruction));
    }

    // ---------------------------------------------------------------- materials list (server)

    /**
     * The materials list shown in the GUI: what the build needs, how much is placed, what the network
     * holds, and whether it can be or is being crafted. Cached briefly so several open GUIs are cheap.
     */
    public List<MaterialsPacket.Entry> getMaterialsSnapshot() {
        long now = this.level == null ? 0 : this.level.getGameTime();
        if (this.materialsCache != null && this.materialsCacheTick != NEVER && now - this.materialsCacheTick < MATERIALS_CACHE_TICKS) {
            return this.materialsCache;
        }

        KeyCounter totals;
        KeyCounter remaining;
        KeyCounter skippedCounts;
        if (this.isBuilding && this.phase != BuildPhase.SURVEY) {
            totals = this.logistics.getBuildTotals();
            remaining = this.logistics.getRemainingNeed();
            skippedCounts = this.logistics.getSkippedCounts();
        } else {
            totals = previewBill();
            remaining = totals;
            skippedCounts = new KeyCounter();
        }

        IGrid grid = this.mainNode.isActive() ? this.mainNode.getGrid() : null;
        KeyCounter stock = grid == null ? null : grid.getStorageService().getCachedInventory();
        var crafting = grid == null ? null : grid.getCraftingService();

        List<MaterialsPacket.Entry> entries = new ArrayList<>(Math.min(totals.size(), MaterialsPacket.MAX_ENTRIES));
        for (var entry : totals) {
            AEKey key = entry.getKey();
            long total = entry.getLongValue();
            long left = remaining.get(key);
            long stored = stock == null ? 0 : stock.get(key);
            if (grid != null && stored < left) stored = this.logistics.available(grid, key, Long.MAX_VALUE);
            entries.add(new MaterialsPacket.Entry(key, total, left,
                stored,
                crafting != null && crafting.isCraftable(key),
                this.logistics.isCrafting(key),
                skippedCounts.get(key),
                this.isBuilding && this.logistics.isSkipped(key)));
        }
        // Most outstanding first, finished items last.
        entries.sort(Comparator.comparingLong(MaterialsPacket.Entry::remaining).reversed()
            .thenComparing(Comparator.comparingLong(MaterialsPacket.Entry::total).reversed()));
        if (entries.size() > MaterialsPacket.MAX_ENTRIES) entries = new ArrayList<>(entries.subList(0, MaterialsPacket.MAX_ENTRIES));

        this.materialsCache = entries;
        this.materialsCacheTick = now;
        return entries;
    }

    /**
     * Full cost of the loaded blueprint (not yet accounting for blocks already in the world), from the palette
     * counts, so it's instant even for 8M blocks. Cached per blueprint.
     */
    private KeyCounter previewBill() {
        Blueprint blueprint = getBlueprint();
        if (blueprint == null) return new KeyCounter();
        if (this.previewBill != null && this.previewBillFor == blueprint) return this.previewBill;
        KeyCounter bill = new KeyCounter();
        BlockState[] palette = blueprint.palette();
        int[] counts = blueprint.paletteCounts();
        for (int p = 0; p < palette.length; p++) {
            BlockState state = palette[p];
            if (counts[p] == 0 || MaterialCost.isSkipped(state) || DroneSecurity.isForbiddenInBlueprint(state) || BuildGeometry.isSecondaryHalf(state)) continue;
            List<GenericStack> cost = MaterialCost.of(state);
            if (cost == null) continue;
            for (GenericStack stack : cost) bill.add(stack.what(), stack.amount() * counts[p]);
        }
        this.previewBill = bill;
        this.previewBillFor = blueprint;
        return bill;
    }
}
