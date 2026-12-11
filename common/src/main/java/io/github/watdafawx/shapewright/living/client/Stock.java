package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.living.Material;
import io.github.watdafawx.shapewright.living.net.LivingStockS2C;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the player has to build with (inventory + ME network), and the materials they can pick. */
final class Stock {

    /** One pickable material: its full block, and how many the player has (-1 = not known yet). */
    record Choice(ResourceLocation id, Block block, Item item, int have, int network) {}

    private static final Map<Item, LivingStockS2C.Stock> ITEMS = new HashMap<>();
    private static boolean aeLinked;
    private static boolean received;
    private static List<Choice> choices = List.of();
    private static boolean choicesCreative;
    private static boolean dirty = true;

    private Stock() {}

    static void update(LivingStockS2C packet) {
        ITEMS.clear();
        for (LivingStockS2C.Stock s : packet.items()) ITEMS.merge(s.item(), s, (a, b) -> a);
        aeLinked = packet.aeLinked();
        received = true;
        dirty = true;
    }

    static void clear() {
        ITEMS.clear();
        aeLinked = false;
        received = false;
        dirty = true;
    }

    static boolean received() {
        return received;
    }

    static boolean aeLinked() {
        return aeLinked;
    }

    static int inventory(Item item) {
        var s = ITEMS.get(item);
        return s == null ? 0 : s.inventory();
    }

    static int network(Item item) {
        var s = ITEMS.get(item);
        return s == null ? 0 : s.network();
    }

    static int total(Item item) {
        var s = ITEMS.get(item);
        return s == null ? 0 : s.total();
    }

    static boolean creative() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getAbilities().instabuild;
    }

    /**
     * Survival: the family blocks the player has, the common ones first. Creative: every common material, then
     * anything else in stock.
     */
    static List<Choice> choices() {
        boolean creative = creative();
        if (!dirty && creative == choicesCreative) return choices;
        Map<Block, Choice> out = new LinkedHashMap<>();
        List<Block> common = Material.common();
        if (creative) {
            for (Block b : common) add(out, b);
        }
        // Owned common ones first, most plentiful first, then the rest by amount
        List<LivingStockS2C.Stock> owned = new ArrayList<>();
        for (LivingStockS2C.Stock s : ITEMS.values()) {
            if (s.family() && s.total() > 0 && s.item() instanceof BlockItem bi && Material.isValidBase(bi.getBlock())) owned.add(s);
        }
        owned.sort((a, b) -> {
            boolean ca = common.contains(((BlockItem) a.item()).getBlock()), cb = common.contains(((BlockItem) b.item()).getBlock());
            if (ca != cb) return ca ? -1 : 1;
            return Integer.compare(b.total(), a.total());
        });
        for (LivingStockS2C.Stock s : owned) add(out, ((BlockItem) s.item()).getBlock());
        choices = List.copyOf(out.values());
        choicesCreative = creative;
        dirty = false;
        return choices;
    }

    private static void add(Map<Block, Choice> out, Block b) {
        if (out.containsKey(b)) return;
        Item item = b.asItem();
        out.put(b, new Choice(BuiltInRegistries.BLOCK.getKey(b), b, item, received ? total(item) : -1, network(item)));
    }

    /** The material a fresh hammer starts with: the most plentiful common one, else the most plentiful one. */
    static ResourceLocation preferred(ResourceLocation fallback) {
        List<Choice> list = choices();
        if (list.isEmpty()) return fallback;
        if (creative()) return list.getFirst().id();
        List<Block> common = Material.common();
        Choice best = null;
        for (Choice c : list) {
            if (common.contains(c.block()) && (best == null || c.have() > best.have())) best = c;
        }
        return best != null ? best.id() : list.getFirst().id();
    }

    static int indexOf(ResourceLocation id) {
        List<Choice> list = choices();
        for (int i = 0; i < list.size(); i++) if (list.get(i).id().equals(id)) return i;
        return -1;
    }
}
