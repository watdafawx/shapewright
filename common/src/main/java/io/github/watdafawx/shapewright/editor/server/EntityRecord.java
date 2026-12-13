package io.github.watdafawx.shapewright.editor.server;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.GridMotion;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The entities an edit took away, moved or made, for its undo and redo.
 * <p>
 * Each is in the world on one side only. An undo or redo first finds the one that is there and takes it away,
 * saved as it is now, and only then puts the other side down: a moved frame goes back with whatever it holds
 * now, so an item taken out of it in between is not made twice. One that is gone (broken or killed) is not
 * brought back, as what it held went with it. One whose chunk has no entities loaded is left as it is, and
 * so is its other side, since it could still be on disk.
 */
final class EntityRecord {

    static final class Entry {
        /** All of it, before the edit and after; null on the side where there is none. */
        @Nullable CompoundTag before, after;
        /** Where each side was last put, so one that has not been moved since goes back exactly there. */
        @Nullable CompoundTag beforePose, afterPose;
        /** From before to after, when the edit moved it rather than took or made it. */
        @Nullable GridMotion motion;
        /** Which side is in the world: after the edit's. */
        boolean applied = true;
        /** Gone at someone else's hands: left alone from now on. */
        boolean lost;
    }

    /** What an undo or redo puts down once the blocks are back, and what it took away for that. */
    record Landing(Entry entry, CompoundTag data, @Nullable CompoundTag lifted, boolean undo) {}

    private final List<Entry> entries = new ArrayList<>();
    /** Left as they were by the last undo or redo, their chunk not loaded. */
    private int left;

    int size() {
        return entries.size();
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    int left() {
        return left;
    }

    /** Takes an entity out of the world for the edit. @return its entry, or null when it cannot be saved */
    @Nullable Entry take(Entity e) {
        CompoundTag data = EditorEntities.save(e);
        if (data == null) return null;
        Entry entry = new Entry();
        entry.before = data;
        entry.beforePose = EditorEntities.pose(data);
        e.discard();
        entries.add(entry);
        return entry;
    }

    /** One the edit took, now put down where {@code motion} took it. */
    void landed(Entry entry, Entity e, GridMotion motion) {
        entry.after = EditorEntities.save(e);
        if (entry.after == null) return;
        entry.afterPose = EditorEntities.pose(entry.after);
        entry.motion = motion;
    }

    /** One the edit made. */
    void made(Entity e) {
        Entry entry = new Entry();
        entry.after = EditorEntities.save(e);
        if (entry.after == null) return;
        entry.afterPose = EditorEntities.pose(entry.after);
        entries.add(entry);
    }

    /** One the edit took and then put back where it was after all. */
    void forget(Entry entry) {
        entries.remove(entry);
    }

    private static boolean acts(Entry entry, boolean undo) {
        return !entry.lost && entry.applied == undo;
    }

    /** The chunks whose entities an undo (or redo) has to see. */
    LongSet chunks(boolean undo) {
        LongSet out = new LongOpenHashSet();
        for (Entry entry : entries) {
            if (!acts(entry, undo)) continue;
            if (entry.before != null) out.add(ChunkPos.asLong(EditorEntities.at(entry.before)));
            if (entry.after != null) out.add(ChunkPos.asLong(EditorEntities.at(entry.after)));
        }
        return out;
    }

    /**
     * Takes away the side that is in the world, newest first for an undo. Done before the blocks change, so a
     * frame does not fall off a wall that goes.
     *
     * @return what to put down once the blocks are back
     */
    List<Landing> lift(ServerLevel level, boolean undo) {
        left = 0;
        List<Landing> out = new ArrayList<>();
        for (int k = 0; k < entries.size(); k++) {
            Entry entry = entries.get(undo ? entries.size() - 1 - k : k);
            if (!acts(entry, undo)) continue;
            CompoundTag leaving = undo ? entry.after : entry.before;
            CompoundTag coming = undo ? entry.before : entry.after;
            if (leaving != null && !EditorEntities.loaded(level, EditorEntities.at(leaving))
                    || coming != null && !EditorEntities.loaded(level, EditorEntities.at(coming))) {
                left++;
                continue;
            }
            CompoundTag now = null;
            if (leaving != null) {
                UUID id = EditorEntities.id(leaving);
                Entity live = id == null ? null : level.getEntity(id);
                if (live == null || live.isRemoved()) {
                    entry.lost = true;
                    continue;
                }
                now = EditorEntities.save(live);
                if (now == null) {
                    left++;
                    continue;
                }
                if (coming != null && entry.motion != null) coming = back(entry, live, now, undo);
                live.discard();
                if (undo) entry.after = now;
                else entry.before = now;
            }
            if (coming == null) entry.applied = !undo;
            else out.add(new Landing(entry, coming, now, undo));
        }
        return out;
    }

    /**
     * A moved one going the other way: all it is now, put where the other side was, or where the motion
     * takes it from where it has been moved to since.
     */
    private static CompoundTag back(Entry entry, Entity live, CompoundTag now, boolean undo) {
        CompoundTag placed = undo ? entry.afterPose : entry.beforePose;
        CompoundTag pose = EditorEntities.pose(now).equals(placed) ? (undo ? entry.beforePose : entry.afterPose)
                : EditorEntities.pose(EditorEntities.moved(live, now, undo ? entry.motion.inverse() : entry.motion));
        return EditorEntities.withPose(now, pose);
    }

    /** Puts down what {@link #lift} took up. */
    void land(ServerLevel level, List<Landing> landings) {
        for (Landing landing : landings) {
            Entry entry = landing.entry();
            Entity e = EditorEntities.add(level, landing.data());
            if (e == null) {
                left++;
                // What was taken away for it goes back, so that nothing is lost
                if (landing.lifted() != null && EditorEntities.add(level, landing.lifted()) == null) {
                    Constants.LOG.warn("[Shapewright] Could not put an entity back after an undo: {}", landing.lifted());
                }
                continue;
            }
            CompoundTag saved = EditorEntities.save(e);
            if (saved == null) saved = landing.data();
            if (landing.undo()) {
                entry.before = saved;
                entry.beforePose = EditorEntities.pose(saved);
            } else {
                entry.after = saved;
                entry.afterPose = EditorEntities.pose(saved);
            }
            entry.applied = !landing.undo();
        }
    }
}
