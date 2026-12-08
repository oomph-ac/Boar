package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.mappings.item.Items;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftGrindstoneAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.ArrayList;
import java.util.List;

// The client's CraftHandlerGrindstone: one item stripped of its enchantments, or two of the same item repaired into one.
public final class CraftHandlerGrindstone extends CraftHandlerBase {
    // The curses of binding and of vanishing, which the grindstone leaves on the item.
    private static final List<Short> CURSES = List.of((short) 27, (short) 28);
    // The repair cost the grindstone gives an item for each number of curses (CraftHandlerGrindstone::_getResultItemWithNoEnchants).
    private static final int[] REPAIR_COSTS = {0, 1, 3};

    CraftHandlerGrindstone(final BoarPlayer player) {
        super(player);
    }

    // CraftHandlerGrindstone::getResultItem: no result for a stack of more than one item, for two different items, or for one item with nothing to take off.
    // The result keeps only the curses of the items, and an enchanted book becomes a plain book.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftGrindstoneAction)) {
            return Craft.failed(action.getType() + ": not a grindstone craft");
        }
        final ItemData input = this.uiItem(ContainerSlotType.GRINDSTONE_INPUT);
        final ItemData additional = this.uiItem(ContainerSlotType.GRINDSTONE_ADDITIONAL);
        if (anyUnknown(input, additional)) {
            return Craft.unknown("CRAFT_REPAIR_AND_DISENCHANT: an item Boar does not know in the grindstone", 1, List.of(input, additional));
        }
        final List<ItemData> items = new ArrayList<>(List.of(input, additional));
        items.removeIf(ItemTransactionValidator::isEmpty);
        if (items.isEmpty() || items.stream().anyMatch(item -> item.getCount() > 1)) {
            return Craft.failed("CRAFT_REPAIR_AND_DISENCHANT: no result of " + ItemTransactionValidator.describe(input) + " and " + ItemTransactionValidator.describe(additional));
        }
        final List<NbtMap> curses = items.stream().flatMap(item -> enchantments(item).stream()).filter(enchantment -> CURSES.contains(enchantment.getShort("id"))).toList();
        if (items.size() == 2) {
            // The client requires both items to take damage. Boar does not know which items do, but books never do.
            if (!ItemTransactionValidator.validate(input, additional) || this.is(input, Items.BOOK) || this.is(input, Items.ENCHANTED_BOOK)) {
                return Craft.failed("CRAFT_REPAIR_AND_DISENCHANT: repairs " + ItemTransactionValidator.describe(input) + " with " + ItemTransactionValidator.describe(additional));
            }
            return Craft.items(List.of(withEnchantments(input.getTag() != null ? input : additional, distinct(curses))), 1);
        }

        final ItemData item = items.getFirst();
        final NbtMap withCurses = withEnchantments(item.getTag(), distinct(curses));
        final NbtMap stripped = (withCurses == null ? NbtMap.builder() : withCurses.toBuilder()).putInt("RepairCost", REPAIR_COSTS[Math.min(curses.size(), 2)]).build();
        // The client looks for a trim only on the item in the input slot.
        final boolean trimmed = !ItemTransactionValidator.isEmpty(input) && input.getTag() != null && input.getTag().containsKey("Trim");
        if (trimmed || stripped.equals(item.getTag())) {
            return Craft.failed("CRAFT_REPAIR_AND_DISENCHANT: nothing to take off " + ItemTransactionValidator.describe(item));
        }
        if (this.is(item, Items.ENCHANTED_BOOK)) {
            return Craft.items(List.of(this.itemOf(Items.BOOK)), 1);
        }
        return Craft.items(List.of(item.toBuilder().tag(stripped).build()), 1);
    }

    // A curse has one level, so the same curse of both items is one curse.
    private static List<NbtMap> distinct(final List<NbtMap> curses) {
        return curses.stream().map(curse -> enchantment(curse.getShort("id"), 1)).distinct().toList();
    }
}
