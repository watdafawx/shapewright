package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import io.github.watdafawx.shapewright.utilities.ItemQuery.Field;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What an {@link ItemQuery} searches in a list of blocks. A plain word looks at the name, the id and the tooltip.
 * Texts are worked out when first asked for and kept, as tooltips are slow in big packs.
 */
public final class BlockSearch {

    private static final Map<Object, Map<Field, String>> TEXTS = new HashMap<>();
    /** Language and world the texts were made in. */
    private static Object made;
    private static boolean tabsBuilt;

    private BlockSearch() {}

    public static boolean matches(ItemQuery query, Item item) {
        return query.isEmpty() || query.matches(field -> text(item, field));
    }

    /** For a block that may have no item, like a fluid or fire. */
    public static boolean matches(ItemQuery query, Block block) {
        Item item = block.asItem();
        if (item != Items.AIR) return matches(query, item);
        if (query.isEmpty()) return true;
        String id = BuiltInRegistries.BLOCK.getKey(block).toString();
        return query.matches(field -> (switch (field) {
            case NAME -> block.getName().getString() + "\n" + id;
            case ID -> id;
            case MOD -> mod(BuiltInRegistries.BLOCK.getKey(block).getNamespace());
            case TAG -> join(block.builtInRegistryHolder().tags());
            case TOOLTIP, TAB -> "";
        }).toLowerCase(Locale.ROOT));
    }

    /** Works out tooltips ahead of a search, for about {@code nanos}. @return how far into {@code items} it got */
    public static int warm(List<Item> items, int from, long nanos) {
        long until = System.nanoTime() + nanos;
        int i = from;
        while (i < items.size() && System.nanoTime() < until) text(items.get(i++), Field.TOOLTIP);
        return i;
    }

    private static String text(Item item, Field field) {
        Minecraft minecraft = Minecraft.getInstance();
        Object now = List.of(minecraft.getLanguageManager().getSelected(), System.identityHashCode(minecraft.level));
        if (!now.equals(made)) {
            made = now;
            tabsBuilt = false;
            TEXTS.clear();
        }
        Map<Field, String> known = TEXTS.computeIfAbsent(item, k -> new EnumMap<>(Field.class));
        String value = known.get(field);
        if (value == null) known.put(field, value = make(item, field).toLowerCase(Locale.ROOT));
        return value;
    }

    private static String make(Item item, Field field) {
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        ItemStack stack = new ItemStack(item);
        return switch (field) {
            case NAME -> stack.getHoverName().getString() + "\n" + id;
            case ID -> id;
            case MOD -> mod(BuiltInRegistries.ITEM.getKey(item).getNamespace());
            case TAG -> tags(stack);
            case TOOLTIP -> tooltip(stack);
            case TAB -> tabs(stack);
        };
    }

    public static String mod(String id) {
        return id + " " + Services.PLATFORM.modName(id);
    }

    private static String join(Stream<? extends TagKey<?>> tags) {
        return tags.map(tag -> tag.location().toString()).collect(Collectors.joining("\n"));
    }

    public static String tags(ItemStack stack) {
        Stream<? extends TagKey<?>> tags = stack.getTags();
        if (stack.getItem() instanceof BlockItem block) {
            tags = Stream.concat(tags, block.getBlock().builtInRegistryHolder().tags());
        }
        return join(tags);
    }

    public static String tooltip(ItemStack stack) {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            return stack.getTooltipLines(Item.TooltipContext.of(minecraft.level), minecraft.player, TooltipFlag.NORMAL)
                    .stream().map(Component::getString).collect(Collectors.joining("\n"));
        } catch (RuntimeException e) {
            return stack.getHoverName().getString(); // a mod's tooltip failed: the name still finds it
        }
    }

    public static String tabs(ItemStack stack) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!tabsBuilt && minecraft.level != null && minecraft.player != null) {
            tabsBuilt = true; // the tabs are empty until something asks for their contents
            CreativeModeTabs.tryRebuildTabContents(minecraft.level.enabledFeatures(),
                    minecraft.player.canUseGameMasterBlocks() && minecraft.options.operatorItemsTab().get(),
                    minecraft.level.registryAccess());
        }
        return CreativeModeTabs.allTabs().stream()
                .filter(tab -> tab.getType() == CreativeModeTab.Type.CATEGORY && tab.contains(stack))
                .map(tab -> tab.getDisplayName().getString())
                .collect(Collectors.joining("\n"));
    }
}
