package ac.boar.anticheat.validator.inventory.click;

import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.ArmorContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.DefaultDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.InvalidDescriptor;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.*;

import java.util.ArrayList;
import java.util.List;

@RequiredArgsConstructor
public class ItemRequestProcessor {
    private final BoarPlayer player;

    private final List<ItemCache> queuedItems = new ArrayList<>();

    // Collects the reason of every failed action across the whole packet.
    // Used for debug output when mitigations are off. Failures do not stop
    // processing, so the compensated inventory keeps tracking like before.
    @Getter
    private final List<String> failReasons = new ArrayList<>();

    @Getter
    private final List<String> skippedReasons = new ArrayList<>();

    private int requestId;
    // Whether the request has an action that makes an item, the only kind after which the client names the created output.
    private boolean creates;

    private boolean fail(final String reason) {
        this.failReasons.add(reason);
        return false;
    }

    private boolean skip(final String reason) {
        this.skippedReasons.add(reason);
        return true;
    }

    private static boolean slotOutOfBounds(final ContainerCache cache, final int slot) {
        return cache == null || !cache.holdsSlot(slot);
    }

    public boolean processAll(final ItemStackRequest request) {
        final int before = this.failReasons.size();
        final int skippedBefore = this.skippedReasons.size();
        this.requestId = request.getRequestId();
        this.creates = false;
        for (final ItemStackRequestAction action : request.getActions()) {
            this.creates |= switch (action.getType()) {
                case CRAFT_RECIPE, CRAFT_RECIPE_AUTO, CRAFT_CREATIVE, CRAFT_RECIPE_OPTIONAL, CRAFT_REPAIR_AND_DISENCHANT, CRAFT_LOOM, CRAFT_NON_IMPLEMENTED_DEPRECATED,
                     LAB_TABLE_COMBINE, CREATE -> true;
                default -> false;
            };
        }

        if (player.gameType != GameType.CREATIVE) {
            boolean hasCraft = false;
            boolean hasConsume = false;
            for (final ItemStackRequestAction action : request.getActions()) {
                hasCraft |= action.getType() == ItemStackRequestActionType.CRAFT_RECIPE;
                hasConsume |= action.getType() == ItemStackRequestActionType.CONSUME;
            }

            if (hasCraft && !hasConsume) {
                this.failReasons.add("request " + request.getRequestId() + ": CRAFT_RECIPE without CONSUME actions");
            }
        }

        for (int i = 0; i < request.getActions().length; i++) {
            final ItemStackRequestAction action = request.getActions()[i];
            final int actionStart = this.failReasons.size();
            try {
                if (!this.handle(action)) {
                    // We ignore this... for now! The failReasons list still records why it failed.
                }
            } catch (Exception exception) {
                // Honestly, this inventory handling system is actually just half-baked system and I never actually
                // got the motivation to finish it, if you want to, feel free to PR. But for now
                // I'm just going to leave it as it is, it's good enough *for now*.
                this.failReasons.add(action.getType() + ": threw " + exception.getClass().getSimpleName() + ": " + exception.getMessage());
                player.fault("item stack action " + action.getType(), exception);
            }

            // Tag reasons from this action with the request id and action index for the log.
            for (int j = actionStart; j < this.failReasons.size(); j++) {
                this.failReasons.set(j, "request " + request.getRequestId() + " action " + i + ": " + this.failReasons.get(j));
            }
        }

        this.queuedItems.clear();

        if (this.failReasons.size() != before || this.skippedReasons.size() != skippedBefore) {
            player.compensatedInventory.markUnchecked(request.getRequestId());
        }
        return this.failReasons.size() == before;
    }

    public boolean handle(final ItemStackRequestAction action) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final ItemStackRequestActionType type = action.getType();
        for (final ItemStackRequestSlotData slot : slotsOf(action)) {
            final boolean createdOutput = slot.getContainer() == ContainerSlotType.CREATED_OUTPUT;
            if (createdOutput ? !this.creates || slot.getSlot() != PlayerUIContainerCache.CREATED_OUTPUT_SLOT : !isClientSlot(inventory, slot.getContainer(), slot.getSlot())) {
                return fail(type + ": the client never names slot " + slot.getSlot() + " of " + slot.getContainer());
            }
        }

