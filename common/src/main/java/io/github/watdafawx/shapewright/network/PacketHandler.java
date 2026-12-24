package io.github.watdafawx.shapewright.network;

import java.util.ArrayList;
import java.util.Comparator;
import org.jetbrains.annotations.Nullable;
import io.github.watdafawx.shapewright.clipboard.Materials;
import io.github.watdafawx.shapewright.utilities.ArrayBuild;
import net.minecraft.core.BlockPos;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicUploader;
import io.github.watdafawx.shapewright.shape.SchematicUploads;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.context.BlockPlaceContext;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import io.github.watdafawx.shapewright.mixin.BucketItemAccessor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;

import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.config.ServerConfigStorage;
import io.github.watdafawx.shapewright.config.BuildModeHintStorage;
import io.github.watdafawx.shapewright.modifier.IModifier;
import io.github.watdafawx.shapewright.modifier.ModifierSerializer;
import io.github.watdafawx.shapewright.modifier.ModifierServerStorage;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.compat.create.CreateGlue;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.shape.TerrainBlender;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import io.github.watdafawx.shapewright.utilities.PlacedBlockTracker;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import io.github.watdafawx.shapewright.item.RandomizerToolItem;

import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

public class PacketHandler {

    public static void sendToServer(PlaceBuildModePacket packet) {
        if (packet.shape() != null) {
            if (!SchematicUploader.fitsPacket(packet.shape())) return;
            SchematicUploader.ensure(packet.shape());
        }
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToServer(BreakBuildModePacket packet) {
        if (packet.shape() != null) {
            if (!SchematicUploader.fitsPacket(packet.shape())) return;
            SchematicUploader.ensure(packet.shape());
        }
        Services.NETWORK.sendToServer(packet);
    }

    /** Called on the server for each piece of a schematic a player sends. */
    public static void handleSchematicUpload(SchematicUploadC2SPacket packet, ServerPlayer player) {
        SchematicUploads.receive(player.getUUID(), packet.name(), packet.hash(), packet.index(), packet.total(), packet.data());
    }

    public static void sendToServer(UndoPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToServer(RedoPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToServer(UpdateModifiersC2SPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToClient(ServerPlayer player, SyncModifiersS2CPacket packet) {
        Services.NETWORK.sendToClient(player, packet);
    }

    public static void sendToServer(UpdateServerConfigC2SPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToClient(ServerPlayer player, SyncServerConfigS2CPacket packet) {
        Services.NETWORK.sendToClient(player, packet);
    }

    public static void sendToServer(QueryAE2CountC2SPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToServer(BuildModeHintC2SPacket packet) {
        Services.NETWORK.sendToServer(packet);
    }

    public static void sendToClient(ServerPlayer player, SyncAE2CountS2CPacket packet) {
        Services.NETWORK.sendToClient(player, packet);
    }

    public static void sendToServer(UndoHistoryC2SPacket packet) {
        Services.NETWORK.sendPayloadToServer(packet);
    }

    /** Called on the client when the server announces blocks it is about to place. */
    public static void handleBuildAnimation(BuildAnimationS2CPacket packet) {
        io.github.watdafawx.shapewright.render.BuildAnimations.add(packet);
    }

    /** Called on the server when the history screen asks for the undo/redo lists. */
    public static void handleUndoHistory(ServerPlayer player, boolean editor) {
        UndoManager.Scope scope = editor ? UndoManager.Scope.EDITOR : UndoManager.Scope.BUILD;
        Services.NETWORK.sendPayloadToClient(player, new UndoHistoryS2CPacket(
                UndoManager.history(player, false, scope), UndoManager.history(player, true, scope)));
    }

    /** Called on the client when the undo/redo lists arrive. */
    public static void handleUndoHistoryList(UndoHistoryS2CPacket packet) {
        io.github.watdafawx.shapewright.screen.UndoHistoryScreen.receive(packet);
    }

    /**
     * Called on the server when a {@link QueryAE2CountC2SPacket} is received.
     * Queries the AE2 network and sends count + craftability back to the client.
     */
    public static void handleQueryAE2Count(QueryAE2CountC2SPacket packet, ServerPlayer player) {
        AE2Integration.NetworkInfo info = AE2Integration.queryNetworkInfo(player, packet.item());
        sendToClient(player, new SyncAE2CountS2CPacket(packet.item(), info.count(), info.craftable(), info.crafting()));
    }

    /**
     * Called on the client when a {@link SyncAE2CountS2CPacket} is received.
     * Stores count, craftability and in-flight crafting amount for the HUD and Materials screen.
     */
    public static void handleSyncAE2Count(SyncAE2CountS2CPacket packet) {
        AE2Integration.setCachedInfo(packet.item(), packet.count(), packet.craftable(), packet.crafting());
    }

    /** Called on the server when the Materials screen requests AE2 autocrafting for missing items. */
    public static void handleRequestAE2Craft(RequestAE2CraftC2SPacket packet, ServerPlayer player) {
        java.util.function.Consumer<java.util.List<AE2Integration.CraftResult>> reply = results -> {
            if (player.hasDisconnected()) return;
            // Counts first: once the screen has the results it offers to craft whatever still looks short
            for (AE2Integration.CraftResult r : results) {
                pushAE2Count(player, r.item());
            }
            Services.NETWORK.sendPayloadToClient(player, new AE2CraftResultS2CPacket(results, packet.restock()));
        };
        if (packet.restock()) AE2Integration.restock(player, packet.requests(), reply);
        else AE2Integration.requestCrafts(player, packet.requests(), reply);
    }

    /** Called on the client when the server reports the outcome of AE2 craft requests. */
    public static void handleAE2CraftResult(AE2CraftResultS2CPacket packet) {
        io.github.watdafawx.shapewright.screen.MaterialsScreen.receiveCraftResults(packet);
    }

    /** Called on the server when the Materials screen exports the missing blocks to a Create clipboard. */
    public static void handleWriteClipboard(WriteClipboardC2SPacket packet, ServerPlayer player) {
        io.github.watdafawx.shapewright.compat.create.CreateClipboard.write(player, packet.lines());
    }

    /** Called after the client selects a non-disabled build mode. */
    public static void handleBuildModeHint(ServerPlayer player) {
        BuildModeHintStorage.showIfNeeded(player);
    }

    /**
     * Called on the server when a {@link PlaceBuildModePacket} is received.
     */
    public static void handlePlaceBuildMode(PlaceBuildModePacket packet, ServerPlayer player) {
        SchematicLibrary.runAs(player.getUUID(), () -> placeBuildMode(packet, player));
    }

    private static void placeBuildMode(PlaceBuildModePacket packet, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        // An undo still being applied must be through before the world is read again
        if (BuildQueue.isRestoring(player.getUUID())) BuildQueue.finish(player.getUUID());
        BuildQueue.begin();

        // Run the full server pipeline: BuildMode → Modifiers → Constraints
        BlockSet blockSet = BuildPipeline.SERVER.runServerPipeline(
                packet.buildMode(), packet.firstPos(), packet.secondPos(), packet.thirdPos(),
                player, BuildPipeline.BuildState.PLACING,
                packet.fill(), packet.cubeFill(), packet.raisedEdge(), packet.circleStart(), 
                packet.shape(), packet.palette(), packet.protectTileEntities());

        if (blockSet == null) {
            Constants.LOG.warn("[Shapewright] Received PlaceBuildModePacket but mode {} returned no blocks", packet.buildMode());
            return;
        }

        // Sort by distance so the closest blocks are the ones placed when the inventory runs out (creative
        // never does, and sorting a huge build takes seconds)
        if (!player.isCreative()) blockSet.sortByDistance();

        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        ItemStack offHand = player.getItemInHand(InteractionHand.OFF_HAND);
        boolean creative = player.isCreative();

        BuildSettings.ReplaceMode replaceMode = packet.replaceMode();

        Map<BlockPos, UndoManager.BlockChange> undoChanges = new LinkedHashMap<>();
        // Per item, how many placed blocks were paid from the AE2 network (refunded there on undo)
        Map<Item, Integer> networkDebit = new HashMap<>();
        // Tool interactions and fluids are undone without moving block items
        boolean paidWithItems = true;

        // Shape the ground around a schematic first, so the build stands on natural-looking terrain
        ShapeParams shape = packet.shape();
        if (shape != null && shape.type() == ShapeType.SCHEMATIC && shape.getInt(TerrainBlender.ENABLED) == 1) {
            TerrainBlender.blend(player, level, blockSet.validPositions(), packet.firstPos().getY() - 1,
                    shape.getInt(TerrainBlender.MARGIN), undoChanges);
        }
        // Then empty its hollows of ground, so rooms and tunnels under the surface come out as designed
        if (shape != null && shape.type() == ShapeType.SCHEMATIC && shape.getInt(TerrainBlender.CLEAR) != 0) {
            var positions = blockSet.validPositions();
            int limit = ServerConfig.INSTANCE.getMaxBlocksPlaced(player, shape);
            // A shipped room can hold more space than one build may have blocks; what may be dug grows with what is built
            if (ThemedRooms.has(shape.schematic())) limit = Math.max(limit, 4 * positions.size());
            TerrainBlender.clearInside(player, level, positions,
                    shape.getInt(TerrainBlender.CLEAR) == TerrainBlender.CLEAR_DIG, limit, undoChanges);
        }

        int placed = 0;
        // Per-block items: from the Randomizer tool, the palette, or a shape's center block.
        // Blocks without their own item use the held block.
        boolean perBlockItems = held.getItem() instanceof RandomizerToolItem
                || blockSet.values().stream().anyMatch(e -> isBuildItem(e.item));
        // With the Drone Array on, a shape in survival is built over time, as its materials arrive
        ArrayBuild array = ArrayBuild.Holder.get();
        boolean plainBlock = held.getItem() instanceof BlockItem && held.getComponentsPatch().isEmpty();
        if (array != null && shape != null && array.active(player) && shape.getInt(ShapeType.SUPER_GLUE) != 1
                && (perBlockItems || plainBlock)) {
            Item fallback = plainBlock && BuildPipeline.isBuildTriggerItem(held) ? held.getItem() : null;
            array.start(player, level, arrayCells(packet, player, blockSet, fallback, offHand), packet.firstPos(), replaceMode);
            if (!undoChanges.isEmpty()) UndoManager.recordOperation(player, level.dimension(), undoChanges, networkDebit);
            return;
        }

        if (perBlockItems) {
            Item fallback = held.getItem() instanceof BlockItem && BuildPipeline.isBuildTriggerItem(held) ? held.getItem() : null;
            Map<Item, Integer> required = new LinkedHashMap<>();
            for (var mapEntry : blockSet.validEntries()) {
                if (!BuildSettings.canPlaceAt(level, mapEntry.getKey(), replaceMode, offHand)) continue;
                Item item = mapEntry.getValue().item != null ? mapEntry.getValue().item : fallback;
                if (isBuildItem(item)) required.merge(item, units(blockSet, mapEntry.getKey(), mapEntry.getValue()), Integer::sum);
            }

            Map<Item, Integer> available = new HashMap<>();
            Map<Item, Integer> inventoryCounts = new HashMap<>();
            Map<Item, Integer> networkExtracted = new HashMap<>();
            for (var requirement : required.entrySet()) {
                if (creative) {
                    available.put(requirement.getKey(), Integer.MAX_VALUE);
                } else {
                    int inventoryCount = InventoryHelper.findTotalItemsInInventory(player, requirement.getKey());
                    int networkNeeded = Math.max(0, requirement.getValue() - inventoryCount);
                    int fromNetwork = InventoryHelper.supplementFromNetwork(
                            player, requirement.getKey(), networkNeeded);
                    inventoryCounts.put(requirement.getKey(), inventoryCount);
                    networkExtracted.put(requirement.getKey(), fromNetwork);
                    available.put(requirement.getKey(), inventoryCount + fromNetwork);
                }
            }

            Map<Item, Integer> used = new HashMap<>();
            double yFrac = packet.hitLocation().y - Math.floor(packet.hitLocation().y);
            // Second halves last, so each knows whether its first half went down
            var ordered = new ArrayList<>(blockSet.validEntries());
            ordered.sort(Comparator.comparing(e -> secondHalfOf(blockSet, e.getKey(), e.getValue()) != null));
            for (var mapEntry : ordered) {
                BlockPos pos = mapEntry.getKey();
                BlockEntry entry = mapEntry.getValue();
                Item item = entry.item != null ? entry.item : fallback;
                if (!isBuildItem(item)) continue;
                BlockPos primary = secondHalfOf(blockSet, pos, entry);
                if (primary != null && !undoChanges.containsKey(primary)) continue;
                int units = units(blockSet, pos, entry);
                if (!creative && used.getOrDefault(item, 0) + units > available.getOrDefault(item, 0)) continue;
                if (!BuildSettings.canPlaceAt(level, pos, replaceMode, offHand)) continue;

                BlockState oldState = level.getBlockState(pos);
                if (!creative && !oldState.canBeReplaced()) {
                    ItemStack toolForDrops = ServerConfig.INSTANCE.survivalRequireTools
                            ? InventoryHelper.findCorrectTool(player, oldState)
                            : player.getMainHandItem();
                    var drops = Block.getDrops(oldState, level, pos, level.getBlockEntity(pos), player, toolForDrops);
                    for (ItemStack drop : drops) {
                        InventoryHelper.giveOrDropItems(player, drop);
                    }
                    if (ServerConfig.INSTANCE.survivalUseDurability) {
                        InventoryHelper.damageCorrectTool(player, oldState);
                    }
                }

                ItemStack placementStack = new ItemStack(item);
                Vec3 localHit = new Vec3(packet.hitLocation().x, pos.getY() + yFrac, packet.hitLocation().z);
                BlockHitResult serverHit = new BlockHitResult(localHit, packet.hitFace(), pos, false);
                BlockPlaceContext ctx = new OpenBlockPlaceContext(
                        level, player, InteractionHand.MAIN_HAND, placementStack, serverHit);
                BlockState state = entry.exactState && entry.blockState != null
                        ? entry.blockState // e.g. a schematic's saved block, facing included
                        : item instanceof BlockItem blockItem ? blockItem.getBlock().getStateForPlacement(ctx) : null;
                if (state == null && item instanceof BlockItem blockItem) state = blockItem.getBlock().defaultBlockState();
                if (state == null) continue; // a cable is only ever a saved block
                state = entry.applyTransforms(state);
                BlockState placedState = state;
                String camo = payCamo(player, creative, entry, placedState);
                CompoundTag oldData = UndoManager.snapshot(level, pos); // before the queue may run the change
                BuildQueue.submitPlacement(player, level, pos, placedState, () -> {
                    if (CableCompat.isCable(item)) {
                        CableCompat.place(level, pos, player, item);
                        return;
                    }
                    level.setBlock(pos, placedState, 3);
                    if (camo != null) FramedCompat.applyCamo(level, pos, camo);
                });
                recordChange(undoChanges, pos, new UndoManager.BlockChange(oldState, state, oldData, null,
                        CableCompat.isCable(item) ? item : FramedCompat.camoItem(camo)));
                used.merge(item, units, Integer::sum);
                placed++;
            }

            if (!creative) {
                // Every requirement is settled, including ones that ended up unused, so
                // unneeded network items go back to the network
                for (Item item : required.keySet()) {
                    int fromNetwork = InventoryHelper.settleBuild(player, item, inventoryCounts.get(item),
                            networkExtracted.get(item), used.getOrDefault(item, 0));
                    if (fromNetwork > 0) networkDebit.put(item, fromNetwork);
                }
            }
        } else if (held.getItem() instanceof BlockItem blockItem) {
            Item heldItem = held.getItem();
            // Components belong to this exact stack. Do not let a filled or otherwise
            // customised block borrow plain copies from the inventory/AE2 network,
            // because that would duplicate its data onto those copies.
            boolean hasStackData = !held.getComponentsPatch().isEmpty();

            // Determine how many blocks we can afford BEFORE placing any
            int available;
            int inventoryCount = 0;
            int ae2Extracted = 0;
            if (creative) {
                available = Integer.MAX_VALUE;
            } else if (hasStackData) {
                available = held.getCount();
            } else {
                inventoryCount = InventoryHelper.findTotalItemsInInventory(player, heldItem);
                int validCount = blockSet.validEntries().size();

                // Pre-extract from AE2 what exceeds inventory (digital — no ItemStack created).
                // settleBuild below returns whatever placement did not use.
                int neededFromNetwork = Math.max(0, validCount - inventoryCount);
                if (neededFromNetwork > 0) {
                    ae2Extracted = InventoryHelper.supplementFromNetwork(player, heldItem, neededFromNetwork);
                }
                available = inventoryCount + ae2Extracted;
            }

            double yFrac = packet.hitLocation().y - Math.floor(packet.hitLocation().y);
            for (var mapEntry : blockSet.validEntries()) {
                BlockPos pos = mapEntry.getKey();
                if (!creative && placed >= available) break;

                if (BuildSettings.canPlaceAt(level, pos, replaceMode, offHand)) {
                    BlockState oldState = level.getBlockState(pos);

                    // Survival: give drops and damage tools for displaced non-replaceable blocks
                    if (!creative && !oldState.canBeReplaced()) {
                        ItemStack toolForDrops = ServerConfig.INSTANCE.survivalRequireTools
                                ? InventoryHelper.findCorrectTool(player, oldState)
                                : player.getMainHandItem();
                        var drops = Block.getDrops(oldState, level, pos, level.getBlockEntity(pos),
                                player, toolForDrops);
                        for (ItemStack drop : drops) {
                            InventoryHelper.giveOrDropItems(player, drop);
                        }
                        if (ServerConfig.INSTANCE.survivalUseDurability) {
                            InventoryHelper.damageCorrectTool(player, oldState);
                        }
                    }

                    Vec3 localHit = new Vec3(packet.hitLocation().x, pos.getY() + yFrac, packet.hitLocation().z);
                    BlockHitResult serverHit = new BlockHitResult(localHit, packet.hitFace(), pos, false);
                    BlockPlaceContext ctx = new OpenBlockPlaceContext(level, player, InteractionHand.MAIN_HAND, held, serverHit);
                    BlockState state = blockItem.getBlock().getStateForPlacement(ctx);
                    if (state == null) state = blockItem.getBlock().defaultBlockState();
                    BlockEntry entry = blockSet.get(pos);
                    if (entry != null) {
                        state = entry.applyTransforms(state);
                    }
                    BlockState placedState = state;
                    ItemStack placedFrom = held.copyWithCount(1); // the held stack shrinks before a queued step runs
                    String camo = entry != null ? payCamo(player, creative, entry, placedState) : null;
                    CompoundTag oldData = UndoManager.snapshot(level, pos); // before the queue may run the change
                    BuildQueue.submitPlacement(player, level, pos, placedState, () -> {
                        level.setBlock(pos, placedState, 3);
                        transferBlockItemData(level, player, pos, placedFrom);
                        if (camo != null) FramedCompat.applyCamo(level, pos, camo);
                    });
                    recordChange(undoChanges, pos, new UndoManager.BlockChange(oldState, state, oldData, null, FramedCompat.camoItem(camo)));
                    placed++;
                }
            }

            if (!creative) {
                if (hasStackData) {
                    held.shrink(placed);
                } else {
                    // Pay from inventory first; unused network items go back to the network
                    int fromNetwork = InventoryHelper.settleBuild(player, heldItem, inventoryCount, ae2Extracted, placed);
                    if (fromNetwork > 0) networkDebit.put(heldItem, fromNetwork);
                    // Restock held stack from AE2 network (e.g. top-up from 4 → 64, or refill an emptied hand)
                    if (placed > 0) InventoryHelper.restockFromNetwork(player, heldItem);
                }
            }
        } else if (held.getItem() instanceof BucketItem bucketItem) {
            paidWithItems = false;
            var fluid = ((BucketItemAccessor) bucketItem).shapewright$getFluid();
            if (!fluid.isSame(Fluids.EMPTY)) {
                BlockState fluidState = fluid.defaultFluidState().createLegacyBlock();
                int maxPlace = creative ? Integer.MAX_VALUE : 1;
                for (var mapEntry : blockSet.validEntries()) {
                    BlockPos pos = mapEntry.getKey();
                    if (placed >= maxPlace) break;
                    if (BuildSettings.canPlaceAt(level, pos, replaceMode, offHand)) {
                        BlockState oldState = level.getBlockState(pos);

                        // Survival: give drops and damage tools for displaced non-replaceable blocks
                        if (!creative && !oldState.canBeReplaced()) {
                            ItemStack toolForDrops = ServerConfig.INSTANCE.survivalRequireTools
                                    ? InventoryHelper.findCorrectTool(player, oldState)
                                    : player.getMainHandItem();
                            var drops = Block.getDrops(oldState, level, pos, level.getBlockEntity(pos),
                                    player, toolForDrops);
                            for (ItemStack drop : drops) {
                                InventoryHelper.giveOrDropItems(player, drop);
                            }
                            if (ServerConfig.INSTANCE.survivalUseDurability) {
                                InventoryHelper.damageCorrectTool(player, oldState);
                            }
                        }

                        UndoManager.BlockChange fluidChange = UndoManager.BlockChange.of(level, pos, oldState, fluidState);
                        BuildQueue.submit(player, () -> level.setBlock(pos, fluidState, 3));
                        recordChange(undoChanges, pos, fluidChange);
                        placed++;
                    }
                }
                if (!creative && placed > 0) {
                    player.setItemInHand(InteractionHand.MAIN_HAND,
                            new ItemStack(net.minecraft.world.item.Items.BUCKET));
                }
            }
        } else if (held.getItem() instanceof DiggerItem) {
            paidWithItems = false;
            // Tool interactions: axe strips logs, shovel makes paths, hoe tills dirt, etc.
            // Calls useOn for each position — works for vanilla and modded tools.
            net.minecraft.world.level.Level worldLevel = level;
            for (var mapEntry : blockSet.validEntries()) {
                BlockPos pos = mapEntry.getKey();
                BlockState oldState = level.getBlockState(pos);

                Vec3 localHit = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
                BlockHitResult serverHit = new BlockHitResult(localHit, packet.hitFace(), pos, false);
                UseOnContext useCtx = new OpenUseOnContext(worldLevel, player, InteractionHand.MAIN_HAND, held, serverHit);
                var result = held.getItem().useOn(useCtx);
                if (result.consumesAction()) {
                    BlockState newState = level.getBlockState(pos);
                    if (!oldState.equals(newState)) {
                        recordChange(undoChanges, pos, new UndoManager.BlockChange(oldState, newState));
                        placed++;
                    }
                }
                // Stop if tool breaks
                if (held.isEmpty()) break;
            }
        } else {
            return;
        }

        if (!undoChanges.isEmpty()) {
            // Glue exactly the blocks that were placed, when the shape asks for it
            if (paidWithItems && packet.shape() != null && packet.shape().getInt(ShapeType.SUPER_GLUE) == 1) {
                // Queued last, so it runs once every block of a gradual build is in place
                Set<BlockPos> toGlue = new HashSet<>(undoChanges.keySet());
                // The bearing stays outside the glue, or it would turn with the shape
                toGlue.removeIf(pos -> CreateGlue.isBearing(undoChanges.get(pos).newState()));
                BuildQueue.submit(player, () -> CreateGlue.glue(player, level, toGlue));
            }
            BuildQueue.layerNewest(player.getUUID(), packet.firstPos());
            if (paidWithItems) {
                UndoManager.recordOperation(player, level.dimension(), undoChanges, networkDebit);
            } else {
                UndoManager.recordFreeOperation(player, level.dimension(), undoChanges);
            }
            PlacedBlockTracker.trackAll(player.getUUID(), level.dimension(), undoChanges.keySet());
        }
        networkDebit.keySet().forEach(item -> pushAE2Count(player, item));
    }

    /** Sends the player's current network count + crafting state for {@code item}, so UI does not show stale numbers. */
    private static void pushAE2Count(ServerPlayer player, Item item) {
        if (item == net.minecraft.world.item.Items.AIR || !AE2Integration.hasLinkedTerminal(player)) return;
        AE2Integration.NetworkInfo info = AE2Integration.queryNetworkInfo(player, item);
        sendToClient(player, new SyncAE2CountS2CPacket(item, info.count(), info.craftable(), info.crafting()));
    }

    /** How many of its item a position takes: two for a double slab, nothing for a second half built with its first. */
    private static int units(BlockSet blocks, BlockPos pos, BlockEntry entry) {
        if (secondHalfOf(blocks, pos, entry) != null) return 0;
        return entry.exactState && entry.blockState != null ? Math.max(1, Materials.cost(entry.blockState)) : 1;
    }

    /** For a saved upper door half or bed head whose first half is in the build too, where that is. */
    private static @Nullable BlockPos secondHalfOf(BlockSet blocks, BlockPos pos, BlockEntry entry) {
        if (!entry.exactState || entry.blockState == null) return null;
        BlockPos primary = ArrayBuild.primaryOf(pos, entry.blockState);
        if (primary == null) return null;
        BlockEntry first = blocks.get(primary);
        return first != null && first.isValid() ? primary : null;
    }

    /** The shape's positions as a Drone Array job takes them. */
    private static List<ArrayBuild.Cell> arrayCells(PlaceBuildModePacket packet, ServerPlayer player, BlockSet blockSet,
                                                    @Nullable Item fallback, ItemStack offHand) {
        ServerLevel level = player.serverLevel();
        double yFrac = packet.hitLocation().y - Math.floor(packet.hitLocation().y);
        List<ArrayBuild.Cell> cells = new ArrayList<>();
        for (var mapEntry : blockSet.validEntries()) {
            BlockPos pos = mapEntry.getKey();
            BlockEntry entry = mapEntry.getValue();
            Item item = entry.item != null ? entry.item : fallback;
            if (item == null || !isBuildItem(item) || !BuildSettings.canPlaceAt(level, pos, packet.replaceMode(), offHand)) continue;
            BlockState state = entry.exactState && entry.blockState != null ? entry.blockState : null;
            if (state == null && item instanceof BlockItem blockItem) {
                Vec3 localHit = new Vec3(packet.hitLocation().x, pos.getY() + yFrac, packet.hitLocation().z);
                state = blockItem.getBlock().getStateForPlacement(new OpenBlockPlaceContext(level, player,
                        InteractionHand.MAIN_HAND, new ItemStack(item), new BlockHitResult(localHit, packet.hitFace(), pos, false)));
                if (state == null) state = blockItem.getBlock().defaultBlockState();
            }
            if (state == null) continue;
            cells.add(new ArrayBuild.Cell(pos.immutable(), entry.applyTransforms(state), item, entry.camo));
        }
        return cells;
    }

    /** What a position can be built with: a block's item, or an AE2 cable. */
    private static boolean isBuildItem(Item item) {
        return item instanceof BlockItem || CableCompat.isCable(item);
    }

    /**
     * The camo to apply to the framed block this entry places, or null for none. In survival the camo block
     * is taken from the inventory, one per framed block; without one, the block goes down plain.
     */
    private static String payCamo(ServerPlayer player, boolean creative, BlockEntry entry, BlockState placed) {
        String camo = entry.camo;
        if (camo == null || camo.isEmpty() || !FramedCompat.isFramed(placed)) return null;
        Item camoItem = FramedCompat.camoItem(camo);
        if (camoItem == null) return null;
        if (!creative && InventoryHelper.consumeItems(player, camoItem, 1) < 1) return null;
        return camo;
    }

    /** Records a change, keeping an earlier "before" for the same block (terrain blending ran first). */
    private static void recordChange(Map<BlockPos, UndoManager.BlockChange> changes, BlockPos pos, UndoManager.BlockChange change) {
        changes.merge(pos.immutable(), change, (first, next) -> new UndoManager.BlockChange(first.oldState(), next.newState(), first.oldData(), next.newData(), next.with()));
    }

    /**
     * Mirrors the block-entity part of {@link BlockItem#place(BlockPlaceContext)}.
     *
     * <p>The build pipeline intentionally sets the block directly so a modifier can
     * control the exact target position and transformed state. Direct placement skips
     * vanilla's item-to-block-entity transfer, however, which would otherwise erase
     * contents such as a filled shulker box or data stored by another mod.</p>
     */
    private static void transferBlockItemData(ServerLevel level, ServerPlayer player,
                                              BlockPos pos, ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return;

        BlockState placedState = level.getBlockState(pos);
        if (!placedState.is(blockItem.getBlock())) return;

        BlockItem.updateCustomBlockEntityTag(level, player, pos, stack);
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity != null) {
            blockEntity.applyComponentsFromItemStack(stack);
            blockEntity.setChanged();
        }
        placedState.getBlock().setPlacedBy(level, pos, placedState, player, stack);
    }

    /**
     * Called on the server when a {@link BreakBuildModePacket} is received.
     */
    public static void handleBreakBuildMode(BreakBuildModePacket packet, ServerPlayer player) {
        SchematicLibrary.runAs(player.getUUID(), () -> breakBuildMode(packet, player));
    }

    private static void breakBuildMode(BreakBuildModePacket packet, ServerPlayer player) {
        boolean creative = player.isCreative();

        // Enforce survivalAllowBreaking (early exit before running pipeline)
        if (!creative && !ServerConfig.INSTANCE.survivalAllowBreaking) {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.breaking_disabled"), HudMessageS2CPacket.Tone.BAD);
            return;
        }

        ServerLevel level = player.serverLevel();
        if (BuildQueue.isRestoring(player.getUUID())) BuildQueue.finish(player.getUUID());
        BuildQueue.begin();

        // Run the full server pipeline: BuildMode → Modifiers → Constraints
        BlockSet blockSet = BuildPipeline.SERVER.runServerPipeline(
                packet.buildMode(), packet.firstPos(), packet.secondPos(), packet.thirdPos(),
                player, BuildPipeline.BuildState.BREAKING,
                packet.fill(), packet.cubeFill(), packet.raisedEdge(), packet.circleStart(),
                packet.shape(), null, packet.protectTileEntities());

        if (blockSet == null) {
            Constants.LOG.warn("[Shapewright] Received BreakBuildModePacket but mode {} returned no blocks", packet.buildMode());
            return;
        }

        Map<BlockPos, UndoManager.BlockChange> undoChanges = new LinkedHashMap<>();
        BlockState airState = Blocks.AIR.defaultBlockState();

        int broken = 0;
        for (var mapEntry : blockSet.validEntries()) {
            BlockPos pos = mapEntry.getKey();
            BlockState oldState = level.getBlockState(pos);
            if (oldState.isAir()) continue;
            UndoManager.BlockChange breakChange = UndoManager.BlockChange.of(level, pos, oldState, airState);

            if (!creative) {

                // Use the correct tool from inventory for drop calculation (enchantments matter)
                ItemStack toolForDrops = ServerConfig.INSTANCE.survivalRequireTools
                        ? InventoryHelper.findCorrectTool(player, oldState)
                        : player.getMainHandItem();
                var drops = Block.getDrops(oldState, level, pos, level.getBlockEntity(pos),
                        player, toolForDrops);
                for (ItemStack drop : drops) {
                    InventoryHelper.giveOrDropItems(player, drop);
                }
                // Use tool durability if enabled
                if (ServerConfig.INSTANCE.survivalUseDurability) {
                    InventoryHelper.damageCorrectTool(player, oldState);
                }
                BuildQueue.submit(player, () -> level.setBlock(pos, airState, 3));
            } else {
                BuildQueue.submit(player, () -> level.destroyBlock(pos, false, player));
            }
            recordChange(undoChanges, pos, breakChange);
            broken++;
        }

        if (!undoChanges.isEmpty()) {
            UndoManager.recordOperation(player, level.dimension(), undoChanges, Map.of());
        }
    }

    /**
     * Called on the server when an {@link UndoPacket} is received.
     */
    public static void handleUndo(ServerPlayer player) {
        handleUndo(player, 1);
    }

    /** Undoes the last {@code steps} operations (the history screen can go back several at once). */
    public static void handleUndo(ServerPlayer player, int steps) {
        handleUndo(player, steps, UndoManager.Scope.ANY);
    }

    public static void handleUndo(ServerPlayer player, int steps, UndoManager.Scope scope) {
        if (BuildQueue.isRestoring(player.getUUID())) {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.still_undoing"), HudMessageS2CPacket.Tone.QUIET);
            return;
        }
        if (scope != UndoManager.Scope.BUILD
                && io.github.watdafawx.shapewright.editor.server.EditorServer.cancelUnstarted(player)) return;
        // A build in progress: when undoing it moves no items, what is left is simply dropped; otherwise it
        // finishes first, so every block paid for is there to be refunded
        // Only what is newest in the queue may be dropped, so it has to be of the history being undone
        boolean dropped = UndoManager.nextUndoIsFree(player, scope) && (scope == UndoManager.Scope.ANY
                || BuildQueue.newestIsBulk(player.getUUID()) == (scope == UndoManager.Scope.EDITOR));
        if (dropped) BuildQueue.abandonNewest(player.getUUID());
        else BuildQueue.finish(player.getUUID());
        int count = -1;
        for (int i = 0; i < Math.clamp(steps, 1, 64); i++) {
            BuildQueue.begin();
            int restored = UndoManager.undo(player, scope);
            if (restored < 0) break;
            count = Math.max(count, 0) + restored;
            if (BuildQueue.isRestoring(player.getUUID())) break; // a big one is spread over ticks
        }
        pushAE2Count(player, player.getMainHandItem().getItem());
        if (count >= 0) {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.undo", count), HudMessageS2CPacket.Tone.GOOD);
        } else {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.nothing_to_undo"), HudMessageS2CPacket.Tone.PLAIN);
        }
    }

    /**
     * Called on the server when a {@link RedoPacket} is received.
     */
    public static void handleRedo(ServerPlayer player) {
        handleRedo(player, 1);
    }

    /** Redoes the next {@code steps} undone operations. */
    public static void handleRedo(ServerPlayer player, int steps) {
        handleRedo(player, steps, UndoManager.Scope.ANY);
    }

    public static void handleRedo(ServerPlayer player, int steps, UndoManager.Scope scope) {
        if (BuildQueue.isRestoring(player.getUUID())) {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.still_undoing"), HudMessageS2CPacket.Tone.QUIET);
            return;
        }
        BuildQueue.finish(player.getUUID());
        int count = -1;
        for (int i = 0; i < Math.clamp(steps, 1, 64); i++) {
            BuildQueue.begin();
            int restored = UndoManager.redo(player, scope);
            if (restored < 0) break;
            count = Math.max(count, 0) + restored;
            if (BuildQueue.isRestoring(player.getUUID())) break; // a big one is spread over ticks
        }
        pushAE2Count(player, player.getMainHandItem().getItem());
        if (count >= 0) {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.redo", count), HudMessageS2CPacket.Tone.GOOD);
        } else {
            HudMessageS2CPacket.send(player, Component.translatable("shapewright.message.nothing_to_redo"), HudMessageS2CPacket.Tone.PLAIN);
        }
    }

    /**
     * Called on the server when an {@link UpdateModifiersC2SPacket} is received.
     */
    public static void handleUpdateModifiers(UpdateModifiersC2SPacket packet, ServerPlayer player) {
        List<IModifier> modifiers = ModifierSerializer.deserialize(packet.json());
        ModifierServerStorage.setModifiers(player.getUUID(), modifiers);
        ModifierServerStorage.savePlayer(player.server, player.getUUID());
        // Echo back to client as confirmation
        sendToClient(player, new SyncModifiersS2CPacket(
                ModifierServerStorage.serializePlayer(player.getUUID())));
    }

    /**
     * Called on the client when a {@link SyncModifiersS2CPacket} is received.
     * Replaces the client-side modifier list with the server's authoritative copy.
     */
    public static void handleSyncModifiers(SyncModifiersS2CPacket packet) {
        List<IModifier> modifiers = ModifierSerializer.deserialize(packet.json());
        ModifierSystem.CLIENT.clearModifiers();
        for (IModifier m : modifiers) {
            ModifierSystem.CLIENT.addModifier(m);
        }
    }

    /**
     * Called on the server when an {@link UpdateServerConfigC2SPacket} is received.
     * Only operators (permission level 2+) may update the config.
     */
    public static void handleUpdateServerConfig(UpdateServerConfigC2SPacket packet, ServerPlayer player) {
        if (!player.hasPermissions(2)) {
            player.displayClientMessage(
                    Component.translatable("shapewright.message.not_operator"), false);
            return;
        }
        ServerConfig incoming = ServerConfig.fromJson(packet.json());
        ServerConfig.INSTANCE.copyFrom(incoming);
        ServerConfigStorage.save(player.server);

        // Broadcast updated config to all connected players
        String json = ServerConfig.INSTANCE.toJson();
        for (ServerPlayer p : player.server.getPlayerList().getPlayers()) {
            sendToClient(p, new SyncServerConfigS2CPacket(json));
        }
    }

    /**
     * Called on the client when a {@link SyncServerConfigS2CPacket} is received.
     */
    public static void handleSyncServerConfig(SyncServerConfigS2CPacket packet) {
        ServerConfig incoming = ServerConfig.fromJson(packet.json());
        ServerConfig.INSTANCE.copyFrom(incoming);
    }


    /** Exposes the protected {@link BlockPlaceContext} constructor for server-side use. */
    private static final class OpenBlockPlaceContext extends BlockPlaceContext {
        OpenBlockPlaceContext(net.minecraft.world.level.Level level, net.minecraft.world.entity.player.Player player,
                              InteractionHand hand, ItemStack stack, BlockHitResult hit) {
            super(level, player, hand, stack, hit);
        }
    }

    /** Exposes the protected {@link UseOnContext} constructor for server-side use. */
    private static final class OpenUseOnContext extends UseOnContext {
        OpenUseOnContext(net.minecraft.world.level.Level level, net.minecraft.world.entity.player.Player player,
                         InteractionHand hand, ItemStack stack, BlockHitResult hit) {
            super(level, player, hand, stack, hit);
        }
    }
}
