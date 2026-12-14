package io.github.watdafawx.shapewright.drones.client.gui;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import io.github.watdafawx.shapewright.screen.BlockSearch;
import io.github.watdafawx.shapewright.screen.MissingBlocks;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import io.github.watdafawx.shapewright.utilities.ItemQuery.Field;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What an {@link ItemQuery} searches in the Drone Station's materials list: each field's text is worked out when a
 * query first asks for it and kept while the screen is open (tooltips are slow in big packs).
 */
final class MaterialSearch {

    private final Map<Object, Map<Field, String>> texts = new HashMap<>();

    boolean matches(ItemQuery query, AEKey key) {
        return query.isEmpty() || query.matches(field -> cached(key, field, () -> of(key, field)));
    }

    /** A block this game doesn't have: found by its own name and id, or by those of the block picked instead. */
    boolean matches(ItemQuery query, String missingId, @Nullable Block replacement) {
        if (query.isEmpty()) return true;
        AEItemKey instead = replacement == null ? null : AEItemKey.of(replacement);
        return query.matches(field -> {
            String own = switch (field) {
                case NAME, TOOLTIP -> MissingBlocks.name(missingId);
                case MOD -> BlockSearch.mod(missingId.substring(0, Math.max(0, missingId.indexOf(':'))));
                case ID -> missingId;
                case TAG, TAB -> "";
            };
            own = own.toLowerCase(Locale.ROOT);
            return instead == null ? own : own + "\n" + cached(instead, field, () -> of(instead, field));
        });
    }

    private String cached(Object thing, Field field, java.util.function.Supplier<String> text) {
        Map<Field, String> known = this.texts.computeIfAbsent(thing, k -> new EnumMap<>(Field.class));
        String value = known.get(field);
        if (value == null) known.put(field, value = text.get().toLowerCase(Locale.ROOT));
        return value;
    }

    private String of(AEKey key, Field field) {
        return switch (field) {
            case NAME -> key.getDisplayName().getString();
            case MOD -> BlockSearch.mod(key.getModId());
            case ID -> key.getId().toString();
            case TAG -> tags(key);
            case TOOLTIP -> tooltip(key);
            case TAB -> key instanceof AEItemKey item ? BlockSearch.tabs(item.getReadOnlyStack()) : "";
        };
    }

    private static String tags(AEKey key) {
        if (key instanceof AEItemKey item) return BlockSearch.tags(item.getReadOnlyStack());
        if (!(key instanceof AEFluidKey fluid)) return "";
        return fluid.getFluid().builtInRegistryHolder().tags()
                .map(tag -> tag.location().toString()).collect(Collectors.joining("\n"));
    }

    private static String tooltip(AEKey key) {
        if (key instanceof AEItemKey item) return BlockSearch.tooltip(item.getReadOnlyStack());
        try {
            return AEKeyRendering.getTooltip(key).stream().map(Component::getString).collect(Collectors.joining("\n"));
        } catch (RuntimeException e) {
            return key.getDisplayName().getString(); // a mod's tooltip failed: the name still finds it
        }
    }
}
