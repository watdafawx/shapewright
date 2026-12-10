package io.github.watdafawx.shapewright.drones.guide;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import vazkii.patchouli.api.PatchouliAPI;

/**
 * The guide book recipe: a Book plus any item tagged shapewright:guide_catalysts, shapeless. The mod item stays in the
 * crafting grid (like the milk bucket when making a cake), so getting the book never costs anything but the Book.
 * Remove data/shapewright/recipe/guide_book.json or edit the tag to change it.
 */
public class GuideBookRecipe extends CustomRecipe {
	public static final String MODID = "shapewright";
	public static final ResourceLocation BOOK = ResourceLocation.fromNamespaceAndPath(MODID, "drone_station_manual");
	public static final TagKey<Item> CATALYSTS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MODID, "guide_catalysts"));

	public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, MODID);
	public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<GuideBookRecipe>> SERIALIZER = SERIALIZERS.register("guide_book",
			() -> new SimpleCraftingRecipeSerializer<>(GuideBookRecipe::new));

	public static void register(IEventBus modEventBus) {
		SERIALIZERS.register(modEventBus);
	}

	public GuideBookRecipe(CraftingBookCategory category) {
		super(category);
	}

	@Override
	public boolean matches(CraftingInput input, Level level) {
		int books = 0, catalysts = 0;
		for (int i = 0; i < input.size(); i++) {
			ItemStack stack = input.getItem(i);
			if (stack.isEmpty())
				continue;
			if (stack.is(Items.BOOK))
				books++;
			else if (stack.is(CATALYSTS))
				catalysts++;
			else
				return false;
		}
		return books == 1 && catalysts == 1;
	}

	@Override
	public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
		return PatchouliAPI.get().getBookStack(BOOK);
	}

	@Override
	public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
		NonNullList<ItemStack> remaining = NonNullList.withSize(input.size(), ItemStack.EMPTY);
		for (int i = 0; i < input.size(); i++) {
			ItemStack stack = input.getItem(i);
			if (stack.is(CATALYSTS)) {
				ItemStack kept = stack.copy();
				kept.setCount(1);
				remaining.set(i, kept); // the mod item stays in the grid
			} else if (stack.hasCraftingRemainingItem()) {
				remaining.set(i, stack.getCraftingRemainingItem());
			}
		}
		return remaining;
	}

	@Override
	public boolean canCraftInDimensions(int width, int height) {
		return width * height >= 2;
	}

	@Override
	public RecipeSerializer<?> getSerializer() {
		return SERIALIZER.get();
	}
}
