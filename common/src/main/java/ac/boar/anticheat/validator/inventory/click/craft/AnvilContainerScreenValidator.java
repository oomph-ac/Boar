package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.mappings.item.Items;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeOptionalAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;

// The client's AnvilContainerScreenValidator: the item in the input slot repaired, combined or renamed, or a map recipe.
final class AnvilContainerScreenValidator extends CraftHandlerBase {
    // The strings of the request, where the craft action finds the new name.
    private final String[] strings;

    AnvilContainerScreenValidator(final BoarPlayer player, final String[] strings) {
        super(player);
        this.strings = strings;
    }

    // AnvilContainerScreenValidator::getCraftResult 0x10953d39c: without a recipe the result is the input stack, repaired, combined or renamed.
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
        final boolean withMaterial = !ItemTransactionValidator.isEmpty(material);
        if (this.is(input, Items.FILLED_MAP) && withMaterial) {
            return Craft.unknown("CRAFT_RECIPE_OPTIONAL: the result of map recipe " + craft.getRecipeNetworkId() + " in the anvil", 1, List.of(input, material));
        }
        final NbtMap display = input.getTag() == null ? null : input.getTag().getCompound("display", null);
        if (display != null && display.containsKey("Name") && !(display.get("Name") instanceof String)) {
            return Craft.unknown("CRAFT_RECIPE_OPTIONAL: an anvil craft of an item whose name is not text", 1, List.of(input, material));
        }

        final ItemData worked = !withMaterial || !sameItem(input, material) && !this.is(material, Items.ENCHANTED_BOOK)
                ? input : withEnchantments(input, ItemEnchants.applyEnchant(enchantments(input), enchantments(material)));
        final NbtMapBuilder tag = worked.getTag() == null ? NbtMap.builder() : worked.getTag().toBuilder();

        // A new name replaces the custom name and drops a FilteredName (ItemStackBase::setCustomName), no name takes the custom name away (ItemStackBase::resetHoverName),
        // and the custom name itself changes nothing. The client leaves out a name equal to the item's default name (AnvilContainerManagerController::_createCraftItem),
        // so a name on an item without a custom one renames it.
        final String name = this.name(craft.getFilteredStringIndex());
        final String customName = display == null ? null : (String) display.get("Name");
        final boolean renamed = name.isEmpty() ? customName != null : !name.equals(customName);
        if (renamed) {
            final NbtMapBuilder newDisplay = display == null ? NbtMap.builder() : display.toBuilder();
            newDisplay.remove("FilteredName");
            if (name.isEmpty()) {
                newDisplay.remove("Name");
            } else {
                newDisplay.putString("Name", name);
            }
            if (newDisplay.isEmpty()) {
                tag.remove("display");
            } else {
                tag.putCompound("display", newDisplay.build());
            }
        } else if (!withMaterial) {
            // The client makes no result then and the server refuses the craft, which undoes Boar's. Boar does not flag it, as it has not read the client's preview.
            return Craft.items(List.of(input), 1);
        }

        // The result keeps the input's RepairCost after a rename alone, and otherwise takes the higher of both inputs' twice over, plus one (ItemStackBase::setRepairCost).
        final int repairCost = withMaterial ? Math.max(repairCost(input), repairCost(material)) * 2 + 1 : repairCost(input);
        tag.putInt("RepairCost", repairCost);
        return Craft.items(List.of(worked.toBuilder().tag(tag.build()).build()), 1);
    }

    // The request's string at this index, or no name when there is none (ItemStackRequestScope::addRequestToFilterString).
    private String name(final int index) {
        return index >= 0 && index < this.strings.length ? this.strings[index] : "";
    }

    // ItemStackBase::getBaseRepairCost 0x1098c4db4: the RepairCost when it is an int, and 0 otherwise.
    private static int repairCost(final ItemData item) {
        return item.getTag() != null && item.getTag().get("RepairCost") instanceof Integer cost ? cost : 0;
    }
}
