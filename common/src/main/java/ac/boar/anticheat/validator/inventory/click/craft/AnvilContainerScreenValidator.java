package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.mappings.item.Items;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeOptionalAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;

// The client's AnvilContainerScreenValidator: the item in the input slot repaired, combined or renamed, or a map recipe.
final class AnvilContainerScreenValidator extends CraftHandlerBase {
    AnvilContainerScreenValidator(final BoarPlayer player) {
        super(player);
    }

    // AnvilContainerScreenValidator::getCraftResult: without a recipe the result is the input stack, repaired, combined or renamed.
    // The client reads the recipe only for a filled map with a material, and such a map recipe needs the server's maps.
    // A material of the same item or an enchanted book gives its enchantments (EnchantUtils::combineEnchantedItems), and a repair material gives none.
    // Boar does not know which materials repair which items, so it takes any other material as one.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftRecipeOptionalAction craft)) {
            return Craft.failed(action.getType() + ": not an anvil craft");
        }
        final ItemData input = this.uiItem(ContainerSlotType.ANVIL_INPUT);
        final ItemData material = this.uiItem(ContainerSlotType.ANVIL_MATERIAL);
        if (ItemTransactionValidator.isEmpty(input)) {
            return Craft.failed("CRAFT_RECIPE_OPTIONAL: an anvil craft without an item in the input slot");
        }
        if (anyUnknown(input, material)) {
            return Craft.unknown("CRAFT_RECIPE_OPTIONAL: an item Boar does not know in the anvil", 1, List.of(input, material));
        }
        if (this.is(input, Items.FILLED_MAP) && !ItemTransactionValidator.isEmpty(material)) {
            return Craft.unknown("CRAFT_RECIPE_OPTIONAL: the result of map recipe " + craft.getRecipeNetworkId() + " in the anvil", 1, List.of(input, material));
        }
        if (!sameItem(input, material) && !this.is(material, Items.ENCHANTED_BOOK)) {
            return Craft.items(List.of(input), 1);
        }
        return Craft.items(List.of(withEnchantments(input, ItemEnchants.applyEnchant(enchantments(input), enchantments(material)))), 1);
    }
}
