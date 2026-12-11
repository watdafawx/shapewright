package io.github.watdafawx.shapewright.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * Draws living builds: walls, railings, stairs and bridges that stay editable. All the behaviour is
 * client input ({@code living.client.LivingClient}) and server edits ({@code living.server.LivingServer}).
 */
public class WrightHammerItem extends Item {

    public WrightHammerItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.shapewright.wright_hammer.desc").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.shapewright.wright_hammer.desc2").withStyle(ChatFormatting.DARK_GRAY));
    }
}
