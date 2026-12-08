package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.CraftingRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.TaggedCraftingData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;

// The client's StoneCutterContainerScreenValidator: a stonecutter recipe made from the item in the input slot, as many times as the client asks.
final class StoneCutterContainerScreenValidator extends CraftHandlerBase {
    StoneCutterContainerScreenValidator(final BoarPlayer player) {
        super(player);
    }

    // StoneCutterContainerScreenValidator::getCraftResult: a recipe that matches the input alone, and its first result once for each craft.
    // The client's screen lists only the recipes of the stonecutter tag.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftRecipeAction craft)) {
            return Craft.failed(action.getType() + ": not a stonecutter craft");
        }
        final int netId = craft.getRecipeNetworkId();
        final ItemData input = this.uiItem(ContainerSlotType.STONECUTTER_INPUT);
        final int numCrafts = Math.max(1, craft.getNumberOfRequestedCrafts());
        if (ItemTransactionValidator.isEmpty(input) || input.getCount() < numCrafts) {
            return Craft.failed("CRAFT_RECIPE: " + numCrafts + " crafts from " + ItemTransactionValidator.describe(input) + " in the stonecutter, recipeNetId=" + netId);
        }

        final RecipeData recipe = this.recipe(netId);
        if (!(recipe instanceof TaggedCraftingData tagged) || !"stonecutter".equals(tagged.getTag())) {
            return Craft.failed("CRAFT_RECIPE: recipe " + netId + " is not a stonecutter recipe");
        }
        // The input chooses the recipe.
        if (UnknownItem.is(input)) {
            return Craft.unknown("CRAFT_RECIPE: recipe " + netId + " from an item Boar does not know in the stonecutter", numCrafts, List.of(input));
        }
        final List<ItemData> grid = List.of(input);
        final boolean matches = switch (recipe) {
            case ShapelessRecipeData shapeless -> CraftHandlerCrafting.matchesShapeless(shapeless.getIngredients(), grid);
            case ShapedRecipeData shaped -> CraftHandlerCrafting.matchesShaped(shaped, grid, 1);
            default -> false;
        };
        if (!matches || ((CraftingRecipeData) recipe).getResults().isEmpty()) {
            return Craft.failed("CRAFT_RECIPE: " + ItemTransactionValidator.describe(input) + " does not make recipe " + netId + " in the stonecutter");
        }
        return Craft.items(List.of(((CraftingRecipeData) recipe).getResults().getFirst()), numCrafts);
    }
}