        switch (type) {
            case CRAFT_CREATIVE -> {
                if (player.gameType != GameType.CREATIVE) {
                    return fail("CRAFT_CREATIVE: not in creative, gameType=" + player.gameType);
                }

                final CraftCreativeAction creativeAction = (CraftCreativeAction) action;
                final ItemData item = inventory.getCreativeData().get(creativeAction.getCreativeItemNetworkId());
                if (item == null) {
                    return fail("CRAFT_CREATIVE: unknown creative item network id " + creativeAction.getCreativeItemNetworkId());
                }

                // Creative item yay! Also, we have to grab the item definition we stored instead of
                // the one player send to prevent they send some weird shit item to try anything funny.
                this.queuedItems.add(ItemCache.build(inventory, item));
            }

            case CRAFT_RECIPE -> {
                final CraftRecipeAction craftAction = (CraftRecipeAction) action;
                final ContainerCache grid = inventory.playerUIContainer;
                final boolean workbench = inventory.openContainer != null && inventory.openContainer.getType() == ContainerType.WORKBENCH;
                {
                    final RecipeData rawRecipe = inventory.getCraftingData().get(craftAction.getRecipeNetworkId());
                    if (rawRecipe == null) {
                        // System.out.println("No recipe found!");
                        break;
                    }

                    final List<ItemData> ingredients = new ArrayList<>();
                    final int firstSlot = workbench ? PlayerUIContainerCache.CRAFTING_3X3_FIRST_SLOT : PlayerUIContainerCache.CRAFTING_2X2_FIRST_SLOT;
                    for (int i = 0; i < (workbench ? 9 : 4); i++) {
                        ingredients.add(grid.get(firstSlot + i).getData());
                    }

                    List<ItemData> results = null;
                    if (!workbench) {
                        final List<ItemDescriptorWithCount> needed = rawRecipe instanceof ShapelessRecipeData shapeless2
                                ? shapeless2.getIngredients()
                                : rawRecipe instanceof ShapedRecipeData shaped2 ? shaped2.getIngredients() : null;
                        if (needed == null) {
                            break;
                        }

                        for (final ItemDescriptorWithCount descriptor : needed) {
                            if (!(descriptor.getDescriptor() instanceof DefaultDescriptor defaultDescriptor)) {
                                continue;
                            }

                            boolean found = false;
                            for (final ItemData item : ingredients) {
                                if (ItemTransactionValidator.validate(item.getDefinition(), defaultDescriptor.getItemId())) {
                                    found = true;
                                }
                            }

                            if (!found) {
                                return fail("CRAFT_RECIPE(grid): missing ingredient "
                                        + ItemTransactionValidator.describe(defaultDescriptor.getItemId())
                                        + ", recipeNetId=" + craftAction.getRecipeNetworkId());
                            }
                        }

                        results = rawRecipe instanceof ShapelessRecipeData shapeless3
                                ? shapeless3.getResults()
                                : ((ShapedRecipeData) rawRecipe).getResults();
                        for (final ItemData data : results) {
                            this.queuedItems.add(ItemCache.build(inventory, data));
                        }
                        break;
                    }

                    // Simple silly crafting validation.
                    if (rawRecipe instanceof ShapelessRecipeData shapeless) {
                        for (final ItemDescriptorWithCount descriptor : shapeless.getIngredients()) {
                            if (descriptor.getDescriptor() instanceof DefaultDescriptor defaultDescriptor) {
                                boolean valid = false;
                                for (final ItemData item : ingredients) {
                                    if (ItemTransactionValidator.validate(item.getDefinition(), defaultDescriptor.getItemId())) {
                                        valid = true;
                                    }
                                }

                                if (!valid) {
                                    // System.out.println("INVALID CRAFTING - SHAPELESS - INGREDIENTS!");
                                    return fail("CRAFT_RECIPE(shapeless): missing ingredient "
                                            + ItemTransactionValidator.describe(defaultDescriptor.getItemId())
                                            + ", recipeNetId=" + craftAction.getRecipeNetworkId());
                                }
                            }
                        }

                        results = shapeless.getResults();
                    } else if (rawRecipe instanceof ShapedRecipeData shaped) {
                        final List<ItemDefinition> predictedIngredients = new ArrayList<>();

                        for (final ItemDescriptorWithCount descriptor : shaped.getIngredients()) {
                            if (descriptor.getDescriptor() instanceof DefaultDescriptor defaultDescriptor) {
                                predictedIngredients.add(defaultDescriptor.getItemId());
                            } else if (descriptor.getDescriptor() instanceof InvalidDescriptor) {
                                predictedIngredients.add(ItemDefinition.AIR);
                            }
                        }

                        for (int i = 0; i < predictedIngredients.size(); i++) {
                            final ItemDefinition predicted = predictedIngredients.get(i);
                            final ItemDefinition claimed = ingredients.get(i).getDefinition();

                            if (!ItemTransactionValidator.validate(predicted, claimed)) {
                                // System.out.println("INVALID CRAFTING - SHAPED - INGREDIENTS!");
                                return fail("CRAFT_RECIPE(shaped): ingredient mismatch at index " + i
                                        + ", predicted=" + ItemTransactionValidator.describe(predicted)
                                        + ", claimed=" + ItemTransactionValidator.describe(claimed)
                                        + ", recipeNetId=" + craftAction.getRecipeNetworkId());
                            }
                        }

                        results = shaped.getResults();
                    }

                    // System.out.println("Valid crafting yay!");
                    if (results != null) {
                        for (final ItemData data : results) {
                            this.queuedItems.add(ItemCache.build(inventory, data));
                        }
                    }
                }
            }

            case CRAFT_RESULTS_DEPRECATED -> {
                if (this.queuedItems.isEmpty()) {
                    return fail("CRAFT_RESULTS: no queued craft results");
                }

                final CraftResultsDeprecatedAction craftResult = (CraftResultsDeprecatedAction) action;

                for (final ItemData item : craftResult.getResultItems()) {
                    boolean valid = false;
                    for (final ItemCache predicted : this.queuedItems) {
                        if (item.isNull()) {
                            continue;
                        }

                        if (ItemTransactionValidator.validate(item, predicted.getData()) && (item.getCount() == predicted.count() ||
                                player.gameType == GameType.CREATIVE)) {
                            valid = true;
                        }
                    }

                    if (!valid) {
                        return fail("CRAFT_RESULTS: unexpected result item " + ItemTransactionValidator.describe(item)
                                + ", queuedResults=" + this.queuedItems.size());
                    }
                }

                // System.out.println("Valid crafting yay! (2)");
            }

            case TAKE, PLACE -> {
                final TransferItemStackRequestAction transferAction = (TransferItemStackRequestAction) action;

                final BundleClickProcessor.BundleResponse response = BundleClickProcessor.processBundleClick(inventory, this.requestId, transferAction);
                if (response.bundle()) {
                    if (!response.valid()) {
                        return fail(type + ": invalid bundle click, source=" + transferAction.getSource().getContainer()
                                + ":" + transferAction.getSource().getSlot()
                                + ", dest=" + transferAction.getDestination().getContainer()
                                + ":" + transferAction.getDestination().getSlot()
                                + ", count=" + transferAction.getCount());
                    }
                    return true;
                }

                final ItemStackRequestSlotData source = transferAction.getSource();
                final ItemStackRequestSlotData destination = transferAction.getDestination();

                final int sourceSlot = source.getSlot();
                final int destinationSlot = destination.getSlot();

                final ContainerCache sourceContainer = this.findContainer(source);
                final ContainerCache destinationContainer = this.findContainer(destination);

                // From creative menu, crafting or other actions.
                final boolean create = !this.queuedItems.isEmpty() && sourceSlot == 50 && source.getContainer() == ContainerSlotType.CREATED_OUTPUT;

                if (sourceSlot < 0 || destinationSlot < 0) {
                    return fail(type + ": negative slot, source=" + source.getContainer() + ":" + sourceSlot
                            + ", dest=" + destination.getContainer() + ":" + destinationSlot);
                }

                if (!create && slotOutOfBounds(sourceContainer, sourceSlot)) {
                    return skip(type + ": source " + source.getContainer() + ":" + sourceSlot + " may not be properly modelled");
                }
                if (slotOutOfBounds(destinationContainer, destinationSlot)) {
                    return skip(type + ": destination " + destination.getContainer() + ":" + destinationSlot + " may not be properly modelled");
                }

                final ItemCache sourceData = create ? this.queuedItems.get(0) : sourceContainer.get(sourceSlot);
                final ItemCache destinationData = destinationContainer.get(destinationSlot);

                // Player try to move this item to an already occupied destination, and is sending TAKE/PLACE instead of SWAP.
                // This is not the same item too, so not possible...
                if (!destinationData.getData().isNull() && !ItemTransactionValidator.validate(sourceData.getData(), destinationData.getData())) {
                    return fail(type + ": destination holds a different item, sourceSlot=" + sourceSlot
                            + ", destSlot=" + destinationSlot
                            + ", source=" + ItemTransactionValidator.describe(sourceData.getData())
                            + ", dest=" + ItemTransactionValidator.describe(destinationData.getData()));
                }

                int count = transferAction.getCount();
                // Source data is air, or count is invalid.
                // Exempt this if player is grabbing from creative menu....
                if (!(create && player.gameType == GameType.CREATIVE) && (sourceData.getData().isNull() || count <= 0 || count > sourceData.count())) {
                    return fail(type + ": invalid count, requested=" + count
                            + ", available=" + sourceData.count()
                            + ", source=" + ItemTransactionValidator.describe(sourceData.getData())
                            + ", sourceSlot=" + sourceSlot + ", create=" + create);
                }

                count = Math.max(0, count);

                // Now simply move, lol.
                if (!create) {
                    this.remove(sourceContainer, sourceSlot, sourceData, count);
                }

                // The source may be the destination.
                final ItemCache destinationLeft = destinationContainer.get(destinationSlot);
                if (destinationLeft.getData().isNull()) {
                    final ItemCache cache1 = sourceData.clone();
                    cache1.count(count);

                    inventory.predict(this.requestId, destinationContainer, destinationSlot, cache1);
                } else {
                    inventory.predict(this.requestId, destinationContainer, destinationSlot, destinationLeft.clone().count(destinationLeft.count() + count));
                }
            }

            case SWAP -> {
                final SwapAction swapAction = (SwapAction) action;

                final ItemStackRequestSlotData source = swapAction.getSource();
                final ItemStackRequestSlotData destination = swapAction.getDestination();

                final int sourceSlot = source.getSlot();
                final int destinationSlot = destination.getSlot();

                final ContainerCache sourceContainer = this.findContainer(source);
                final ContainerCache destinationContainer = this.findContainer(destination);

                if (sourceSlot < 0 || destinationSlot < 0) {
                    return fail("SWAP: negative slot, source=" + source.getContainer() + ":" + sourceSlot + ", dest=" + destination.getContainer() + ":" + destinationSlot);
                }

                if (slotOutOfBounds(sourceContainer, sourceSlot)) {
                    return skip("SWAP: source " + source.getContainer() + ":" + sourceSlot + " may not be modelled properly");
                }
                if (slotOutOfBounds(destinationContainer, destinationSlot)) {
                    return skip("SWAP: destination " + destination.getContainer() + ":" + destinationSlot + " may not be modelled properly");
                }

                final ItemCache sourceData = sourceContainer.get(sourceSlot);
                final ItemCache destinationData = destinationContainer.get(destinationSlot);

                // Source/Destination slot is empty! Player is supposed to send TAKE/PLACE instead of SWAP!
                if (sourceData.getData().isNull() || destinationData.getData().isNull()) {
                    return fail("SWAP: empty slot in swap, source=" + ItemTransactionValidator.describe(sourceData.getData())
                            + " at " + sourceSlot + ", dest=" + ItemTransactionValidator.describe(destinationData.getData())
                            + " at " + destinationSlot);
                }

                // Now simply swap :D
                inventory.predict(this.requestId, sourceContainer, sourceSlot, destinationData);
                inventory.predict(this.requestId, destinationContainer, destinationSlot, sourceData);
            }

            case DROP -> {
                final DropAction dropAction = (DropAction) action;
                final ItemStackRequestSlotData source = dropAction.getSource();
                final int slot = source.getSlot();

                // Player is clicking outside the window to drop.
                if (source.getContainer() == ContainerSlotType.CURSOR) {
                    final ItemCache cursor = inventory.playerUIContainer.get(PlayerUIContainerCache.CURSOR_SLOT);
                    if (!cursor.getData().isValid() || slot != 0 || dropAction.getCount() > cursor.count()) { // Slot 0 is cursor slot.
                        return fail("DROP: invalid cursor drop, slot=" + slot
                                + ", cursor=" + ItemTransactionValidator.describe(cursor.getData())
                                + ", count=" + dropAction.getCount());
                    }

                    this.remove(inventory.playerUIContainer, PlayerUIContainerCache.CURSOR_SLOT, cursor, dropAction.getCount());
                } else { // Dropping by pressing Q?
                    final ContainerCache sourceContainer = this.findContainer(source);
                    if (slotOutOfBounds(sourceContainer, slot)) {
                        return skip("DROP: source " + source.getContainer() + ":" + slot + " may not be modelled properly");
                    }

                    final ItemCache data = sourceContainer.get(slot);
                    if (dropAction.getCount() > data.count()) {
                        return fail("DROP: count too high, requested=" + dropAction.getCount()
                                + ", available=" + data.count()
                                + ", item=" + ItemTransactionValidator.describe(data.getData()) + ", slot=" + slot);
                    }
                    this.remove(sourceContainer, slot, data, dropAction.getCount());
                }
            }

            case DESTROY -> {
                final DestroyAction destroyAction = (DestroyAction) action;
                final ItemStackRequestSlotData source = destroyAction.getSource();
                final int slot = source.getSlot();
                final ContainerCache sourceContainer = this.findContainer(source);

                if (slotOutOfBounds(sourceContainer, slot)) {
                    return skip("DESTROY: source " + source.getContainer() + ":" + slot + " may not be modelled properly");
                }

                final ItemCache itemData = sourceContainer.get(slot);

                if (destroyAction.getCount() > itemData.count()) {
                    return fail("DESTROY: count too high, requested=" + destroyAction.getCount()
                            + ", available=" + itemData.count()
                            + ", item=" + ItemTransactionValidator.describe(itemData.getData()) + ", slot=" + slot);
                }

                this.remove(sourceContainer, slot, itemData, destroyAction.getCount());
            }

            case CONSUME -> {
                final ConsumeAction consumeAction = (ConsumeAction) action;
                final ItemStackRequestSlotData source = consumeAction.getSource();
                final int slot = source.getSlot();
                final ContainerCache sourceContainer = this.findContainer(source);

                if (slotOutOfBounds(sourceContainer, slot)) {
                    return skip("CONSUME: source " + source.getContainer() + ":" + slot + " may not be modelled properly");
                }

                final ItemCache itemData = sourceContainer.get(slot);

                if (consumeAction.getCount() > itemData.count()) {
                    return fail("CONSUME: count too high, requested=" + consumeAction.getCount()
                            + ", available=" + itemData.count()
                            + ", item=" + ItemTransactionValidator.describe(itemData.getData()) + ", slot=" + slot);
                }

                this.remove(sourceContainer, slot, itemData, consumeAction.getCount());
            }
        }

