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
 * The Architect's Wand: moves a station's schematic from out in the world, the way Shapewright moves an anchored shape.
 * <ul>
 *   <li>Sneak + use on a station: link the wand to it. Reaching {@code useOn} means no claim mod refused the click,
 *       so this also grants the station session (see {@link StationSessions}).</li>
 *   <li>Held and linked: the schematic shows as ghost blocks with Shapewright's tool bar (Move, Up/Down, Position,
 *       Rotate); see {@code drones.client.WandControls}, which sends each change to the server.</li>
 *   <li>Use (not sneaking): with Position, put the schematic where you look; otherwise open the linked station.</li>
 * </ul>
 * The link is stored on the item. The server clamps the offset to its range ({@code range.maxOffsetHorizontal /
 * maxOffsetVertical}) and the wand only works within {@code range.maxWandDistance} of its station.
 */
public class ArchitectsWandItem extends Item {

    /** Set on the client: a right-click that isn't a link. Returns whether it was used. */
    public static volatile java.util.function.BooleanSupplier clientUse = () -> false;

    public ArchitectsWandItem(Item.Properties properties) {
        super(properties.rarity(Rarity.UNCOMMON).stacksTo(1).fireResistant());
    }

    /** The station this wand is linked to, or null. */
    @org.jetbrains.annotations.Nullable
    public static BlockPos linkedStation(ItemStack stack) {
        if (!(stack.getItem() instanceof ArchitectsWandItem)) return null;
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.contains("LinkedX") ? new BlockPos(tag.getInt("LinkedX"), tag.getInt("LinkedY"), tag.getInt("LinkedZ")) : null;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.literal("Sneak + right-click a Drone Station: ").withStyle(ChatFormatting.AQUA)
            .append(Component.literal("link").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal("Hold it: ").withStyle(ChatFormatting.AQUA)
            .append(Component.literal("the schematic shows, with Shapewright's tool bar").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal("Menu key + scroll / Ctrl + scroll: ").withStyle(ChatFormatting.AQUA)
            .append(Component.literal("pick a tool / use it").withStyle(ChatFormatting.GRAY)));
        tooltip.add(Component.literal("Right-click: ").withStyle(ChatFormatting.AQUA)
            .append(Component.literal("Alt + right-click opens station with any tool").withStyle(ChatFormatting.GRAY)));
        if (io.github.watdafawx.shapewright.drones.init.DroneItems.ARRAY != null && linkedStation(stack) == null)
            tooltip.add(Component.translatable("shapewright.array.shortcut").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal(" "));
        BlockPos linked = linkedStation(stack);
        tooltip.add(linked != null
            ? Component.literal("Linked Station: [" + linked.toShortString() + "]").withStyle(ChatFormatting.GREEN)
            : Component.literal("Not linked to any station.").withStyle(ChatFormatting.RED));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        BlockPos clickedPos = context.getClickedPos();
        boolean link = player != null && player.isShiftKeyDown() && level.getBlockEntity(clickedPos) instanceof DroneStationBlockEntity;
        if (level.isClientSide()) {
            if (link) return InteractionResult.SUCCESS; // the server links
            return player != null && !player.isShiftKeyDown() && clientUse.getAsBoolean() ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        if (!link) return InteractionResult.PASS;
        if (!level.mayInteract(player, clickedPos)) {
            player.sendSystemMessage(Component.literal("You can't link to a station here.").withStyle(ChatFormatting.RED));
            return InteractionResult.FAIL;
        }
        // Reaching useOn means no claim mod cancelled this click on the station: that's the session.
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            StationSessions.grant(serverPlayer, clickedPos);
        }
        ItemStack stack = context.getItemInHand();
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        tag.putInt("LinkedX", clickedPos.getX());
        tag.putInt("LinkedY", clickedPos.getY());
        tag.putInt("LinkedZ", clickedPos.getZ());
        tag.remove("AnchorX"); // from the old two-click moving
        tag.remove("AnchorY");
        tag.remove("AnchorZ");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        player.displayClientMessage(Component.literal("Wand linked to the Drone Station. Hold it to move the schematic."), true);
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        // Unlinked and sneaking: pause or resume the Drone Array's build
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer && player.isShiftKeyDown()
                && linkedStation(stack) == null && io.github.watdafawx.shapewright.drones.init.DroneItems.ARRAY != null
                && io.github.watdafawx.shapewright.drones.array.ArrayJobs.togglePause(serverPlayer)) {
            return InteractionResultHolder.success(stack);
        }
        if (level.isClientSide() && !player.isShiftKeyDown() && clientUse.getAsBoolean()) {
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.pass(stack);
    }
}
