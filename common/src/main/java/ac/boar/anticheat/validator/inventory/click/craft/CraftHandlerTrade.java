package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.compensated.cache.container.impl.TradeContainerCache;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.AutoCraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftRecipeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// The client's CraftHandlerTrade: a trade with a villager or a wandering trader, whose offers the server sent in UpdateTrade.
public final class CraftHandlerTrade extends CraftHandlerBase {
    // The ingredient slots of both trade screens.
    private static final List<ContainerSlotType> INGREDIENTS = List.of(ContainerSlotType.TRADE2_INGREDIENT_1, ContainerSlotType.TRADE2_INGREDIENT_2,
            ContainerSlotType.TRADE_INGREDIENT_1, ContainerSlotType.TRADE_INGREDIENT_2);

    @Nullable
    private final TradeContainerCache trade;

    CraftHandlerTrade(final BoarPlayer player, @Nullable final TradeContainerCache trade) {
        super(player);
        this.trade = trade;
    }

    // CraftHandlerTrade::_initResultItem: one result, the offer's sold item once for each trade.
    @Override
    Craft handleCraftAction(final ItemStackRequestAction action) {
        final int netId;
        final int numCrafts;
        switch (action) {
            case CraftRecipeAction craft -> {
                netId = craft.getRecipeNetworkId();
                numCrafts = Math.max(1, craft.getNumberOfRequestedCrafts());
            }
            // A CRAFT_RECIPE_AUTO trade is one trade.
            case AutoCraftRecipeAction auto -> {
                netId = auto.getRecipeNetworkId();
                numCrafts = 1;
            }
            default -> {
                return Craft.failed(action.getType() + ": not a trade");
            }
        }
        if (this.trade == null) {
            // The result is an item Boar does not know, as no ingredient is the item an offer sells.
            return Craft.unknown(action.getType() + ": a trade whose offers Boar did not get", 1, List.of());
        }
        final NbtMap offer = this.merchantRecipe(netId);
        if (offer == null) {
            return Craft.failed(action.getType() + ": no trade offer " + netId);
        }
        final int maxUses = offer.getInt("maxUses", -1);
        if (maxUses >= 0 && offer.getInt("uses") + numCrafts > maxUses) {
            return Craft.failed(action.getType() + ": " + numCrafts + " trades of offer " + netId + ", used " + offer.getInt("uses") + " of " + maxUses + " times");
        }
        // Trade2ContainerManagerController::_consumeIngredients takes the count of each item the offer buys from the ingredient slots, once for each trade.
        if (action instanceof CraftRecipeAction) {
            final List<ItemData> ingredients = INGREDIENTS.stream().map(this::uiItem).toList();
            for (final Map.Entry<String, Integer> price : prices(offer).entrySet()) {
                final String name = price.getKey();
                final int held = ingredients.stream().filter(item -> isNamed(item, name)).mapToInt(ItemData::getCount).sum();
                if (held < numCrafts * price.getValue()) {
                    return Craft.failed(action.getType() + ": " + numCrafts + " trades of offer " + netId + " with " + held + " " + name);
                }
            }
        }
        final NbtMap sell = offer.getCompound("sell");
        return Craft.made(List.of(CraftResult.named(sell.getString("Name"), sell.getByte("Count") * numCrafts, sell.containsKey("tag") ? sell.getCompound("tag") : null)), 1);
    }

    // The count of each item the offer buys, by name. An empty or air entry buys nothing.
    private static Map<String, Integer> prices(final NbtMap offer) {
        final Map<String, Integer> prices = new HashMap<>();
        for (final String key : List.of("buyA", "buyB")) {
            final NbtMap item = offer.containsKey(key) ? offer.getCompound(key) : null;
            if (item != null && !item.getString("Name", "").isEmpty() && !"minecraft:air".equals(item.getString("Name")) && item.getByte("Count") > 0) {
                prices.merge(item.getString("Name"), (int) item.getByte("Count"), Integer::sum);
            }
        }
        return prices;
    }

    // CraftHandlerTrade::_getMerchantRecipeFromNetId
    @Nullable
    private NbtMap merchantRecipe(final int netId) {
        final NbtMap offers = this.trade.getOffers();
        if (offers == null) {
            return null;
        }
        for (final NbtMap offer : offers.getList("Recipes", NbtType.COMPOUND)) {
            if (offer.getInt("netId") == netId) {
                return offer;
            }
        }
        return null;
    }
}
