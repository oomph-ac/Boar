package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTransformRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTrimRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.InvalidDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;

// The client's CraftHandlerSmithingTable: a smithing recipe made from the template, the base item and the addition.
public final class CraftHandlerSmithingTable extends CraftHandlerBase {
    CraftHandlerSmithingTable(final BoarPlayer player) {
        super(player);
    }

    // CraftHandlerSmithingTable::_handleCraftAction: one craft, which needs a base item and an addition.
    // A transform makes the recipe's result and a trim makes the base item.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftRecipeAction craft)) {
            return Craft.failed(action.getType() + ": not a smithing craft");
        }
        final ItemData template = this.uiItem(ContainerSlotType.SMITHING_TABLE_TEMPLATE);
        final ItemData base = this.uiItem(ContainerSlotType.SMITHING_TABLE_INPUT);
        final ItemData addition = this.uiItem(ContainerSlotType.SMITHING_TABLE_MATERIAL);
        if (ItemTransactionValidator.isEmpty(base) || ItemTransactionValidator.isEmpty(addition)) {
            return Craft.failed("CRAFT_RECIPE: a smithing craft without " + (ItemTransactionValidator.isEmpty(base) ? "a base item" : "an addition"));
        }

        // The result takes the base item's data, and the template and the addition of a transform choose its item. Those of a trim only need to fit the recipe.
        final RecipeData recipe = this.recipe(craft.getRecipeNetworkId());
        if (UnknownItem.is(base) || recipe instanceof SmithingTransformRecipeData && anyUnknown(template, addition)) {
            return Craft.unknown("CRAFT_RECIPE: a smithing craft from an item Boar does not know", 1, List.of(template, base, addition));
        }
        return switch (recipe) {
            case SmithingTransformRecipeData transform when fitsTemplate(transform.getTemplate(), template) && fits(transform.getBase().getDescriptor(), base)
                    && fits(transform.getAddition().getDescriptor(), addition) ->
                    Craft.items(List.of(withBaseData(transform.getResult(), base)), 1);
            case SmithingTrimRecipeData trim when fits(trim.getTemplate().getDescriptor(), template) && fits(trim.getBase().getDescriptor(), base) && fits(trim.getAddition().getDescriptor(), addition) ->
                    Craft.made(List.of(CraftResult.of(base)), 1);
            case null -> Craft.failed("CRAFT_RECIPE: unknown recipe " + craft.getRecipeNetworkId());
            default -> Craft.failed("CRAFT_RECIPE: the smithing table does not match recipe " + craft.getRecipeNetworkId() + " of type " + recipe.getType());
        };
    }

    // SmithingTransformRecipe::assemble: the result takes all the data of the base item, its enchantments too.
    private static ItemData withBaseData(final ItemData result, final ItemData base) {
        return base.getTag() == null ? result : result.toBuilder().tag(base.getTag()).build();
    }

    // SmithingTransformRecipe::matches: a recipe without a template takes any template.
    private static boolean fitsTemplate(final ItemDescriptorWithCount ingredient, final ItemData template) {
        return ingredient == null || ingredient.getDescriptor() instanceof InvalidDescriptor || fits(ingredient.getDescriptor(), template);
    }
}
