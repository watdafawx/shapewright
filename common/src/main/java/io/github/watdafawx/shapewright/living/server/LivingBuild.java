package io.github.watdafawx.shapewright.living.server;

import io.github.watdafawx.shapewright.living.Spec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** One living build in the world: what it should look like, and which blocks it actually owns. */
public final class LivingBuild {

    /**
     * A block this build put into the world.
     *
     * @param paid    what the player gave for it; only this is ever refunded
     * @param count   how many of {@code paid}; 0 for blocks placed in creative (or free halves)
     * @param network whether it came out of the ME network, so a refund goes back there
     */
    public record Cell(BlockState state, Item paid, int count, boolean network) {}

    public final UUID id;
    public final UUID owner;
    Spec spec;
    final Map<BlockPos, Cell> cells = new LinkedHashMap<>();

    LivingBuild(UUID id, UUID owner, Spec spec) {
        this.id = id;
        this.owner = owner;
        this.spec = spec;
    }

    public Spec spec() {
        return spec;
    }

    public Map<BlockPos, Cell> cells() {
        return java.util.Collections.unmodifiableMap(cells);
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("owner", owner);
        tag.put("spec", spec.save());
        ListTag list = new ListTag();
        cells.forEach((pos, cell) -> {
            CompoundTag c = new CompoundTag();
            c.putLong("p", pos.asLong());
            c.put("s", NbtUtils.writeBlockState(cell.state()));
            c.putString("i", BuiltInRegistries.ITEM.getKey(cell.paid()).toString());
            c.putInt("c", cell.count());
            c.putBoolean("n", cell.network());
            list.add(c);
        });
        tag.put("cells", list);
        return tag;
    }

    static LivingBuild load(CompoundTag tag, HolderGetter<Block> blocks) {
        LivingBuild build = new LivingBuild(tag.getUUID("id"), tag.getUUID("owner"), Spec.load(tag.getCompound("spec")));
        for (Tag t : tag.getList("cells", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            BlockState state = NbtUtils.readBlockState(blocks, c.getCompound("s"));
            if (state.isAir()) continue; // its mod is gone
            ResourceLocation item = ResourceLocation.tryParse(c.getString("i"));
            build.cells.put(BlockPos.of(c.getLong("p")), new Cell(state,
                    BuiltInRegistries.ITEM.get(item), c.getInt("c"), c.getBoolean("n")));
        }
        return build;
    }
}
