package io.github.watdafawx.shapewright.living.server;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** The living builds of one dimension, saved with the world. */
public final class LivingData extends SavedData {

    private static final String NAME = "shapewright_living_builds";
    // The fix type is required but there is nothing to fix; command storage passes data through untouched
    private static final Factory<LivingData> FACTORY =
            new Factory<>(LivingData::new, LivingData::load, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final Map<UUID, LivingBuild> builds = new LinkedHashMap<>();

    public static LivingData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    public @Nullable LivingBuild get(UUID id) {
        return builds.get(id);
    }

    public Collection<LivingBuild> all() {
        return builds.values();
    }

    void put(LivingBuild build) {
        builds.put(build.id, build);
        setDirty();
    }

    void remove(UUID id) {
        if (builds.remove(id) != null) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (LivingBuild build : builds.values()) list.add(build.save());
        tag.put("builds", list);
        return tag;
    }

    private static LivingData load(CompoundTag tag, HolderLookup.Provider registries) {
        LivingData data = new LivingData();
        var blocks = registries.lookupOrThrow(Registries.BLOCK);
        for (Tag t : tag.getList("builds", Tag.TAG_COMPOUND)) {
            LivingBuild build = LivingBuild.load((CompoundTag) t, blocks);
            data.builds.put(build.id, build);
        }
        return data;
    }
}
