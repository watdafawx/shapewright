package io.github.watdafawx.shapewright.living.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** The hammer's sounds: soft, magical, never louder than placing a block. */
final class Sfx {

    private Sfx() {}

    private static void ui(SoundEvent sound, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }

    private static void at(Vec3 p, SoundEvent sound, float volume, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        mc.level.playLocalSound(p.x, p.y, p.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }

    static void tool() {
        ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.18f);
    }

    static void tick(float pitch) {
        ui(SoundEvents.NOTE_BLOCK_HAT.value(), pitch, 0.25f);
    }

    static void point(Vec3 p, int index) {
        at(p, SoundEvents.AMETHYST_BLOCK_CHIME, 0.9f, 0.9f + Math.min(index, 8) * 0.09f);
    }

    static void unpoint() {
        ui(SoundEvents.AMETHYST_BLOCK_HIT, 0.7f, 0.5f);
    }

    static void build(Vec3 p) {
        at(p, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.8f, 1.2f);
        at(p, SoundEvents.ILLUSIONER_CAST_SPELL, 0.35f, 1.6f);
    }

    static void pickUp(Vec3 p) {
        at(p, SoundEvents.AMETHYST_CLUSTER_PLACE, 0.8f, 1.4f);
        at(p, SoundEvents.ENDER_EYE_LAUNCH, 0.3f, 1.8f);
    }

    static void drop(Vec3 p) {
        at(p, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.9f, 0.9f);
        at(p, SoundEvents.ANVIL_LAND, 0.08f, 1.9f);
    }

    static void restyle() {
        ui(SoundEvents.BOOK_PAGE_TURN, 1.2f, 0.7f);
        ui(SoundEvents.AMETHYST_BLOCK_CHIME, 1.5f, 0.35f);
    }

    static void material() {
        ui(SoundEvents.ITEM_PICKUP, 1.5f, 0.3f);
    }

    static void remove(Vec3 p) {
        at(p, SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR, 0.25f, 1.4f);
        at(p, SoundEvents.AMETHYST_BLOCK_BREAK, 0.8f, 0.7f);
    }

    static void error() {
        ui(SoundEvents.NOTE_BLOCK_BASS.value(), 0.6f, 0.6f);
    }

    static void ok() {
        ui(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.8f, 0.3f);
    }
}
