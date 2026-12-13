package io.github.watdafawx.shapewright.editor;

import io.github.watdafawx.shapewright.clipboard.Clip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

/**
 * Picking the selected blocks up and putting them down elsewhere, maybe turned.
 *
 * @param box       the selection's bounds
 * @param selection the id of the uploaded selection, or 0 when the whole box is selected
 * @param to        where the low corner of the turned bounds goes
 * @param copy      leave the originals
 * @param air       move the selected air too, clearing what is where it lands
 * @param copies    how many to put down, each as far on from the last as the first is from where it was
 * @param entities  take the frames, paintings and armour stands along
 */
public record MoveRequest(BlockBox box, int selection, Clip.Transform transform, BlockPos to, boolean copy, boolean air,
                          int copies, boolean entities) {

    public static final int MOST_COPIES = 64;

    public MoveRequest {
        // Without somewhere to go they would all land on each other
        Vec3i step = to.subtract(corner(box, transform, 0, 0, 0));
        copies = step.equals(Vec3i.ZERO) ? 1 : Math.clamp(copies, 1, MOST_COPIES);
        // Repeating is copying: which of the many would the original have moved to?
        copy |= copies > 1;
    }

    public MoveRequest(BlockBox box, int selection, Clip.Transform transform, BlockPos to, boolean copy, boolean air) {
        this(box, selection, transform, to, copy, air, 1, true);
    }

    public MoveRequest(BlockBox box, int selection, Clip.Transform transform, BlockPos to, boolean copy, boolean air,
                       int copies) {
        this(box, selection, transform, to, copy, air, copies, true);
    }

    /** Where the first copy takes each block, and the entities with them. */
    public GridMotion motion() {
        return GridMotion.of(box.min(), size(box), transform, to);
    }

    /** From one copy to the next. */
    public Vec3i step() {
        return to.subtract(corner(box, transform, 0, 0, 0));
    }

    /** Where the {@code i}th copy lies from the first. */
    public BlockPos further(BlockPos first, int i) {
        Vec3i step = step();
        return first.offset(step.getX() * i, step.getY() * i, step.getZ() * i);
    }

    /**
     * Where the low corner goes for a selection turned in place and then shifted: it turns about its middle,
     * and turning it back puts it exactly where it was.
     */
    public static BlockPos corner(BlockBox box, Clip.Transform transform, int dx, int dy, int dz) {
        Vec3i size = size(box), turned = transform.size(size);
        return box.min().offset(dx + (size.getX() - turned.getX()) / 2, dy, dz + (size.getZ() - turned.getZ()) / 2);
    }

    public static Vec3i size(BlockBox box) {
        return new Vec3i(box.sizeX(), box.sizeY(), box.sizeZ());
    }

    /** The bounds the selection lands in. */
    public BlockBox destination() {
        Vec3i turned = transform.size(size(box));
        return new BlockBox(to, to.offset(turned.getX() - 1, turned.getY() - 1, turned.getZ() - 1));
    }

    /** Where the block at {@code (x, y, z)} of the selection lands. */
    public BlockPos moved(int x, int y, int z) {
        BlockPos min = box.min();
        return to.offset(transform.apply(new BlockPos(x - min.getX(), y - min.getY(), z - min.getZ()), size(box)));
    }

    /** The selection where it lands, the last copy of it when there are several. */
    public Region moved(Region selection) {
        if (selection.isBox()) {
            BlockBox first = destination();
            return Region.of(new BlockBox(further(first.min(), copies - 1), further(first.max(), copies - 1)));
        }
        Voxels out = new Voxels();
        selection.forEach((x, y, z) -> {
            BlockPos at = further(moved(x, y, z), copies - 1);
            out.add(at.getX(), at.getY(), at.getZ());
        });
        return Region.of(out);
    }
}
