package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.GridMotion;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.platform.Services;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * The entities the editor carries with the blocks: item frames, paintings and armour stands, the things a
 * build is decorated with. Not players, mobs, dropped items or vehicles: those move about on their own, so
 * which of them belongs to a selection, and where an undo should put them, has no good answer.
 * <p>
 * All of it is read from the server's own world. An entity belongs to a selection by one block: the one a
 * picture hangs on, else the one it stands in.
 */
public final class EditorEntities {

    /** The most one edit takes along; any beyond stay where they are. */
    static final int MOST = 4096;
    /** What says where an entity is and which way it faces; the rest of its data is what it is. */
    private static final String[] POSE = {"Pos", "Rotation", "TileX", "TileY", "TileZ", "Facing", "facing"};

    private EditorEntities() {}

    public static boolean carried(Entity e) {
        return (e instanceof ItemFrame || e instanceof Painting || e instanceof ArmorStand)
                && !e.isRemoved() && !e.isPassenger() && !e.isVehicle() && e.getType().canSerialize();
    }

    /** The block that decides whether an entity is in a selection. */
    public static BlockPos anchor(Entity e) {
        if (e instanceof HangingEntity h) return h.getPos().relative(h.getDirection().getOpposite());
        return e.blockPosition();
    }

    /** The carried entities whose block is in the selection, as many as one edit takes. */
    static List<Entity> inside(ServerLevel level, Region region) {
        BlockBox box = region.box();
        // A picture hangs in front of its block, and a big one reaches further
        AABB area = new AABB(box.min().getX(), box.min().getY(), box.min().getZ(),
                box.max().getX() + 1, box.max().getY() + 1, box.max().getZ() + 1).inflate(4);
        List<Entity> found = level.getEntities((Entity) null, area, e -> carried(e) && region.contains(anchor(e)));
        return found.size() > MOST ? found.subList(0, MOST) : found;
    }

    /** Claims: the blocks the entity stands in and hangs on must be the player's to break. */
    static boolean mayTake(ServerPlayer player, ServerLevel level, Entity e) {
        BlockPos at = e.blockPosition(), anchor = anchor(e);
        return Services.PLATFORM.mayBreak(player, at, level.getBlockState(at))
                && (anchor.equals(at) || Services.PLATFORM.mayBreak(player, anchor, level.getBlockState(anchor)));
    }

    /** Whether one may be put down here: inside the world, its entities loaded, and the player's to build on. */
    static boolean mayPut(ServerPlayer player, ServerLevel level, CompoundTag data) {
        BlockPos at = at(data);
        return !level.isOutsideBuildHeight(at) && level.getWorldBorder().isWithinBounds(at) && loaded(level, at)
                && Services.PLATFORM.mayPlace(player, at);
    }

    /**
     * Whether the entities around a place are in the world. Before that their chunk's entities are still on
     * disk, and one put there or looked for there could turn into two.
     */
    static boolean loaded(ServerLevel level, BlockPos at) {
        return level.areEntitiesLoaded(ChunkPos.asLong(at));
    }

    /** Where saved data puts an entity. */
    static BlockPos at(CompoundTag data) {
        ListTag pos = data.getList("Pos", Tag.TAG_DOUBLE);
        return BlockPos.containing(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2));
    }

    static @Nullable UUID id(@Nullable CompoundTag data) {
        return data != null && data.hasUUID("UUID") ? data.getUUID("UUID") : null;
    }

    /** All of an entity, as the world would save it; null when it cannot be saved. */
    static @Nullable CompoundTag save(Entity e) {
        CompoundTag data = new CompoundTag();
        return e.save(data) ? data : null;
    }

    /** An entity made from saved data, not in the world: for its shape. */
    static @Nullable Entity make(ServerLevel level, CompoundTag data) {
        return EntityType.create(data, level).orElse(null);
    }

    /** Puts an entity made from {@code data} into the world. @return it, or null when that failed */
    static @Nullable Entity add(ServerLevel level, CompoundTag data) {
        Entity e = make(level, data);
        if (e == null) return null;
        // Loading sets a picture's block before its facing; this works its outline out again with both
        if (e instanceof HangingEntity h) {
            Vec3 middle = Vec3.atCenterOf(h.getPos());
            h.setPos(middle.x, middle.y, middle.z);
        }
        return level.addFreshEntity(e) ? e : null;
    }

    /** The same data under a new id, for a copy. */
    static CompoundTag fresh(CompoundTag data) {
        CompoundTag out = data.copy();
        out.putUUID("UUID", UUID.randomUUID());
        return out;
    }

    /** Only where the entity is and how it faces. */
    static CompoundTag pose(CompoundTag data) {
        CompoundTag out = new CompoundTag();
        for (String key : POSE) {
            Tag tag = data.get(key);
            if (tag != null) out.put(key, tag.copy());
        }
        return out;
    }

    /** {@code data} where {@code pose} says. */
    static CompoundTag withPose(CompoundTag data, CompoundTag pose) {
        CompoundTag out = data.copy();
        for (String key : POSE) out.remove(key);
        return out.merge(pose);
    }

    /**
     * {@code data} of the entity {@code e} (in the world or only made from the data, for its height and a
     * picture's size) as it is once {@code motion} has taken it: turned, mirrored or upside down with the
     * build, a picture on the same face of the same block.
     */
    static CompoundTag moved(Entity e, CompoundTag data, GridMotion motion) {
        CompoundTag out = data.copy();
        Vec3 at;
        if (e instanceof HangingEntity h) {
            int width = 1, height = 1;
            if (h instanceof Painting painting) {
                width = painting.getVariant().value().width();
                height = painting.getVariant().value().height();
            }
            Direction facing = motion.direction(h.getDirection());
            BlockPos pos = motion.hanging(h.getPos(), h.getDirection(), width, height);
            out.putInt("TileX", pos.getX());
            out.putInt("TileY", pos.getY());
            out.putInt("TileZ", pos.getZ());
            if (out.contains("Facing")) out.putByte("Facing", (byte) facing.get3DDataValue());
            if (out.contains("facing")) out.putByte("facing", (byte) facing.get2DDataValue());
            // Near enough: it works out where it is from its block and facing
            at = Vec3.atCenterOf(pos);
        } else {
            // It turns about its middle and stays upright, so upside down it takes the place its body had
            double half = e.getBbHeight() / 2.0;
            at = motion.point(e.position().add(0, half, 0)).subtract(0, half, 0);
        }
        out.put("Pos", doubles(at.x, at.y, at.z));
        ListTag rotation = new ListTag();
        rotation.add(FloatTag.valueOf(motion.yaw(e.getYRot())));
        rotation.add(FloatTag.valueOf(motion.pitch(e.getXRot())));
        out.put("Rotation", rotation);
        // Standing still: a turned fall would only be odd
        out.put("Motion", doubles(0, 0, 0));
        return out;
    }

    private static ListTag doubles(double... values) {
        ListTag list = new ListTag();
        for (double v : values) list.add(DoubleTag.valueOf(v));
        return list;
    }
}
