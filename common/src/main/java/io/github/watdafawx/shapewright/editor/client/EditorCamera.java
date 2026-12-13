package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditorMath;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The editor's own view. It only moves what is drawn: the player stays put and the server knows nothing, so
 * the camera passes through blocks and is kept within the chunks loaded around the player.
 */
public final class EditorCamera {

    private static final float TURN = 0.35f;

    private Vec3 position = Vec3.ZERO;
    private float yaw, pitch;

    public Vec3 position() {
        return position;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public void place(Vec3 at, float newYaw, float newPitch) {
        position = at;
        yaw = Mth.wrapDegrees(newYaw);
        pitch = Mth.clamp(newPitch, -90, 90);
        keepLoaded();
    }

    public Vec3 forward() {
        return EditorMath.forward(yaw, pitch);
    }

    /** Turns on the spot, by mouse movement in screen units. */
    public void look(double dx, double dy) {
        place(position, yaw + (float) dx * TURN, pitch + (float) dy * TURN);
    }

    /** Turns around {@code pivot}, keeping it where it is on screen. */
    public void orbit(Vec3 pivot, double dx, double dy) {
        Vec3 offset = position.subtract(pivot);
        double forward = offset.dot(forward()), right = offset.dot(EditorMath.right(yaw)),
                up = offset.dot(EditorMath.up(yaw, pitch));
        float newYaw = yaw + (float) dx * TURN, newPitch = Mth.clamp(pitch + (float) dy * TURN, -90, 90);
        place(pivot.add(EditorMath.forward(newYaw, newPitch).scale(forward))
                .add(EditorMath.right(newYaw).scale(right))
                .add(EditorMath.up(newYaw, newPitch).scale(up)), newYaw, newPitch);
    }

    public void move(Vec3 by) {
        position = position.add(by);
        keepLoaded();
    }

    /** Slides the view with the mouse, fast enough that something {@code distance} away stays under it. */
    public void pan(double dx, double dy, double distance, double unitsPerPixel) {
        double scale = Math.max(1, distance) * unitsPerPixel;
        move(EditorMath.right(yaw).scale(-dx * scale).add(EditorMath.up(yaw, pitch).scale(dy * scale)));
    }

    /** Backs off along the view until the whole box is on screen. */
    public void frame(BlockBox box, double tanHalfY) {
        Vec3 centre = Vec3.atLowerCornerOf(box.min()).add(box.sizeX() / 2.0, box.sizeY() / 2.0, box.sizeZ() / 2.0);
        double radius = Math.sqrt((double) box.sizeX() * box.sizeX() + (double) box.sizeY() * box.sizeY()
                + (double) box.sizeZ() * box.sizeZ()) / 2;
        double distance = Math.max(4, radius / Math.max(0.2, tanHalfY) * 1.3);
        // Looking at it flat from the side hides its depth
        if (Math.abs(pitch) < 15) pitch = 30;
        position = centre.subtract(forward().scale(distance));
        keepLoaded();
    }

    private void keepLoaded() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        Vec3 player = mc.player.position();
        double reach = Math.max(2, mc.options.getEffectiveRenderDistance() - 1) * 16.0;
        double x = position.x - player.x, z = position.z - player.z;
        double away = Math.sqrt(x * x + z * z);
        if (away > reach) {
            x *= reach / away;
            z *= reach / away;
        }
        position = new Vec3(player.x + x, Mth.clamp(position.y, mc.level.getMinBuildHeight() - 64,
                mc.level.getMaxBuildHeight() + 128), player.z + z);
    }
}