        return true;
    }

    private void remove(final ContainerCache cache, final int slot, final ItemCache data, final int counts) {
        final CompensatedInventory inventory = player.compensatedInventory;
        if (counts >= data.count()) {
            inventory.predict(this.requestId, cache, slot, ItemCache.AIR);
        } else {
            if (data.count() > 0) {
                if ((data.count() - counts) <= 0) {
                    inventory.predict(this.requestId, cache, slot, ItemCache.AIR);
                } else {
                    inventory.predict(this.requestId, cache, slot, data.clone().count(data.count() - counts));
                }
            }
        }
    }

    private ContainerCache findContainer(final ItemStackRequestSlotData data) {
        return findContainer(player.compensatedInventory, data);
    }

    public static ContainerCache findContainer(final CompensatedInventory inventory, final ItemStackRequestSlotData data) {
        return findContainer(inventory, data.getContainer(), data.getContainerName() == null ? null : data.getContainerName().getDynamicId(), data.getSlot());
    }

    // The container that holds this slot of this container type, or null if Boar does not model it or the client never names it.
    public static ContainerCache findContainer(final CompensatedInventory inventory, final ContainerSlotType type, final Integer dynamicId, final int slot) {
        if (!isClientSlot(inventory, type, slot)) {
            return null;
        }
        if (PlayerUIContainerCache.keeps(type)) {
            return inventory.playerUIContainer;
        }

        ContainerCache cache;
        switch (type) {
            case ARMOR -> cache = inventory.armorContainer;
            case OFFHAND -> cache = inventory.handContainer;
            case INVENTORY, HOTBAR, HOTBAR_AND_INVENTORY -> cache = inventory.inventoryContainer;
            case DYNAMIC_CONTAINER -> {
                final ItemCache bundle = dynamicId == null ? null : inventory.getBundleCache().get(dynamicId);
                cache = bundle == null ? null : bundle.getBundle().getContainer();
            }
            case CREATED_OUTPUT -> cache = null;
            default -> cache = inventory.openContainer;
        }

        return cache;
    }

    // Whether the client can name this slot of this container type in a request.
    private static boolean isClientSlot(final CompensatedInventory inventory, final ContainerSlotType type, final int slot) {
        return switch (type) {
            case OFFHAND -> slot == CompensatedInventory.OFFHAND_SLOT;
            case ARMOR -> slot >= 0 && slot < ArmorContainerCache.PLAYER_SLOTS;
            // With no screen open, the client can name both grids: it keeps them in its UI container, and can also return the 3x3 grid's items after its ContainerClose, when it frees the workbench's model (ContainerManagerModel::~ContainerManagerModel).
            case CRAFTING_INPUT -> {
                if (inventory.openContainer == null) {
                    yield PlayerUIContainerCache.isSlotOf(type, slot);
                }
                final boolean workbench = inventory.openContainer.getType() == ContainerType.WORKBENCH;
                final int first = workbench ? PlayerUIContainerCache.CRAFTING_3X3_FIRST_SLOT : PlayerUIContainerCache.CRAFTING_2X2_FIRST_SLOT;
                yield slot >= first && slot < first + (workbench ? 9 : 4);
            }
            default -> !PlayerUIContainerCache.keeps(type) || PlayerUIContainerCache.isSlotOf(type, slot);
        };
    }

    private static List<ItemStackRequestSlotData> slotsOf(final ItemStackRequestAction action) {
        return switch (action) {
            case TransferItemStackRequestAction transfer -> List.of(transfer.getSource(), transfer.getDestination());
            case SwapAction swap -> List.of(swap.getSource(), swap.getDestination());
            case DropAction drop -> List.of(drop.getSource());
            case DestroyAction destroy -> List.of(destroy.getSource());
            case ConsumeAction consume -> List.of(consume.getSource());
            default -> List.of();
        };
    }
}
