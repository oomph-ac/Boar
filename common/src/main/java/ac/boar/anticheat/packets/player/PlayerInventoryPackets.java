package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.ContainerOpenAck;
import ac.boar.anticheat.ack.types.CraftingDataAck;
import ac.boar.anticheat.ack.types.CreativeContentAck;
import ac.boar.anticheat.ack.types.HotbarSlotAck;
import ac.boar.anticheat.ack.types.InventoryContentAck;
import ac.boar.anticheat.ack.types.InventorySlotAck;
import ac.boar.anticheat.ack.types.ItemStackResponseAck;
import ac.boar.anticheat.ack.types.UpdateTradeAck;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.TradeContainerCache;
import ac.boar.anticheat.check.impl.inventory.Inventory;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.SlotPrediction;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.anticheat.validator.inventory.click.ItemRequestProcessor;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerSlotType;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.data.inventory.CreativeItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.PotionMixData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.MultiRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.RecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTransformRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.SmithingTrimRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequestSlotData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ConsumeAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.DestroyAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.DropAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.ItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.SwapAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.TransferItemStackRequestAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponse;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseContainer;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseSlot;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response.ItemStackResponseStatus;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class PlayerInventoryPackets {
    public static void onTransaction(final BoarPlayer player, final BoarPacketContext context, final InventoryTransactionPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final boolean cancelled;
        try {
            cancelled = !player.transactionValidator.handle(packet);
        } catch (RuntimeException e) {
            context.setFaultDetail("type=" + packet.getTransactionType() + ", action=" + packet.getActionType() + ", slot=" + packet.getHotbarSlot() + ", blockPosition=" + packet.getBlockPosition());
            // With mitigations on the transaction is dropped, so the client keeps what it predicted at the clicked block until Boar resends it.
            if (!context.mitigationsOff() && packet.getTransactionType() == InventoryTransactionType.ITEM_USE && MathUtil.isValid(packet.getBlockPosition())) {
                try {
                    BlockUtil.syncBlock(player, BlockUtil.getBlockPosition(packet.getBlockPosition(), packet.getBlockFace()));
                    BlockUtil.syncBlock(player, packet.getBlockPosition());
                    player.getInventoryAccessor().updateSlot(player.getInventoryAccessor().heldItemSlot());
                } catch (RuntimeException resend) {
                    e.addSuppressed(resend);
                }
            }
            throw e;
        }
        if (cancelled) {
            final String details = "invalid transaction: " + player.transactionValidator.getFailReason()
                    + " | type=" + packet.getTransactionType()
                    + ", action=" + packet.getActionType()
                    + ", hotbarSlot=" + packet.getHotbarSlot()
                    + ", heldSlot=" + inventory.heldItemSlot
                    + ", blockPos=" + packet.getBlockPosition()
                    + ", blockFace=" + packet.getBlockFace()
                    + ", clickPos=" + packet.getClickPosition()
                    + ", itemInHand=" + ItemTransactionValidator.describe(packet.getItemInHand())
                    + ", actions=" + packet.getActions().size()
                    + ", gameType=" + player.gameType;

            if (player.disableMitigations()) {
                player.getCheckHolder().manuallyFail(Inventory.class, details);
            } else {
                Boar.debug(player.getSession().name() + ": " + details, Boar.DebugMessage.WARNING);
            }
        }
        if ((cancelled || player.transactionValidator.isShouldDropPacket()) && !player.disableMitigations()) {
            context.cancel(cancelled ? "invalid transaction" : "valid, but not for the server");
        }
    }

    public static void onItemStackRequest(final BoarPlayer player, final BoarPacketContext context, final ItemStackRequestPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final boolean skipped = inventory.openContainer == null;
        for (final ItemStackRequest request : packet.getRequests()) {
            Boar.debug(player.getSession().name() + ": item stack " + describeRequest(request)
                    + " | openContainer=" + (inventory.openContainer == null ? "none"
                            : inventory.openContainer.getType() + ":" + inventory.openContainer.getId())
                    + ", validated=" + !skipped
                    + ", gameType=" + player.gameType, Boar.DebugMessage.INFO);
        }

        // TODO: Reverse engineer the 1.26.30 client and compare against other server software(s) to make sure inventory handling is matching.
        // Also should look into why certain actions are failing to be validated.
        if (!player.transactionValidator.handle(packet)) {
            final String details = "invalid item stack request: " + player.transactionValidator.getFailReason()
                    + " | requests=" + packet.getRequests().size()
                    + ", openContainer=" + (inventory.openContainer == null ? "none"
                            : inventory.openContainer.getType() + ":" + inventory.openContainer.getId())
                    + ", gameType=" + player.gameType;

            if (player.disableMitigations()) {
                player.getCheckHolder().manuallyFail(Inventory.class, details);
            } else {
                Boar.debug(player.getSession().name() + ": " + details, Boar.DebugMessage.WARNING);
            }
        }
    }

    public static void onContainerClose(final BoarPlayer player, final BoarPacketContext context, final ContainerClosePacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        if (inventory.openContainer == null) {
            return;
        }

        if (packet.getId() != inventory.openContainer.getId() && packet.getId() != -1) {
            return;
        }

        inventory.openContainer = null;
    }

    // A request that does not reach the server gets no answer, so its predictions go.
    public static void dropCancelledRequests(final BoarPlayer player, final BoarPacketContext context, final ItemStackRequestPacket packet) {
        if (!context.cancelled()) {
            return;
        }
        for (final ItemStackRequest request : packet.getRequests()) {
            player.compensatedInventory.dropRequest(request.getRequestId());
        }
    }

    public static void onMobEquipment(final BoarPlayer player, final BoarPacketContext context, final MobEquipmentPacket packet) {
        if (player.runtimeEntityId != packet.getRuntimeEntityId() || packet.getContainerId() != ContainerId.INVENTORY) {
            return;
        }
        if (!player.compensatedInventory.switchHeldSlot(packet.getHotbarSlot())) {
            context.cancel("hotbar slot out of range");
        }
    }

    public static void onCreativeContent(final BoarPlayer player, final BoarPacketContext context, final CreativeContentPacket packet) {
        player.queueAcknowledgment(new CreativeContentAck(packet.getContents()));
    }

    public static void onCraftingData(final BoarPlayer player, final BoarPacketContext context, final CraftingDataPacket packet) {
        // The protocol library reads the recipes of protocol 2168 and later into the list of each type and those of older protocols into getCraftingData, and Geyser fills the lists of each type.
        final List<RecipeData> recipes = new ArrayList<>(packet.getCraftingData());
        recipes.addAll(packet.getShapedData());
        recipes.addAll(packet.getShapelessData());
        recipes.addAll(packet.getMultiData());
        recipes.addAll(packet.getShapelessUserData());
        recipes.addAll(packet.getShapelessChemistryData());
        recipes.addAll(packet.getShapedChemistryData());
        recipes.addAll(packet.getSmithingTransformData());
        recipes.addAll(packet.getSmithingTrimData());
        player.queueAcknowledgment(new CraftingDataAck(recipes, packet.getPotionMixData(), packet.isCleanRecipes()));
    }

    public static void onContainerOpen(final BoarPlayer player, final BoarPacketContext context, final ContainerOpenPacket packet) {
        player.queueAcknowledgment(new ContainerOpenAck(packet.getId(), packet.getType(), packet.getBlockPosition(), packet.getUniqueEntityId()));
    }

    public static void onTrade(final BoarPlayer player, final BoarPacketContext context, final UpdateTradePacket packet) {
        // The client opens the trade for its own player and does not read the packet's player ID.
        player.sendLatencyStack(new UpdateTradeAck((byte) packet.getContainerId(), packet.getOffers(), packet.getTraderUniqueEntityId()));
    }

    public static void onSlot(final BoarPlayer player, final BoarPacketContext context, final InventorySlotPacket packet) {
        player.sendLatencyStack(new InventorySlotAck(packet.getContainerId(), packet.getSlot(), packet.getItem(), packet.getStorageItem()));
    }

    public static void onContent(final BoarPlayer player, final BoarPacketContext context, final InventoryContentPacket packet) {
        player.sendLatencyStack(new InventoryContentAck(packet.getContainerId(), packet.getContents(), packet.getStorageItem()));
    }

    public static void onStackResponse(final BoarPlayer player, final BoarPacketContext context, final ItemStackResponsePacket packet) {
        player.sendLatencyStack(new ItemStackResponseAck(new ArrayList<>(packet.getEntries())));
    }

    public static void onHotbar(final BoarPlayer player, final BoarPacketContext context, final PlayerHotbarPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        if (!(packet.getContainerId() == inventory.inventoryContainer.getId() && packet.isSelectHotbarSlot())) {
            return;
        }
        final int slot = packet.getSelectedHotbarSlot();
        if (slot >= 0 && slot < 9) {
            player.sendLatencyStack(new HotbarSlotAck(slot));
        }
    }

    private static String describeRequest(final ItemStackRequest request) {
        final StringBuilder builder = new StringBuilder();
        builder.append("req#").append(request.getRequestId()).append(" [");

        final ItemStackRequestAction[] actions = request.getActions();
        for (int i = 0; i < actions.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }

            final ItemStackRequestAction action = actions[i];
            builder.append(action.getType());
            switch (action) {
                case TransferItemStackRequestAction transfer -> builder.append(' ')
                        .append(describeSlot(transfer.getSource()))
                        .append(" -> ")
                        .append(describeSlot(transfer.getDestination()))
                        .append(" x")
                        .append(transfer.getCount());
                case SwapAction swap -> builder.append(' ')
                        .append(describeSlot(swap.getSource()))
                        .append(" <-> ")
                        .append(describeSlot(swap.getDestination()));
                case DropAction drop -> builder.append(' ')
                        .append(describeSlot(drop.getSource()))
                        .append(" x")
                        .append(drop.getCount())
                        .append(drop.isRandomly() ? " randomly" : "");
                case DestroyAction destroy -> builder.append(' ')
                        .append(describeSlot(destroy.getSource()))
                        .append(" x")
                        .append(destroy.getCount());
                case ConsumeAction consume -> builder.append(' ')
                        .append(describeSlot(consume.getSource()))
                        .append(" x").append(consume.getCount());
                default -> {
                }
            }
        }
        return builder.append(']').toString();
    }

    private static String describeSlot(final ItemStackRequestSlotData data) {
        if (data == null) {
            return "null";
        }
        return data.getContainer() + "/" +
                (data.getContainerName() == null ? "?" : data.getContainerName().getContainer())
                + ":" + data.getSlot() + "(net=" + data.getStackNetworkId() + ")";
    }

    public static void applyCreativeContent(final BoarPlayer player, final CreativeContentAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        inv.getCreativeData().clear();
        for (CreativeItemData data : ack.contents()) {
            inv.getCreativeData().put(data.getNetId(), data.getItem());
        }
    }

    public static void applyCraftingData(final BoarPlayer player, final CraftingDataAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.cleanRecipes()) {
            inv.getCraftingData().clear();
        }

        for (final RecipeData data : ack.recipes()) {
            switch (data.getType()) {
                case MULTI -> {
                    final MultiRecipeData recipe = (MultiRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
                case SHAPED -> {
                    final ShapedRecipeData recipe = (ShapedRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
                case SHAPELESS -> {
                    final ShapelessRecipeData recipe = (ShapelessRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
                case SMITHING_TRANSFORM -> {
                    final SmithingTransformRecipeData recipe = (SmithingTransformRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
                case SMITHING_TRIM -> {
                    final SmithingTrimRecipeData recipe = (SmithingTrimRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
            }
        }

        // The packet never clears the potion mixes, and the client keeps a mix it holds over a new one with the same input and reagent.
        for (final PotionMixData mix : ack.potionMixes()) {
            final boolean held = inv.getPotionMixData().stream().anyMatch(other -> other.getInputId() == mix.getInputId() && other.getInputMeta() == mix.getInputMeta()
                    && other.getReagentId() == mix.getReagentId() && other.getReagentMeta() == mix.getReagentMeta());
            if (!held) {
                inv.getPotionMixData().add(mix);
            }
        }
    }

    // The client keeps a recipe it holds over a new one with the same network ID, and takes none with network ID 0.
    private static void addRecipe(final CompensatedInventory inv, final int netId, final RecipeData recipe) {
        if (netId != 0) {
            inv.getCraftingData().putIfAbsent(netId, recipe);
        }
    }

    public static void applyContainerOpen(final BoarPlayer player, final ContainerOpenAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        // The client builds a new screen for each open, and Boar takes the player's own container only for the inventory screen.
        inv.openContainer = null;
        final ContainerCache existing = ack.type() == ContainerType.INVENTORY ? inv.getContainer(ack.id()) : null;
        inv.openContainer = Objects.requireNonNullElseGet(existing, () -> new ContainerCache(inv, ack.id(), ack.type(), ack.blockPosition(), ack.uniqueEntityId()));
    }

    public static void applyUpdateTrade(final BoarPlayer player, final UpdateTradeAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        // The client opens a trade whatever the packet's container type.
        inv.openContainer = new TradeContainerCache(inv, ack.offers(), ack.containerId(), ContainerType.TRADE, Vector3i.ZERO, ack.traderUniqueEntityId());
    }

    public static void applyInventorySlot(final BoarPlayer player, final InventorySlotAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.containerId() == ContainerId.CONTAINER_ID_REGISTRY) {
            final ContainerCache bundle = findBundle(inv, ack.storageItem());
            if (bundle != null && bundle.holdsSlot(ack.slot())) {
                bundle.set(ack.slot(), ack.item());
            }
            return;
        }

        // The client takes the offhand only from InventoryContent.
        if (ack.containerId() == ContainerId.OFFHAND) {
            return;
        }

        final ContainerCache container = inv.getContainer((byte) ack.containerId());
        if (container == null) {
            return;
        }
        if (container == inv.openContainer && container.getOffset() > 0) {
            setPlayerUISlot(inv, container, ack.slot(), ack.item());
            return;
        }
        if (!container.holdsSlot(ack.slot())) {
            return;
        }
        container.set(ack.slot(), ack.item());
    }

    public static void applyInventoryContent(final BoarPlayer player, final InventoryContentAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.containerId() == ContainerId.CONTAINER_ID_REGISTRY) {
            final ContainerCache bundle = findBundle(inv, ack.storageItem());
            if (bundle == null) {
                return;
            }
            for (int i = 0; i < ack.contents().size() && bundle.holdsSlot(i); i++) {
                bundle.set(i, ack.contents().get(i));
            }
            return;
        }

        if (ack.containerId() == ContainerId.OFFHAND) {
            if (!ack.contents().isEmpty()) {
                inv.handContainer.set(CompensatedInventory.OFFHAND_SLOT, ack.contents().getFirst());
            }
            return;
        }

        // The client takes the UI container's contents only whole.
        if (ack.containerId() == ContainerId.UI && ack.contents().size() != PlayerUIContainerCache.SIZE) {
            return;
        }

        final ContainerCache container = inv.getContainer((byte) ack.containerId());
        if (container == null) {
            return;
        }
        if (container == inv.openContainer && container.getOffset() > 0) {
            // The client takes a screen's contents only when they hold all of the screen's items.
            if (ack.contents().size() == PlayerUIContainerCache.screenItemCount(container.getType())) {
                for (int i = 0; i < ack.contents().size(); i++) {
                    setPlayerUISlot(inv, container, i, ack.contents().get(i));
                }
            }
            return;
        }

        // Make sure we have enough slots for what the server is sending
        container.ensureSlots(ack.contents().size());
        for (int i = 0; i < ack.contents().size(); i++) {
            if (container.holdsSlot(i)) {
                container.set(i, ack.contents().get(i));
            }
        }
    }

    // The server names the slots of such a screen from 0, and the client keeps them in its UI container from the screen's offset (ContainerManagerModel::setSlot).
    // It takes no server slot for a workbench, and of a smithing table only the input and the material.
    private static void setPlayerUISlot(final CompensatedInventory inv, final ContainerCache container, final int slot, final ItemData item) {
        final int slots = switch (container.getType()) {
            case WORKBENCH -> 0;
            case SMITHING_TABLE -> 2;
            default -> container.getContainerSize();
        };
        if (slot >= 0 && slot < slots) {
            inv.playerUIContainer.set(container.getOffset() + slot, item);
        }
    }

    private static ContainerCache findBundle(final CompensatedInventory inv, final ItemData storageItem) {
        final NbtMap tag = storageItem == null ? null : storageItem.getTag();
        if (tag == null || !tag.containsKey("bundle_id")) {
            return null;
        }
        final ItemCache cache = inv.getBundleCache().get(tag.getInt("bundle_id"));
        return cache == null ? null : cache.getBundle().getContainer();
    }

    public static void applyItemStackResponse(final BoarPlayer player, final ItemStackResponseAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        for (final ItemStackResponse response : ack.responses()) {
            final List<SlotPrediction> predictions = inv.pendingRequests.get(response.getRequestId());
            if (response.getResult() == ItemStackResponseStatus.OK) {
                inv.rejectionStreak = 0;
                applyResponseSlots(inv, response, predictions == null ? List.of() : predictions);
            }
            // The client drops what is left of the request's predictions, also those of an accepted request that the response did not name.
            inv.dropRequest(response.getRequestId());
            if (predictions == null || response.getResult() == ItemStackResponseStatus.OK) {
                continue;
            }

            inv.rejectionStreak++;
            final Boar.DebugMessage level = inv.rejectionStreak >= 5 ? Boar.DebugMessage.WARNING : Boar.DebugMessage.INFO;
            Boar.debug(player.getSession().name() + ": server rejected item stack request " + response.getRequestId()
                    + " (" + response.getResult() + "), dropped its predictions for " + predictions.size() + " slot(s)"
                    + ", streak=" + inv.rejectionStreak, level);
        }
    }

    private static void applyResponseSlots(CompensatedInventory inv, ItemStackResponse response, List<SlotPrediction> predictions) {
        for (final ItemStackResponseContainer containerInfo : response.getContainers()) {
            final ContainerSlotType type = containerInfo.getContainerName() != null ?
                    containerInfo.getContainerName().getContainer() :
                    containerInfo.getContainer();
            final Integer dynamicId = containerInfo.getContainerName() == null ? null : containerInfo.getContainerName().getDynamicId();
            for (final ItemStackResponseSlot slotInfo : containerInfo.getItems()) {
                final int slot = slotInfo.getSlot();
                // A response can come after the client closed the workbench, and the client keeps both crafting grids in its UI container.
                final ContainerCache cache = type == ContainerSlotType.CRAFTING_INPUT && PlayerUIContainerCache.isSlotOf(type, slot) ? inv.playerUIContainer
                        : ItemRequestProcessor.findContainer(inv, type, dynamicId, slot);
                if (cache == null || !cache.holdsSlot(slot)) {
                    continue;
                }

                SlotPrediction prediction = null;
                for (final SlotPrediction predicted : predictions) {
                    if (predicted.container() == cache && predicted.slot() == slot) {
                        prediction = predicted;
                        break;
                    }
                }
                if (prediction == null) {
                    // This request predicted nothing for the slot, so Boar puts the response's count and stack network ID on the server's item, but leaves a slot that another request predicts.
                    if (cache.hasPrediction(slot)) {
                        continue;
                    }
                    if (slotInfo.getCount() <= 0) {
                        cache.set(slot, ItemData.AIR);
                        continue;
                    }

                    final ItemCache current = cache.getBacking(slot);
                    if (current.isEmpty()) {
                        // The server has an item here but Boar has none?
                        continue;
                    }
                    cache.set(slot, withStack(current, slotInfo));
                    continue;
                }

                // The slot has no prediction left to push, as the client finds none.
                if (!cache.hasPrediction(slot)) {
                    continue;
                }
                if (slotInfo.getCount() <= 0) {
                    cache.pushSlotPrediction(response.getRequestId(), slot, ItemCache.AIR);
                    continue;
                }
                // For a slot the request emptied, the client takes the item the slot held before.
                final ItemCache predicted = prediction.item().isEmpty() ? prediction.before() : prediction.item();
                if (predicted.isEmpty()) {
                    continue;
                }
                cache.pushSlotPrediction(response.getRequestId(), slot, withStack(predicted, slotInfo));
            }
        }
    }

    private static ItemCache withStack(final ItemCache item, final ItemStackResponseSlot slotInfo) {
        final ItemCache cache = item.clone();
        cache.setData(item.getData().toBuilder().count(slotInfo.getCount()).usingNetId(true).netId(slotInfo.getStackNetworkId()).build());
        return cache;
    }

    public static void applyHotbarSlot(final BoarPlayer player, final HotbarSlotAck ack) {
        player.compensatedInventory.switchHeldSlot(ack.slot());
    }
}
