package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForgeMod;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.*;

/** The editor's Go there in survival: with no flight, with flight from an attribute, and into the ground. */
final class EditorGotoTest {
    private static final Vec3 START = new Vec3(960.5, GROUND + 1, 200.5);
    private static final Vec3 HIGH = new Vec3(970.5, GROUND + 40, 210.5);
    private static final Vec3 BURIED = new Vec3(970.5, GROUND - 2, 210.5);

    static SelfTest.Seq scenario() {
        var flight = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("shapewright", "selftest_flight");
        SelfTest.Seq seq = new SelfTest.Seq("editor-goto");
        seq.onServerRun(p -> {
            p.server.getPlayerList().op(p.getGameProfile()); // the editor opens to an operator in survival
            p.setGameMode(GameType.SURVIVAL);
            p.removeAllEffects();
            p.setHealth(p.getMaxHealth());
            p.setNoGravity(false); // earlier scenarios leave it off
            p.teleportTo(p.serverLevel(), START.x, START.y, START.z, 0, 30);
        }).waitTicks(SelfTest.SETTLE)
                .run(() -> key(KeyBindings.openWorldEditor.getKey().getValue())).waitTicks(20)
                .run(() -> goTo(HIGH)).waitTicks(20)
                .check("no-flight-arrives-falling-slowly", () -> SelfTest.onServer(p -> {
                    List<String> fails = new ArrayList<>();
                    if (p.getX() != HIGH.x || p.getZ() != HIGH.z) fails.add("player at " + p.position());
                    if (!p.hasEffect(MobEffects.SLOW_FALLING)) fails.add("no slow falling");
                    if (p.getAbilities().flying) fails.add("flying");
                    return fails;
                }))
                // 40 blocks at slow falling's pace
                .waitTicks(150)
                .check("lands-unhurt", () -> SelfTest.onServer(p -> p.onGround() && p.getHealth() == p.getMaxHealth()
                        ? List.of() : List.of("on ground " + p.onGround() + ", health " + p.getHealth())))
                .onServerRun(p -> {
                    p.removeAllEffects();
                    p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT).addTransientModifier(
                            new AttributeModifier(flight, 1, AttributeModifier.Operation.ADD_VALUE));
                }).waitTicks(10)
                .run(() -> goTo(HIGH)).waitTicks(30)
                .check("attribute-flight-arrives-flying", () -> {
                    List<String> fails = new ArrayList<>(SelfTest.onServer(p -> p.getAbilities().flying
                            && !p.hasEffect(MobEffects.SLOW_FALLING) && Math.abs(p.getY() - (HIGH.y - p.getEyeHeight())) < 1
                            ? List.<String>of() : List.of("flying " + p.getAbilities().flying + " at " + p.position())));
                    if (!mc().player.getAbilities().flying) fails.add("the client dropped out of flight");
                    return fails;
                })
                .run(() -> goTo(BURIED)).waitTicks(20)
                .check("survival-is-not-put-in-blocks", () -> SelfTest.onServer(p -> p.getY() > GROUND + 20
                        ? List.of() : List.of("player at " + p.position())))
                .onServerRun(p -> {
                    p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT).removeModifier(flight);
                    p.getAbilities().flying = false;
                    p.onUpdateAbilities();
                    p.server.getPlayerList().deop(p.getGameProfile());
                    p.setGameMode(GameType.CREATIVE);
                })
                .run(EditorSession::close).waitTicks(5);
        return seq;
    }

    /** Puts the camera there and presses Go there. */
    private static void goTo(Vec3 at) {
        EditorSession.camera().place(at, 0, 30);
        press("goto");
    }
}
