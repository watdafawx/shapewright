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
 */
public record MoveRequest(BlockBox box, int selection, Clip.Transform transform, BlockPos to, boolean copy, boolean air) {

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

    /** The selection where it lands. */
    public Region moved(Region selection) {
        if (selection.isBox()) return Region.of(destination());
        Voxels out = new Voxels();
        selection.forEach((x, y, z) -> {
            BlockPos at = moved(x, y, z);
            out.add(at.getX(), at.getY(), at.getZ());
        });
        return Region.of(out);
    }
}
