package ac.boar.anticheat.validator.inventory.click.craft;

import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.TradeContainerCache;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftCreativeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CraftResultsDeprecatedAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.CreateAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.LabTableCombineAction;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// The client's ItemStackRequestActionCraftHandler: the craft action of one item stack request, the results it makes, and the created output slot they go through.
public final class ItemStackRequestActionCraftHandler {
    private final BoarPlayer player;
    // The strings of the request, for the anvil's new name.
    private final String[] strings;
    @Nullable
    private final CraftHandlerBase craftHandler;

    private boolean crafted;
    private boolean failed;
    // The results of one craft as Boar computes them, or null when it cannot.
    @Nullable
    private List<CraftResult> computed;
    // The items a craft whose results Boar cannot compute is made of.
    private List<ItemData> inputs = List.of();
    // The items of the results, once Boar knows them.
    @Nullable
    private List<ItemCache> results;
    private boolean claimed;
    private int numCrafts = 1;
    // For each result, the items of all crafts that are not taken from the created output yet.
    private int[] left = new int[0];
    // The result the created output holds, or -1 for none.
    private int outputIndex = -1;

    public ItemStackRequestActionCraftHandler(final BoarPlayer player, final String[] strings) {
        this.player = player;
        this.strings = strings;
        this.craftHandler = craftHandlerFor(player);
    }

    // ItemStackRequestActionCraftHandler::onContainerScreenOpen. The anvil, the stonecutter, the cartography table and the lab table have no craft handler: the client's screen validation crafts for them.
    @Nullable
    private static CraftHandlerBase craftHandlerFor(final BoarPlayer player) {
        final ContainerCache open = player.compensatedInventory.openContainer;
        return switch (open == null ? ContainerType.INVENTORY : open.getType()) {
            case INVENTORY -> new CraftHandlerCrafting(player, false);
            case WORKBENCH -> new CraftHandlerCrafting(player, true);
            case ENCHANTMENT -> new CraftHandlerEnchant(player);
            case TRADE -> new CraftHandlerTrade(player, open instanceof TradeContainerCache trade ? trade : null);
            case LOOM -> new CraftHandlerLoom(player);
            case GRINDSTONE -> new CraftHandlerGrindstone(player);
            case SMITHING_TABLE -> new CraftHandlerSmithingTable(player);
            default -> null;
        };
    }

    public CraftCheck handleCraftAction(final ItemStackRequestAction action) {
        if (this.crafted) {
            return CraftCheck.failed(action.getType() + ": a second craft action in the request");
        }
        this.crafted = true;

        final Craft craft;
        if (action instanceof CraftCreativeAction) {
            // Boar takes creative items in any screen, though the client takes them only where it crafts, so that a creative player is never flagged for the screen.
            craft = new CraftHandlerCrafting(this.player, false).handleCraftAction(action);
        } else if (this.craftHandler != null) {
            craft = this.craftHandler.handleCraftAction(action);
        } else {
            craft = this.tryCraft(action);
        }

        if (craft.failure() != null) {
            this.failed = true;
            return CraftCheck.failed(craft.failure());
        }
        this.numCrafts = craft.numCrafts();
        if (craft.results() == null) {
            this.inputs = craft.inputs();
            return CraftCheck.unchecked(craft.unknown());
        }
        this.computed = craft.results();
        if (this.computed.stream().allMatch(result -> result.item() != null)) {
            this.setResults(this.computed.stream().map(CraftResult::item).toList());
        }
        if (action instanceof CraftCreativeAction) {
            // The client fills the created output to the item's max stack size, which Boar does not know.
            Arrays.fill(this.left, Integer.MAX_VALUE);
        }
        return CraftCheck.CHECKED;
    }

    // ItemStackRequestActionHandler::tryCraft, the craft of the screens that the client's ContainerScreenValidationCrafting checks.
    private Craft tryCraft(final ItemStackRequestAction action) {
        final ContainerCache open = this.player.compensatedInventory.openContainer;
        final ContainerType screen = open == null ? ContainerType.INVENTORY : open.getType();
        return switch (screen) {
            case STONECUTTER -> new StoneCutterContainerScreenValidator(this.player).handleCraftAction(action);
            case ANVIL -> new AnvilContainerScreenValidator(this.player, this.strings).handleCraftAction(action);
            // ScreenHandlerLabTable: the lab table destroys its inputs and makes its result in the world once the request ends.
            case LAB_TABLE -> action instanceof LabTableCombineAction ? Craft.made(List.of(), 1) : Craft.failed(action.getType() + ": not a lab table craft");
            // Boar cannot compute these results: the cartography table's are map recipes, which need the server's maps.
            case CARTOGRAPHY -> Craft.unknown(action.getType() + ": the result of a craft at the " + screen, 1,
                    this.uiItems(ContainerSlotType.CARTOGRAPHY_INPUT, ContainerSlotType.CARTOGRAPHY_ADDITIONAL));
            case COMPOUND_CREATOR, ELEMENT_CONSTRUCTOR, MATERIAL_REDUCER -> Craft.unknown(action.getType() + ": the result of a craft at the " + screen, 1,
                    this.uiItems(ContainerSlotType.COMPOUND_CREATOR_INPUT, ContainerSlotType.MATERIAL_REDUCER_INPUT));
            default -> Craft.failed(action.getType() + ": no craft in the screen " + screen);
        };
    }

    private List<ItemData> uiItems(final ContainerSlotType... types) {
        final List<ItemData> items = new ArrayList<>();
        for (int slot = 0; slot < PlayerUIContainerCache.SIZE; slot++) {
            for (final ContainerSlotType type : types) {
                if (PlayerUIContainerCache.isSlotOf(type, slot)) {
                    items.add(this.player.compensatedInventory.playerUIContainer.get(slot).getData());
                }
            }
        }
        return items;
    }

