package io.github.watdafawx.shapewright.drones.client;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import io.github.watdafawx.shapewright.drones.ae2.StationStatus;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/** Shared wording/colours for station status, used by the floating display and the GUI. */
public final class StationStatusText {

    private StationStatusText() {}

    public static final int RED = 0xFFFF5555;
    public static final int ORANGE = 0xFFFFAA00;
    public static final int YELLOW = 0xFFFFFF55;
    public static final int CYAN = 0xFF40E0FF;
    public static final int GREEN = 0xFF55FF55;
    public static final int GRAY = 0xFFAAAAAA;

    public static int color(StationStatus status) {
        return switch (status) {
            case OK -> GREEN;
            case NO_NETWORK, NO_POWER, NO_CHANNEL, CANT_CRAFT -> RED;
            case LOW_POWER, WAITING_ITEMS, NO_CRAFTING_CPU -> ORANGE;
            case CRAFTING -> CYAN;
        };
    }

    public static String headline(StationStatus status) {
        return switch (status) {
            case OK -> "ONLINE";
            case NO_NETWORK -> "NO ME NETWORK";
            case NO_POWER -> "NO POWER";
            case NO_CHANNEL -> "NO CHANNEL";
            case LOW_POWER -> "LOW POWER";
            case WAITING_ITEMS -> "WAITING FOR ITEMS";
            case CRAFTING -> "CRAFTING";
            case NO_CRAFTING_CPU -> "NO CRAFTING CPU";
            case CANT_CRAFT -> "CAN'T CRAFT";
        };
    }

    /** Game ticks as a short duration: "45s", "3m 05s", "1h 02m". */
    public static String duration(long ticks) {
        long seconds = Math.max(1, (ticks + 19) / 20);
        if (seconds < 60) return seconds + "s";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + "m " + String.format("%02d", seconds % 60) + "s";
        return (minutes / 60) + "h " + String.format("%02d", minutes % 60) + "m";
    }

    /** A one-line explanation, or null when there's nothing to add. */
    @Nullable
    public static Component detail(StationStatus status, @Nullable AEKey key, long amount) {
        Component name = key == null ? Component.literal("?") : key.getDisplayName();
        String count = key == null ? Long.toString(amount) : key.formatAmount(amount, AmountFormat.FULL);
        return switch (status) {
            case OK -> null;
            case NO_NETWORK -> Component.literal("Connect it to an ME network with a cable");
            case NO_POWER -> Component.literal("The ME network has no power");
            case NO_CHANNEL -> Component.literal("Needs a free ME channel");
            case LOW_POWER -> Component.literal("Not enough stored AE to fly the drones");
            case WAITING_ITEMS -> Component.literal("Need " + count + " x ").append(name);
            case CRAFTING -> name.copy().append(Component.literal(" x " + count));
            case NO_CRAFTING_CPU -> Component.literal("No free crafting CPU for ").append(name);
            case CANT_CRAFT -> name.copy().append(Component.literal(": missing ingredients"));
        };
    }
}
