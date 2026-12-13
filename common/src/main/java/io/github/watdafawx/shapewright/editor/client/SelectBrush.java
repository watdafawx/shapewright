package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Voxels;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/** Painting a selection: the blocks within reach of the pointer as it is dragged over them. */
final class SelectBrush {

    private final Region.Combine how;
    private final @Nullable Region before;
    /** The selection so far, or just the stroke when only the overlap with what was there is wanted. */
    private final Voxels painted;
    private final int most;
    private @Nullable BlockPos last;
    boolean limited;

    private SelectBrush(Region.Combine how, @Nullable Region before, Voxels painted, int most) {
        this.how = how;
        this.before = before;
        this.painted = painted;
        this.most = most;
    }

    /** @return null when the selection there is is too big to paint into */
    static @Nullable SelectBrush start(@Nullable Region current, Region.Combine how) {
        int most = Math.min(Picker.MOST, ServerConfig.INSTANCE.editorMaxBlocks);
        boolean onto = how == Region.Combine.ADD || how == Region.Combine.SUBTRACT;
        // Painting goes block by block, which a box of billions cannot take
        if (how != Region.Combine.REPLACE && current != null && current.size() > ServerConfig.INSTANCE.editorMaxBlocks) {
            return null;
        }
        Voxels painted = !onto || current == null ? new Voxels()
                : current.isBox() ? Voxels.of(current.box()) : current.voxels().copy();
        return new SelectBrush(how, current, painted, most);
    }

    /** Paints from where it last was to {@code to}. @return whether the selection changed */
    boolean moveTo(ClientLevel level, BlockPos to, int radius, boolean surfaceOnly) {
        if (to.equals(last)) return false;
        BlockPos from = last == null ? to : last;
        last = to;
        // Dabs close enough together to leave no gaps when the pointer moves fast
        int steps = Math.max(1, (int) Math.ceil(Math.sqrt(from.distSqr(to)) / Math.max(1, radius / 2.0)));
        for (int i = from.equals(to) ? steps : 1; i <= steps; i++) {
            double t = (double) i / steps;
            dab(level, (int) Math.round(from.getX() + (to.getX() - from.getX()) * t),
                    (int) Math.round(from.getY() + (to.getY() - from.getY()) * t),
                    (int) Math.round(from.getZ() + (to.getZ() - from.getZ()) * t), radius, surfaceOnly);
        }
        EditorSession.selectRegion(Region.of(painted.copy()));
        return true;
    }

    private void dab(ClientLevel level, int cx, int cy, int cz, int radius, boolean surfaceOnly) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
        // Half a block over, so a small ball is round rather than a diamond
        double reach = (radius + 0.5) * (radius + 0.5);
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (x * x + y * y + z * z > reach) continue;
                    pos.set(cx + x, cy + y, cz + z);
                    if (how == Region.Combine.SUBTRACT) {
                        painted.remove(pos.getX(), pos.getY(), pos.getZ());
                        continue;
                    }
                    if (level.isOutsideBuildHeight(pos) || level.getBlockState(pos).isAir()
                            || surfaceOnly && !Picker.onSurface(level, pos, beside)) continue;
                    if (painted.size() >= most && !painted.contains(pos)) {
                        limited = true;
                        continue;
                    }
                    painted.add(pos.getX(), pos.getY(), pos.getZ());
                }
            }
        }
    }

    /** The stroke is over. */
    void finish() {
        if (how == Region.Combine.INTERSECT) {
            EditorSession.selectRegion(Region.combine(before, Region.of(painted), how));
        }
    }

    /** The stroke is taken back. */
    void cancel() {
        EditorSession.selectRegion(before);
    }
}
