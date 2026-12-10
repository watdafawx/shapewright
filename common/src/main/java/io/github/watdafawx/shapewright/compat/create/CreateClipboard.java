package io.github.watdafawx.shapewright.compat.create;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Writes a list of materials onto a Create clipboard, the way the schematic cannon's checklist looks.
 * Create is not a dependency: the clipboard's data is built through the codec Create registers.
 * <p>
 * Only an empty clipboard or one written from here is ever used, so the player's own notes stay.
 */
public final class CreateClipboard {

    private static final ResourceLocation ITEM = ResourceLocation.fromNamespaceAndPath("create", "clipboard");
    private static final ResourceLocation CONTENT = ResourceLocation.fromNamespaceAndPath("create", "clipboard_content");
    private static final String MARK = "shapewright_materials";
    private static final int ENTRIES_PER_PAGE = 7;

    public record Line(Item item, int count) {}

    private CreateClipboard() {}

    public static boolean isAvailable() {
        return BuiltInRegistries.ITEM.containsKey(ITEM) && BuiltInRegistries.DATA_COMPONENT_TYPE.containsKey(CONTENT);
    }

    /**
     * Inventory slot of the clipboard to write on: one written from here before, else an empty one.
     *
     * @return -1 when the player has neither
     */
    public static int findSlot(Player player) {
        if (!isAvailable()) return -1;
        Inventory inventory = player.getInventory();
        int empty = -1;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(ITEM)) continue;
            if (isOurs(stack)) return i;
            if (empty < 0 && isBlank(stack)) empty = i;
        }
        return empty;
    }

    private static boolean isOurs(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(MARK);
    }

    private static boolean isBlank(ItemStack stack) {
        DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(CONTENT);
        return type != null && !stack.has(type);
    }

    /** Server side. In creative a clipboard is handed out when there is none to write on. */
    public static boolean write(ServerPlayer player, List<Line> lines) {
        if (!isAvailable() || lines.isEmpty()) return false;
        int slot = findSlot(player);
        ItemStack stack;
        if (slot >= 0) {
            stack = player.getInventory().getItem(slot).copy();
        } else if (player.isCreative()) {
            stack = new ItemStack(BuiltInRegistries.ITEM.get(ITEM));
        } else {
            return false;
        }

        RegistryOps<Tag> ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(CONTENT);
        if (type == null || !setContent(stack, type, content(ops, lines), ops)) return false;
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable("shapewright.clipboard.name")
                .setStyle(Style.EMPTY.withItalic(false)));
        CompoundTag mark = new CompoundTag();
        mark.putBoolean(MARK, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));

        if (slot >= 0) player.getInventory().setItem(slot, stack);
        else if (!player.getInventory().add(stack)) player.drop(stack, false);
        player.containerMenu.broadcastChanges();
        return true;
    }

    private static <T> boolean setContent(ItemStack stack, DataComponentType<T> type, Tag content, RegistryOps<Tag> ops) {
        if (type.codec() == null) return false;
        @Nullable T value = type.codec().parse(ops, content)
                .resultOrPartial(error -> Constants.LOG.warn("[Shapewright] Create's clipboard format changed: {}", error))
                .orElse(null);
        if (value == null) return false;
        stack.set(type, value);
        return true;
    }

    private static CompoundTag content(RegistryOps<Tag> ops, List<Line> lines) {
        ListTag pages = new ListTag();
        ListTag page = new ListTag();
        for (Line line : lines) {
            if (page.size() == ENTRIES_PER_PAGE) {
                page.add(entry(ops, Component.literal(">>>").withStyle(ChatFormatting.DARK_GRAY), ItemStack.EMPTY, 0));
                pages.add(page);
                page = new ListTag();
            }
            ItemStack icon = new ItemStack(line.item());
            Component text = Component.empty()
                    .append(icon.getHoverName().copy().withStyle(ChatFormatting.BLACK))
                    .append(Component.literal("\n x" + line.count()).withStyle(ChatFormatting.BLACK))
                    .append(Component.literal(stacks(line.count(), icon.getMaxStackSize())).withStyle(ChatFormatting.GRAY));
            page.add(entry(ops, text, icon, line.count()));
        }
        pages.add(page);

        CompoundTag content = new CompoundTag();
        content.putString("type", "written");
        content.put("pages", pages);
        content.putBoolean("read_only", true);
        content.putInt("previously_opened_page", 0);
        return content;
    }

    private static String stacks(int count, int perStack) {
        if (perStack <= 1 || count < perStack) return "";
        int rest = count % perStack;
        return " | " + count / perStack + " st" + (rest == 0 ? "" : " + " + rest);
    }

    private static CompoundTag entry(RegistryOps<Tag> ops, Component text, ItemStack icon, int amount) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("checked", false);
        tag.put("text", ComponentSerialization.CODEC.encodeStart(ops, text).getOrThrow());
        tag.put("icon", ItemStack.OPTIONAL_CODEC.encodeStart(ops, icon).getOrThrow());
        tag.putInt("item_amount", amount);
        return tag;
    }
}
