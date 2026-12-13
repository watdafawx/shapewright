package io.github.watdafawx.shapewright.editor;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Simultaneous replacements: a result is never fed into another pair. */
public record Palette(List<Pair> pairs) {
    public static final int MOST = 64;
    public static final Palette NONE = new Palette(List.of());
    public record Pair(ResourceLocation from, ResourceLocation to) {}

    public Palette {
        pairs = List.copyOf(pairs);
        if (pairs.size() > MOST) throw new IllegalArgumentException("Too many palette pairs");
    }

    public Map<Block, Block> blocks() {
        Map<Block, Block> out = new LinkedHashMap<>();
        for (Pair pair : pairs) {
            if (!BuiltInRegistries.BLOCK.containsKey(pair.from()) || !BuiltInRegistries.BLOCK.containsKey(pair.to())) {
                throw new IllegalArgumentException("Unknown palette block");
            }
            out.put(BuiltInRegistries.BLOCK.get(pair.from()), BuiltInRegistries.BLOCK.get(pair.to()));
        }
        return out;
    }

    // Longest suffix first. Names, rather than vanilla block lists, include modded families.
    private static final String[] PARTS = {"_wall_hanging_sign", "_hanging_sign", "_pressure_plate", "_brick_stairs",
            "_tile_stairs", "_brick_slab", "_brick_wall", "_tile_slab", "_tile_wall", "_fence_gate", "_wall_sign",
            "_trapdoor", "_stairs", "_button", "_planks", "_bricks", "_sapling", "_leaves", "_pillar", "_fence",
            "_tiles", "_block", "_slab", "_wall", "_door", "_wood", "_stem", "_hyphae", "_log", "_sign"};

    public static String familyName(String path) {
        if (path.startsWith("stripped_")) path = path.substring(9);
        for (String part : PARTS) if (path.endsWith(part)) return path.substring(0, path.length() - part.length());
        return path;
    }

    public static Map<Block, Block> family(ResourceLocation from, ResourceLocation to) {
        String source = familyName(from.getPath()), target = familyName(to.getPath());
        Map<Block, Block> out = new LinkedHashMap<>();
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!id.getNamespace().equals(from.getNamespace())) continue;
            String path = id.getPath();
            // Match whole name components, including stripped logs and polished stone variants.
            int at = ("_" + path + "_").indexOf("_" + source + "_");
            if (at < 0) continue;
            String changed = path.substring(0, at) + target + path.substring(at + source.length());
            ResourceLocation replacement = ResourceLocation.fromNamespaceAndPath(to.getNamespace(), changed);
            if (BuiltInRegistries.BLOCK.containsKey(replacement)) {
                out.put(BuiltInRegistries.BLOCK.get(id), BuiltInRegistries.BLOCK.get(replacement));
            }
        }
        return out;
    }

    public static boolean compatible(Block from, Block to) {
        BlockState old = from.defaultBlockState(), next = to.defaultBlockState();
        return !EditRequest.isTwoBlocks(old) && !EditRequest.isTwoBlocks(next)
                || java.util.Set.copyOf(old.getProperties()).equals(java.util.Set.copyOf(next.getProperties()));
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(pairs.size());
        for (Pair pair : pairs) {
            buf.writeResourceLocation(pair.from());
            buf.writeResourceLocation(pair.to());
        }
    }

    public static Palette read(FriendlyByteBuf buf) {
        int size = buf.readVarInt();
        if (size < 0 || size > MOST) throw new IllegalArgumentException("Too many palette pairs");
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < size; i++) pairs.add(new Pair(buf.readResourceLocation(), buf.readResourceLocation()));
        return new Palette(pairs);
    }
}
