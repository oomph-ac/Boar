package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftLoomAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;

import java.util.List;

// The client's CraftHandlerLoom: a pattern dyed onto the banners in the loom's input slot.
public final class CraftHandlerLoom extends CraftHandlerBase {
    CraftHandlerLoom(final BoarPlayer player) {
        super(player);
    }

    // CraftHandlerLoom::_handleCraftAction: one banner and one dye for each craft, and the result is that many of the input banner with the pattern added.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        if (!(action instanceof CraftLoomAction loom)) {
            return Craft.failed(action.getType() + ": not a loom craft");
        }
        // Older protocols do not send the number of crafts.
        final int numCrafts = Math.max(1, loom.getTimesCrafted());
        final ItemData banner = this.uiItem(ContainerSlotType.LOOM_INPUT);
        final ItemData dye = this.uiItem(ContainerSlotType.LOOM_DYE);
        // By the Bedrock name, as Boar's item references are Java items on Geyser, where a banner of each color is an item of its own.
        if (!isNamed(banner, "minecraft:banner") || ItemTransactionValidator.isEmpty(dye) || banner.getCount() < numCrafts || dye.getCount() < numCrafts) {
            return Craft.failed("CRAFT_LOOM: " + numCrafts + " crafts from " + ItemTransactionValidator.describe(banner) + " and " + ItemTransactionValidator.describe(dye));
        }
        if (UnknownItem.is(banner)) {
            return Craft.unknown("CRAFT_LOOM: a pattern on an item Boar does not know", 1, List.of(banner));
        }
        return Craft.items(List.of(banner.toBuilder().count(numCrafts).build()), 1);
    }
}