    // ItemStackRequestActionCraftHandler::handleCraftResults: the client names the results of one craft.
    // Boar flags a result that is not the item, the count or the enchantments it computes, and models its own result. When it cannot compute the results, it takes the client's item
    // only when an input is that item, with the enchantments the inputs give it, and otherwise an item it does not know.
    public CraftCheck handleCraftResults(final CraftResultsDeprecatedAction action) {
        if (!this.crafted || this.failed) {
            return CraftCheck.failed("CRAFT_RESULTS: no craft action before it that Boar accepts");
        }
        if (this.claimed) {
            return CraftCheck.failed("CRAFT_RESULTS: a second list of results");
        }
        this.claimed = true;

        final List<ItemData> claimed = Arrays.asList(action.getResultItems());
        if (claimed.isEmpty() || claimed.stream().anyMatch(ItemTransactionValidator::isEmpty)) {
            return CraftCheck.failed("CRAFT_RESULTS: an empty result");
        }
        if (this.computed == null) {
            this.setResults(claimed.stream().map(item -> {
                if (this.inputs.stream().noneMatch(input -> CraftHandlerBase.sameItem(input, item))) {
                    return UnknownItem.of(item.getCount());
                }
                final List<NbtMap> foreign = CraftHandlerBase.foreignEnchantments(item, this.inputs);
                return CraftHandlerBase.withEnchantments(item, CraftHandlerBase.enchantments(item).stream().filter(enchantment -> !foreign.contains(enchantment)).toList());
            }).toList());
            return CraftCheck.CHECKED;
        }

        if (claimed.size() != this.computed.size()) {
            return CraftCheck.failed("CRAFT_RESULTS: " + claimed.size() + " results, the craft makes " + this.computed.size());
        }
        final boolean creative = this.player.actorGameType.gameType == GameType.CREATIVE;
        for (int i = 0; i < claimed.size(); i++) {
            final CraftResult made = this.computed.get(i);
            final ItemData named = claimed.get(i);
            if (!made.matches(named) || named.getCount() != made.count() && !creative) {
                return CraftCheck.failed("CRAFT_RESULTS: unexpected result item " + ItemTransactionValidator.describe(named) + ", the craft makes " + made.describe());
            }
            final List<NbtMap> enchantments = CraftHandlerBase.enchantments(named);
            if (!creative && !CraftHandlerBase.sameEnchantments(enchantments, CraftHandlerBase.enchantments(made.tag()))) {
                return CraftCheck.failed("CRAFT_RESULTS: result " + ItemTransactionValidator.describe(named) + " with enchantments " + CraftHandlerBase.describe(enchantments)
                        + ", the craft gives " + CraftHandlerBase.describe(CraftHandlerBase.enchantments(made.tag())));
            }
        }
        if (this.results == null) {
            final List<ItemData> items = new ArrayList<>();
            for (int i = 0; i < claimed.size(); i++) {
                items.add(this.computed.get(i).itemFor(claimed.get(i)));
            }
            this.setResults(items);
        }
        return CraftCheck.CHECKED;
    }

    // ItemStackRequestActionCraftHandler::_setCreatedItemOutputSlot for a CREATE action: the created output must be empty or already hold this result, as the recipe book sends a CREATE before each stack it takes (CraftingContainerManagerController::autoCraftItem).
    public CraftCheck handleCreate(final CreateAction action) {
        if (!this.crafted || this.failed) {
            return CraftCheck.failed("CREATE: no craft action before it that Boar accepts");
        }
        if (this.results == null) {
            return CraftCheck.unchecked("CREATE: the results of the craft are not known");
        }
        final int index = action.getSlot();
        if (index < 0 || index >= this.results.size()) {
            return CraftCheck.failed("CREATE: result " + index + " of " + this.results.size());
        }
        if (this.outputIndex >= 0 && this.outputIndex != index && this.left[this.outputIndex] > 0) {
            return CraftCheck.failed("CREATE: the created output still holds result " + this.outputIndex);
        }
        this.outputIndex = index;
        return CraftCheck.CHECKED;
    }

    // EnchantingContainerManagerModel::recalculateOptions: the client drops the enchanting table's options once it enchants, and waits for the server's new ones.
    public void accepted() {
        if (this.crafted && !this.failed && this.craftHandler instanceof CraftHandlerEnchant) {
            this.player.compensatedInventory.setEnchantOptions(List.of());
        }
    }

    // The item in the created output, or null when Boar does not know it.
    @Nullable
    public ItemCache createdOutput() {
        if (this.failed) {
            return ItemCache.AIR;
        }
        if (this.results == null) {
            return null;
        }
        if (this.outputIndex < 0 || this.left[this.outputIndex] <= 0) {
            return ItemCache.AIR;
        }
        return this.results.get(this.outputIndex).clone().count(this.left[this.outputIndex]);
    }

    public void takeCreatedOutput(final int count) {
        if (this.outputIndex >= 0) {
            this.left[this.outputIndex] = Math.max(0, this.left[this.outputIndex] - count);
        }
    }

    // ItemStackRequestActionCraftHandler::_initCraftResults: the client may take all crafts of each result, and a single result goes to the created output by itself.
    private void setResults(final List<ItemData> results) {
        this.results = new ArrayList<>();
        this.left = new int[results.size()];
        for (int i = 0; i < results.size(); i++) {
            this.results.add(ItemCache.build(this.player.compensatedInventory, results.get(i)));
            this.left[i] = results.get(i).getCount() * this.numCrafts;
        }
        this.outputIndex = results.size() == 1 ? 0 : -1;
    }
}
