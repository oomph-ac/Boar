package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.mappings.item.Items;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.EnchantData;
import org.cloudburstmc.protocol.bedrock.data.inventory.EnchantOptionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

// The client's CraftHandlerEnchant: one of the enchanting table's options applied to the item in its input slot.
public final class CraftHandlerEnchant extends CraftHandlerBase {
    CraftHandlerEnchant(final BoarPlayer player) {
        super(player);
    }

    // CraftHandlerEnchant::_handleCraftAction: the option the server sent in PlayerEnchantOptions with the recipe's network ID, applied to the input item.
    // A book becomes one enchanted book with the option's enchantments only.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftRecipeAction craft)) {
            return Craft.failed(action.getType() + ": not an enchantment");
        }
        final ItemData input = this.uiItem(ContainerSlotType.ENCHANTING_INPUT);
        if (ItemTransactionValidator.isEmpty(input)) {
            return Craft.failed("CRAFT_RECIPE: an enchantment without an item in the enchanting table");
        }
        final List<EnchantOptionData> options = this.inventory().getEnchantOptions();
        final int index = IntStream.range(0, options.size()).filter(i -> options.get(i).getEnchantNetId() == craft.getRecipeNetworkId()).findFirst().orElse(-1);
        if (index < 0) {
            return Craft.failed("CRAFT_RECIPE: no enchant option " + craft.getRecipeNetworkId());
        }
        // EnchantingContainerManagerController::enchantResult takes as many lapis as the option's place in the list, outside creative.
        final ItemData lapis = this.uiItem(ContainerSlotType.ENCHANTING_MATERIAL);
        final boolean isLapis = this.is(lapis, Items.LAPIS_LAZULI) || UnknownItem.is(lapis);
        if (this.player.actorGameType.gameType != GameType.CREATIVE && (!isLapis || lapis.getCount() < index + 1)) {
            return Craft.failed("CRAFT_RECIPE: enchant option " + index + " with " + ItemTransactionValidator.describe(lapis));
        }
        if (UnknownItem.is(input)) {
            return Craft.unknown("CRAFT_RECIPE: an enchantment of an item Boar does not know", 1, List.of(input));
        }
        final EnchantOptionData option = options.get(index);

        final List<NbtMap> enchants = Stream.of(option.getEnchants0(), option.getEnchants1(), option.getEnchants2()).flatMap(List::stream)
                .map((EnchantData enchant) -> enchantment(enchant.getType(), enchant.getLevel())).toList();
        if (this.is(input, Items.BOOK)) {
            return Craft.items(List.of(withEnchantments(this.itemOf(Items.ENCHANTED_BOOK), ItemEnchants.applyEnchant(List.of(), enchants))), 1);
        }
        return Craft.items(List.of(withEnchantments(input, ItemEnchants.applyEnchant(enchantments(input), enchants))), 1);
    }
}
