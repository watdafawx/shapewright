package io.github.watdafawx.shapewright.living.client;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The hammer's aiming geometry: how a look ray picks handles and sets heights. */
class AimMathTest {

    @Test
    void missIsZeroOnTheRayAndGrowsSideways() {
        Aim.Ray ray = new Aim.Ray(new Vec3(0, 64, 0), new Vec3(1, 0, 0));
        assertEquals(0, Aim.miss(ray, new Vec3(10, 64, 0)), 1e-9);
        assertEquals(2, Aim.miss(ray, new Vec3(10, 66, 0)), 1e-9);
        // Behind the player never counts
        assertEquals(Double.MAX_VALUE, Aim.miss(ray, new Vec3(-10, 64, 0)));
    }

    @Test
    void heightOnVerticalFollowsWhereTheLookCrossesTheLine() {
        Vec3 handle = new Vec3(10, 70, 0);
        // Looking 45 degrees up from y=64, 10 blocks away: the ray crosses x=10 at y=74
        Aim.Ray up = new Aim.Ray(new Vec3(0, 64, 0), new Vec3(1, 1, 0).normalize());
        assertEquals(74, Aim.heightOnVertical(up, handle), 1e-6);
        // Looking level: y=64
        Aim.Ray level = new Aim.Ray(new Vec3(0, 64, 0), new Vec3(1, 0, 0));
        assertEquals(64, Aim.heightOnVertical(level, handle), 1e-6);
        // Looking away: the handle keeps its height
        Aim.Ray away = new Aim.Ray(new Vec3(0, 64, 0), new Vec3(-1, 0, 0));
        assertEquals(70, Aim.heightOnVertical(away, handle), 1e-6);
    }

    @Test
    void colourHelpersKeepChannels() {
        assertEquals(0x80FF0000, Fx.argb(0xFF0000, 128 / 255f));
        int mid = Fx.lerpColor(0xFF000000, 0xFFFFFFFF, 0.5f);
        assertTrue(((mid >> 16) & 255) >= 127 && ((mid >> 16) & 255) <= 128);
        assertEquals(0xFF, mid >>> 24);
    }

    @Test
    void compactCounts() {
        assertEquals("999", LivingHud.compact(999));
        assertEquals("12k", LivingHud.compact(12_345));
    }
}
