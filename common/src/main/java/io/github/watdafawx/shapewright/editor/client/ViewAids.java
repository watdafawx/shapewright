package io.github.watdafawx.shapewright.editor.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * What the editor's View button turns on: the ruler, markers on blocks that cannot be seen, full brightness and a
 * readout of the block pointed at. All of it is this side's only, and none of it is written to the game's options,
 * so nothing is left behind however the game ends.
 */
public final class ViewAids {

    static final int MOST_POINTS = 64;

    /** The View panel is up in place of the tool's. */
    static boolean panelOpen;
    static boolean ruler, showHidden, fullBright, blockInfo;
    /** The blocks the ruler runs through. */
    static final List<BlockPos> points = new ArrayList<>();
    /** The block the pointer is on, while the ruler or the readout wants it. */
    static @Nullable BlockPos pointed;

    private static @Nullable ClientLevel laidIn;
    /** The player given night vision here, and the very effect given: a real one is not ours to take. */
    private static @Nullable LocalPlayer lit;
    private static @Nullable MobEffectInstance light;

    private ViewAids() {}

    /** Whether clicks in the world measure instead of doing the tool's job. */
    public static boolean measuring() {
        return panelOpen && ruler;
    }

    public static List<BlockPos> points() {
        return points;
    }

    static void add(BlockPos at) {
        if (points.size() >= MOST_POINTS || !points.isEmpty() && points.getLast().equals(at)) return;
        points.add(at.immutable());
    }

    static void removeLast() {
        if (!points.isEmpty()) points.removeLast();
    }

    /** Points of another world or dimension mean nothing here. */
    static void follow(ClientLevel level) {
        if (level == laidIn) return;
        laidIn = level;
        points.clear();
        HiddenBlocks.forget();
    }

    /**
     * Lights up or puts out the dark places. Done with night vision on this side's player alone: the server never
     * hears of it, the brightness setting is left as it is, and a client's effects are never saved.
     */
    static void relight() {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean want = fullBright && EditorSession.isOpen() && player != null;
        if (lit != null && (!want || lit != player)) putOut();
        if (want && !player.hasEffect(MobEffects.NIGHT_VISION)) {
            light = new MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false, false);
            player.forceAddEffect(light, null);
            lit = player;
        }
    }

    private static void putOut() {
        if (lit != null && lit.getEffect(MobEffects.NIGHT_VISION) == light) lit.removeEffectNoUpdate(MobEffects.NIGHT_VISION);
        lit = null;
        light = null;
    }

    /** The editor is closing: back to how the game was. The switches are remembered for the next time. */
    static void close() {
        putOut();
        panelOpen = ruler = false;
        points.clear();
        pointed = null;
        HiddenBlocks.forget();
    }

    /** The world was left. */
    static void forget() {
        close();
        showHidden = fullBright = blockInfo = false;
        laidIn = null;
    }
}
