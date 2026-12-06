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
import ac.boar.anticheat.compensated.cache.container.impl.TradeContainerCache;
import ac.boar.anticheat.check.impl.inventory.Inventory;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.SlotSnapshot;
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
        final ContainerCache existing = inv.getContainer(ack.id());
        inv.openContainer = Objects.requireNonNullElseGet(existing, () -> new ContainerCache(inv, ack.id(), ack.type(), ack.blockPosition(), ack.uniqueEntityId()));
    }

    public static void applyUpdateTrade(final BoarPlayer player, final UpdateTradeAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        // The client opens a trade whatever the packet's container type.
        inv.openContainer = new TradeContainerCache(inv, ack.offers(), ack.containerId(), ContainerType.TRADE, Vector3i.ZERO, ack.traderUniqueEntityId());
    }

    public static void applyInventorySlot(final BoarPlayer player, final InventorySlotAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.containerId() == 125) {
            final NbtMap tag = ack.storageItem() == null ? null : ack.storageItem().getTag();
            if (tag == null || !tag.containsKey("bundle_id")) {
                return;
            }
            final ItemCache cache = inv.getBundleCache().get(tag.getInt("bundle_id"));
            if (cache == null) {
                return;
            }
            final ItemCache[] contents = cache.getBundle().getContents();
            if (ack.slot() < 0 || ack.slot() >= contents.length) {
                return;
            }
            contents[ack.slot()] = ItemCache.build(inv, ack.item());
            return;
        }

        final ContainerCache container = inv.getContainer((byte) ack.containerId());
        if (container == null) {
            return;
        }
        if (!container.holdsSlot(ack.slot())) {
            return;
        }
        container.set(ack.slot(), ack.item());
    }

    public static void applyInventoryContent(final BoarPlayer player, final InventoryContentAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.containerId() == 125) {
            final NbtMap tag = ack.storageItem() == null ? null : ack.storageItem().getTag();
            if (tag == null || !tag.containsKey("bundle_id")) {
                return;
            }
            final ItemCache cache = inv.getBundleCache().get(tag.getInt("bundle_id"));
            if (cache == null) {
                return;
            }
            for (int i = 0; i < ack.contents().size(); i++) {
                if (i >= 64) {
                    break;
                }
                cache.getBundle().getContents()[i] = ItemCache.build(inv, ack.contents().get(i));
            }
            return;
        }

        final ContainerCache container = inv.getContainer((byte) ack.containerId());
        if (container == null) {
            return;
        }

        // Make sure we have enough slots for what the server is sending
        container.ensureSlots(ack.contents().size());
        for (int i = 0; i < ack.contents().size() && container.holdsSlot(container.getOffset() + i); i++) {
            container.set(i, ack.contents().get(i), false);
        }
    }

    public static void applyItemStackResponse(final BoarPlayer player, final ItemStackResponseAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        for (final ItemStackResponse response : ack.responses()) {
            final List<SlotSnapshot> snapshots = inv.pendingRequests.remove(response.getRequestId());
            if (response.getResult() == ItemStackResponseStatus.OK) {
                inv.rejectionStreak = 0;
                applyResponseSlots(inv, response);
                continue;
            }
            if (snapshots == null) {
                continue;
            }

            for (int i = snapshots.size() - 1; i >= 0; i--) {
                final SlotSnapshot snapshot = snapshots.get(i);
                if (snapshot.container().holdsSlot(snapshot.slot())) {
                    snapshot.container().set(snapshot.slot(), snapshot.oldItem());
                }
            }

            // Pending requests that touched these slots saved items this rollback just removed and restoring those later would
            // create items out of thin air
            for (final List<SlotSnapshot> later : inv.pendingRequests.values()) {
                later.removeIf(other -> {
                    for (final SlotSnapshot own : snapshots) {
                        if (own.container() == other.container() && own.slot() == other.slot()) {
                            return true;
                        }
                    }
                    return false;
                });
            }

            inv.rejectionStreak++;
            final Boar.DebugMessage level = inv.rejectionStreak >= 5 ? Boar.DebugMessage.WARNING : Boar.DebugMessage.INFO;
            Boar.debug(player.getSession().name() + ": server rejected item stack request " + response.getRequestId()
                    + " (" + response.getResult() + "), rolled back " + snapshots.size() + " slot(s)"
                    + ", streak=" + inv.rejectionStreak, level);
        }
    }

    private static void applyResponseSlots(CompensatedInventory inv, ItemStackResponse response) {
        for (final ItemStackResponseContainer containerInfo : response.getContainers()) {
            final ContainerSlotType type = containerInfo.getContainerName() != null ?
                    containerInfo.getContainerName().getContainer() :
                    containerInfo.getContainer();
            final ContainerCache cache = ItemRequestProcessor.findContainer(inv, type);
            if (cache == null) {
                continue;
            }
            for (final ItemStackResponseSlot slotInfo : containerInfo.getItems()) {
                final int slot = slotInfo.getSlot();
                if (!cache.holdsSlot(slot)) {
                    continue;
                }
                if (slotInfo.getCount() <= 0) {
                    cache.set(slot, ItemData.AIR);
                    continue;
                }

                final ItemCache current = cache.get(slot);
                if (current.isEmpty()) {
                    // The server has an item here but we predicted air?
                    continue;
                }
                current.count(slotInfo.getCount());
                current.netId(slotInfo.getStackNetworkId());
            }
        }
    }

    public static void applyHotbarSlot(final BoarPlayer player, final HotbarSlotAck ack) {
        player.compensatedInventory.switchHeldSlot(ack.slot());
    }
}
