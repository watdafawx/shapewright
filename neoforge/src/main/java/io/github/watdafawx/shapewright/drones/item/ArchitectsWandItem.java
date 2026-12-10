package io.github.watdafawx.shapewright.drones.item;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.security.StationAccess;
import io.github.watdafawx.shapewright.drones.security.StationSessions;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.nbt.CompoundTag;

import java.util.List;

/**
 * The Architect's Wand: lines up a station's schematic from out in the world, without opening the screen.
 * <ul>
 *   <li>Sneak + use on a station: link the wand to it. Reaching {@code useOn} means no claim mod refused the click,
 *       so this also grants the station session (see {@link StationSessions}).</li>
 *   <li>Use on a block, then on another: move the schematic by the difference (anchor to destination).</li>
 *   <li>Use in the air: rotate the schematic 90 degrees. Sneak + use on a block: forget the anchor.</li>
 * </ul>
 * Everything runs on the server. The link and anchor are stored on the item; the offset is clamped to the server
 * config range ({@code range.maxOffsetHorizontal / maxOffsetVertical}) and the wand only works within
 * {@code range.maxWandDistance} of its station.
 */
public class ArchitectsWandItem extends Item {
    
    public ArchitectsWandItem(Item.Properties properties) {
        super(properties.rarity(Rarity.UNCOMMON).stacksTo(1).fireResistant());
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        
        tooltip.add(Component.literal("Architect's Wand Controls:").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        tooltip.add(Component.literal(" Shift+Right-Click Station: ").withStyle(ChatFormatting.AQUA).append(Component.literal("Link Wand").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal(" Right-Click Block 2x: ").withStyle(ChatFormatting.AQUA).append(Component.literal("Move Blueprint (Anchor \u2192 Dest)").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal(" Right-Click Air: ").withStyle(ChatFormatting.AQUA).append(Component.literal("Rotate 90\u00B0").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal(" Shift+Right-Click Block: ").withStyle(ChatFormatting.AQUA).append(Component.literal("Clear Anchor").withStyle(ChatFormatting.GRAY)));

        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = data.copyTag();
        
        tooltip.add(Component.literal(" ")); // Spacer
        
        if (tag.contains("LinkedX")) {
            int x = tag.getInt("LinkedX");
            int y = tag.getInt("LinkedY");
            int z = tag.getInt("LinkedZ");
            tooltip.add(Component.literal("Linked Station: [" + x + ", " + y + ", " + z + "]").withStyle(ChatFormatting.GREEN));
            
            if (tag.contains("AnchorX")) {
                int ax = tag.getInt("AnchorX");
                int ay = tag.getInt("AnchorY");
                int az = tag.getInt("AnchorZ");
                tooltip.add(Component.literal("Active Anchor: [" + ax + ", " + ay + ", " + az + "]").withStyle(ChatFormatting.YELLOW));
            }
        } else {
            tooltip.add(Component.literal("Not linked to any station.").withStyle(ChatFormatting.RED));
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide()) return InteractionResult.SUCCESS;

        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        BlockPos clickedPos = context.getClickedPos();
        BlockEntity be = level.getBlockEntity(clickedPos);

        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = data.copyTag();

        if (be instanceof DroneStationBlockEntity) {
            if (player != null && player.isShiftKeyDown()) {
                if (!level.mayInteract(player, clickedPos)) {
                    player.sendSystemMessage(Component.literal("You can't link to a station here.").withStyle(ChatFormatting.RED));
                    return InteractionResult.FAIL;
                }
                // Reaching useOn means no claim mod cancelled this click on the station: that's the session.
                if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                    StationSessions.grant(serverPlayer, clickedPos);
                }
                tag.putInt("LinkedX", clickedPos.getX());
                tag.putInt("LinkedY", clickedPos.getY());
                tag.putInt("LinkedZ", clickedPos.getZ());
                tag.remove("AnchorX");
                tag.remove("AnchorY");
                tag.remove("AnchorZ");
                
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                player.sendSystemMessage(Component.literal("Wand linked to Drone Station."));
                return InteractionResult.SUCCESS;
            }
        }

        if (tag.contains("LinkedX") && player != null) {
            BlockPos stationPos = new BlockPos(
                tag.getInt("LinkedX"), 
                tag.getInt("LinkedY"), 
                tag.getInt("LinkedZ")
            );
            
            if (level.isLoaded(stationPos)) {
                BlockEntity linkedBe = level.getBlockEntity(stationPos);
                if (linkedBe instanceof DroneStationBlockEntity station) {
                    if (!canControl(level, player, stationPos, station)) return InteractionResult.FAIL;
                    
                    if (player.isShiftKeyDown() && tag.contains("AnchorX")) {
                        tag.remove("AnchorX");
                        tag.remove("AnchorY");
                        tag.remove("AnchorZ");
                        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                        player.sendSystemMessage(Component.literal("Anchor cleared."));
                        return InteractionResult.SUCCESS;
                    }
                    
                    if (!player.isShiftKeyDown()) {
                        if (tag.contains("AnchorX")) {
                            int anchorX = tag.getInt("AnchorX");
                            int anchorY = tag.getInt("AnchorY");
                            int anchorZ = tag.getInt("AnchorZ");
                            
                            int dx = clickedPos.getX() - anchorX;
                            int dy = clickedPos.getY() - anchorY;
                            int dz = clickedPos.getZ() - anchorZ;
                            
                            BlockPos requested = station.getPreviewOffset().offset(dx, dy, dz);
                            station.setPreviewOffset(requested);
                            
                            tag.remove("AnchorX");
                            tag.remove("AnchorY");
                            tag.remove("AnchorZ");
                            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                            
                            player.sendSystemMessage(Component.literal("Blueprint shifted by [" + dx + ", " + dy + ", " + dz + "]"));
                            player.sendSystemMessage(Component.literal("New Offset: " + station.getPreviewOffset().toShortString()));
                            if (!station.getPreviewOffset().equals(requested)) {
                                player.sendSystemMessage(Component.literal("Limited to " + StationConfig.maxOffsetHorizontal() + " blocks sideways and "
                                    + StationConfig.maxOffsetVertical() + " up or down from the station.").withStyle(ChatFormatting.YELLOW));
                            }
                        } else {
                            tag.putInt("AnchorX", clickedPos.getX());
                            tag.putInt("AnchorY", clickedPos.getY());
                            tag.putInt("AnchorZ", clickedPos.getZ());
                            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                            
                            player.sendSystemMessage(Component.literal("Anchor set at " + clickedPos.toShortString() + ". Click a destination block to move blueprint."));
                        }
                        return InteractionResult.SUCCESS;
                    }
                }
            }
        }
        return InteractionResult.PASS;
    }

    /** Server-side checks before the wand may change a station: range, permission there, and not mid-build. */
    private static boolean canControl(Level level, Player player, BlockPos stationPos, DroneStationBlockEntity station) {
        double max = StationConfig.maxWandDistance();
        if (player.distanceToSqr(stationPos.getX() + 0.5, stationPos.getY() + 0.5, stationPos.getZ() + 0.5) > max * max) {
            player.sendSystemMessage(Component.literal("Too far from the linked station.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer && !StationSessions.has(serverPlayer, stationPos)) {
            player.sendSystemMessage(Component.literal("Sneak + right-click the station to re-link the wand.").withStyle(ChatFormatting.YELLOW));
            return false;
        }
        if (!level.mayInteract(player, stationPos)
                || (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer && !StationAccess.canUse(serverPlayer, station))) {
            player.sendSystemMessage(Component.literal("You don't have permission to use that station.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (station.isBuilding) {
            player.sendSystemMessage(Component.literal("Can't move the blueprint while the station is building.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (station.isPaused()) {
            player.sendSystemMessage(Component.literal("That build is paused. Resume it or cancel it before moving the blueprint.").withStyle(ChatFormatting.RED));
            return false;
        }
        return true;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) return InteractionResultHolder.success(stack);

        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = data.copyTag();
        if (tag.contains("LinkedX")) {
            BlockPos stationPos = new BlockPos(
                tag.getInt("LinkedX"), 
                tag.getInt("LinkedY"), 
                tag.getInt("LinkedZ")
            );
            if (level.isLoaded(stationPos)) {
                BlockEntity linkedBe = level.getBlockEntity(stationPos);
                if (linkedBe instanceof DroneStationBlockEntity station) {
                    if (!canControl(level, player, stationPos, station)) return InteractionResultHolder.fail(stack);
                    Rotation currentRot = station.getPreviewRotation();
                    Rotation nextRot = switch (currentRot) {
                        case NONE -> Rotation.CLOCKWISE_90;
                        case CLOCKWISE_90 -> Rotation.CLOCKWISE_180;
                        case CLOCKWISE_180 -> Rotation.COUNTERCLOCKWISE_90;
                        case COUNTERCLOCKWISE_90 -> Rotation.NONE;
                    };
                    station.setPreviewRotation(nextRot);
                    player.sendSystemMessage(Component.literal("Blueprint Rotated: " + nextRot.name()));
                    return InteractionResultHolder.success(stack);
                }
            }
        }
        return InteractionResultHolder.pass(stack);
    }
}