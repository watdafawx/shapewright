package io.github.watdafawx.shapewright.drones.construction;

import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.Upgrades;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The acceleration cards of AE2 and its addons that fit a Drone Station, and what each multiplies the drones by.
 * Cards multiply each other. A card of a mod that isn't installed is simply not there.
 */
public final class AccelCards {

    public static final int SLOTS = 4;
    private static final int MOST = 1 << 20;

    private static final Map<ResourceLocation, Integer> SPEEDS = new LinkedHashMap<>();

    static {
        put("ae2:speed_card", 2);
        put("expandedae:greater_accel_card", 8);
        put("ae2_overclocked:super_speed_card", 8);
        put("ae2_overclocked:overclock_card", 8);
        put("insaneae:turbo_card", 8);
        put("insaneae:overclock_card", 64);
        put("insaneae:hypersonic_card", 512);
        put("insaneae:warp_card", 4096);
    }

    private AccelCards() {}

    private static void put(String id, int speed) {
        SPEEDS.put(ResourceLocation.parse(id), speed);
    }

    /** Tells AE2 the station takes these: its card slots accept them and the cards' tooltips list the station. */
    public static void register(ItemLike station) {
        SPEEDS.keySet().forEach(id -> BuiltInRegistries.ITEM.getOptional(id)
                .ifPresent(card -> Upgrades.add(card, station, SLOTS)));
    }

    public static boolean isCard(Item item) {
        return SPEEDS.containsKey(BuiltInRegistries.ITEM.getKey(item));
    }

    /** What one of this card multiplies by; 1 for anything else. */
    public static int speed(Item item) {
        return SPEEDS.getOrDefault(BuiltInRegistries.ITEM.getKey(item), 1);
    }

    /** How many times faster than a station without cards; 1 with none. */
    public static int multiplier(IUpgradeInventory cards) {
        long speed = 1;
        for (ItemStack card : cards) {
            if (card.isEmpty()) continue;
            int each = speed(card.getItem());
            for (int i = 0; i < card.getCount(); i++) speed = Math.min(MOST, speed * each);
        }
        return (int) speed;
    }
}
