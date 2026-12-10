package io.github.watdafawx.shapewright.compat.jei;

import io.github.watdafawx.shapewright.Constants;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IBookmarkManager;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/** Only ever loaded by JEI itself. */
@JeiPlugin
public class ShapewrightJeiPlugin implements IModPlugin {

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "jei");
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        try {
            IBookmarkManager bookmarks = runtime.getBookmarkManager();
            IIngredientManager ingredients = runtime.getIngredientManager();
            JeiBookmarks.setBackend(new JeiBookmarks.Backend() {
                private Optional<ITypedIngredient<ItemStack>> typed(Item item) {
                    return ingredients.createTypedIngredient(VanillaTypes.ITEM_STACK, new ItemStack(item), true);
                }

                @Override
                public boolean contains(Item item) {
                    return typed(item).map(bookmarks::contains).orElse(false);
                }

                @Override
                public boolean add(Item item) {
                    return typed(item).map(bookmarks::add).orElse(false);
                }

                @Override
                public void remove(Item item) {
                    typed(item).ifPresent(bookmarks::remove);
                }
            });
        } catch (LinkageError e) {
            // Older JEI versions have no bookmark API
            Constants.LOG.warn("[Shapewright] This JEI version cannot add bookmarks; update JEI to use that button");
        }
    }

    @Override
    public void onRuntimeUnavailable() {
        JeiBookmarks.setBackend(null);
    }
}
