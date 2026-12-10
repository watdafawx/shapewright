package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Lets the preview glide to its new place and swing round on a turn instead of jumping, as Create's schematics
 * do. Only the drawing lags behind: the blocks that get built are already where the preview is heading.
 */
public final class PreviewMotion {

    /** Share of the remaining way left after one game tick. */
    private static final double LEFT_PER_TICK = 0.55;
    /** After this long without drawing, the next preview appears where it is. */
    private static final long STALE_MS = 250;
    private static final double MAX_GLIDE_SQ = 64 * 64;

    private final boolean turns;
    private @Nullable Vec3 shown;
    private float angle;
    private long last;

    PreviewMotion(boolean turns) {
        this.turns = turns;
    }

    /** The preview itself. */
    static final PreviewMotion PREVIEW = new PreviewMotion(true);
    /** The box showing where the Position tool would put it. */
    static final PreviewMotion TARGET = new PreviewMotion(false);

    /** The anchored shape was just turned: draw it as it was and let it swing to where it is now. */
    public static void turn(int quarterTurns) {
        PREVIEW.angle -= 90f * quarterTurns;
    }

    /** This preview was just turned: draw it as it was and let it swing to where it is now. */
    void turnBy(int quarterTurns) {
        angle -= 90f * quarterTurns;
    }

    /** Degrees still to swing; 0 when at rest. */
    public static float turning() {
        return PREVIEW.angle;
    }

    /**
     * Adds the lag to the pose, for drawing that uses camera-relative world positions.
     *
     * @param center the middle of the preview's box, where it really is
     * @param glide  false to appear there at once (a new shape rather than the same one moved)
     * @param camera camera position
     */
    void apply(PoseStack pose, Vec3 center, boolean glide, Vec3 camera, long now) {
        double left = Math.pow(LEFT_PER_TICK, Math.max(0, now - last) / 50.0);
        if (shown == null || !glide || now - last > STALE_MS || shown.distanceToSqr(center) > MAX_GLIDE_SQ) {
            shown = center;
            angle = 0;
        } else {
            shown = center.add(shown.subtract(center).scale(left));
            angle = (float) (angle * left);
            if (Math.abs(angle) < 0.1f) angle = 0;
        }
        last = now;
        pose.translate(shown.x - camera.x, shown.y - camera.y, shown.z - camera.z);
        if (turns && angle != 0) pose.mulPose(Axis.YP.rotationDegrees(angle));
        pose.translate(camera.x - center.x, camera.y - center.y, camera.z - center.z);
    }
}
