package io.github.watdafawx.shapewright.drones;

import io.github.watdafawx.shapewright.drones.init.DroneItems;
import net.minecraft.world.entity.player.Player;
import top.theillusivec4.curios.api.CuriosApi;

/** Only loaded when Curios is present. The slot eye hides visuals without disabling the wand. */
public final class PersonalArray {
    private PersonalArray() {}

    public static boolean worn(Player player, boolean visible) {
        return CuriosApi.getCuriosInventory(player)
            .flatMap(inv -> inv.findFirstCurio(DroneItems.ARRAY.get()))
            .filter(slot -> !visible || slot.slotContext().visible()).isPresent();
    }
}
