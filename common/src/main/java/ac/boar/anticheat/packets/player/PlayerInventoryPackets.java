package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.ack.types.ContainerOpenAck;
import ac.boar.anticheat.ack.types.CraftingDataAck;
import ac.boar.anticheat.ack.types.CreativeContentAck;
import ac.boar.anticheat.ack.types.EnchantOptionsAck;
import ac.boar.anticheat.ack.types.HotbarSlotAck;
import ac.boar.anticheat.ack.types.InventoryContentAck;
import ac.boar.anticheat.ack.types.InventorySlotAck;
import ac.boar.anticheat.ack.types.ItemStackResponseAck;
import ac.boar.anticheat.ack.types.TrimDataAck;
import ac.boar.anticheat.ack.types.UpdateTradeAck;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.container.ContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.PlayerUIContainerCache;
import ac.boar.anticheat.compensated.cache.container.impl.TradeContainerCache;
import ac.boar.anticheat.check.impl.inventory.Inventory;
import ac.boar.anticheat.data.inventory.BundleData;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.SlotPrediction;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.anticheat.validator.inventory.click.ItemRequestProcessor;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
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
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction;
import org.cloudburstmc.protocol.bedrock.packet.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class PlayerInventoryPackets {
    public static void onTransaction(final BoarPlayer player, final BoarPacketContext context, final InventoryTransactionPacket packet) {
        final String drop;
        try {
            drop = checkTransaction(player, context, packet);
        } catch (RuntimeException e) {
            context.setFaultDetail(describeTransaction(packet));
            resendAfterThrow(player, context, packet, e);
            throw e;
        }
        if (drop != null) {
            context.cancel(drop);
        }
    }

    // The item use transaction a PlayerAuthInput can carry instead of the packet (PlayerAuthInputPacket::setFromComponent), which the client makes for a block it breaks without server-side block breaking.
    public static void onInputTransaction(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        final ItemUseTransaction use = packet.getItemUseTransaction();
        if (use == null || !packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_INTERACTION)) {
            return;
        }
        final InventoryTransactionPacket transaction = asTransaction(use);
        String drop;
        try {
            drop = checkTransaction(player, context, transaction);
        } catch (RuntimeException e) {
            resendAfterThrow(player, context, transaction, e);
            player.fault("item use transaction in PlayerAuthInputPacket", describeTransaction(transaction) + (context.mitigationsOff() ? "" : ", removed from the input"), e);
            drop = context.mitigationsOff() ? null : "the check threw";
        }
        if (drop != null) {
            packet.setItemUseTransaction(null);
            packet.getInputData().remove(PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        }
    }

    private static InventoryTransactionPacket asTransaction(final ItemUseTransaction use) {
        final InventoryTransactionPacket transaction = new InventoryTransactionPacket();
        transaction.setTransactionType(InventoryTransactionType.ITEM_USE);
        transaction.setLegacyRequestId(use.getLegacyRequestId());
        transaction.getLegacySlots().addAll(use.getLegacySlots());
        transaction.setUsingNetIds(use.isUsingNetIds());
        transaction.getActions().addAll(use.getActions());
        transaction.setActionType(use.getActionType());
        transaction.setBlockPosition(use.getBlockPosition());
        transaction.setBlockFace(use.getBlockFace());
        transaction.setHotbarSlot(use.getHotbarSlot());
        transaction.setHand(use.getHand());
        transaction.setItemInHand(use.getItemInHand());
        transaction.setPlayerPosition(use.getPlayerPosition());
        transaction.setClickPosition(use.getClickPosition());
        transaction.setBlockDefinition(use.getBlockDefinition());
        transaction.setClientInteractPrediction(use.getClientInteractPrediction());
        transaction.setTriggerType(use.getTriggerType());
        transaction.setClientCooldownState(use.getClientCooldownState());
        return transaction;
    }

    // Checks the transaction and follows it in Boar's model, and returns why it must not reach the server, or null.
    private static String checkTransaction(final BoarPlayer player, final BoarPacketContext context, final InventoryTransactionPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final boolean cancelled;
        try {
            cancelled = !player.transactionValidator.handle(packet);
            if (!cancelled && packet.getTransactionType() == InventoryTransactionType.ITEM_USE_ON_ENTITY && packet.getActionType() == 1) {
                reportOtherItem(player, context, "invalid attack", packet.getHotbarSlot(), packet.getItemInHand());
            }
        } finally {
            for (final InventoryActionData action : packet.getActions()) {
                if (action.getSource() != null && action.getSource().getType() == InventorySource.Type.CONTAINER && action.getSource().getContainerId() == ContainerId.INVENTORY
                        && !ItemTransactionValidator.validate(action.getFromItem(), action.getToItem())) {
                    inventory.inventoryContainer.markChangedByClient(action.getSlot(), action.getToItem());
                }
            }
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
                    + ", gameType=" + player.actorGameType.gameType;

            if (context.mitigationsOff()) {
                player.getCheckHolder().manuallyFail(Inventory.class, details);
            } else {
                Boar.debug(player.getSession().name() + ": " + details, Boar.DebugMessage.WARNING);
            }
        }
        if (context.mitigationsOff() || !cancelled && !player.transactionValidator.isShouldDropPacket()) {
            return null;
        }
        if (cancelled) {
            try {
                resendBlocksAndItem(player, packet);
            } catch (RuntimeException e) {
                player.fault("resend after a refused transaction", describeTransaction(packet), e);
            }
        }
        return cancelled ? "invalid transaction" : "valid, but not for the server";
    }

    private static String describeTransaction(final InventoryTransactionPacket packet) {
        return "type=" + packet.getTransactionType() + ", action=" + packet.getActionType() + ", slot=" + packet.getHotbarSlot() + ", blockPosition=" + packet.getBlockPosition();
    }

    private static void resendAfterThrow(final BoarPlayer player, final BoarPacketContext context, final InventoryTransactionPacket packet, final RuntimeException e) {
        if (!context.mitigationsOff()) {
            try {
                resendBlocksAndItem(player, packet);
            } catch (RuntimeException resend) {
                e.addSuppressed(resend);
            }
        }
    }

    // The server never hears of a dropped transaction, so Boar sends the client the blocks and the slots again, as a server does for one it refuses itself (ItemUseInventoryTransaction::onTransactionError 109819d28, ComplexInventoryTransaction::onTransactionError 1098051bc).
    private static void resendBlocksAndItem(final BoarPlayer player, final InventoryTransactionPacket packet) {
        final Set<Integer> slots = new LinkedHashSet<>();
        if (packet.getTransactionType() == InventoryTransactionType.ITEM_USE) {
            // A click on the air (1) and a spear jab (3) name no block.
            if (packet.getActionType() != 1 && packet.getActionType() != 3 && packet.getBlockPosition() != null && MathUtil.isValid(packet.getBlockPosition())) {
                // With the blocks over and under both, since a door or a tall plant is two blocks (ItemUseInventoryTransaction::resendBlocksAroundArea 1098193e4)
                final Set<Vector3i> blocks = new LinkedHashSet<>();
                for (final Vector3i block : List.of(BlockUtil.getBlockPosition(packet.getBlockPosition(), packet.getBlockFace()), packet.getBlockPosition())) {
                    blocks.addAll(List.of(block, block.up(), block.down()));
                }
                blocks.forEach(player.ghostBlocks::syncBlock);
            }
            slots.add(packet.getHotbarSlot());
        }
        for (final InventoryActionData action : packet.getActions()) {
            if (action.getSource() != null && action.getSource().getType() == InventorySource.Type.CONTAINER && action.getSource().getContainerId() == ContainerId.INVENTORY) {
                slots.add(action.getSlot());
            }
        }
        for (final int slot : slots) {
            if (slot >= 0 && slot < player.compensatedInventory.inventoryContainer.getContainerSize()) {
                player.getInventoryAccessor().updateSlot(slot);
            }
        }
    }

    public static void onItemStackRequest(final BoarPlayer player, final BoarPacketContext context, final ItemStackRequestPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        for (final ItemStackRequest request : packet.getRequests()) {
            Boar.debug(player.getSession().name() + ": item stack " + describeRequest(request)
                    + " | openContainer=" + (inventory.openContainer == null ? "none"
                            : inventory.openContainer.getType() + ":" + inventory.openContainer.getId())
                    + ", gameType=" + player.actorGameType.gameType, Boar.DebugMessage.INFO);
        }

        // TODO: Reverse engineer the 1.26.30 client and compare against other server software(s) to make sure inventory handling is matching.
        // Also should look into why certain actions are failing to be validated.
        if (!player.transactionValidator.handle(packet)) {
            reportFailedRequests(player, context, packet.getRequests().size());
        }
        final List<ItemStackRequest> refused = player.transactionValidator.getRefusedRequests();
        if (!refused.isEmpty() && !context.mitigationsOff()) {
            packet.getRequests().removeIf(request -> refused.stream().anyMatch(other -> other == request));
            context.setModified();
            if (packet.getRequests().isEmpty()) {
                context.cancel("refused requests");
            }
        }
    }

    // The item stack request a PlayerAuthInput can carry (PlayerAuthInputPacket::setFromComponent), which the client makes for a block it breaks with server-side block breaking.
    public static void onInputRequest(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        final ItemStackRequest request = packet.getItemStackRequest();
        if (request == null || !packet.getInputData().contains(PlayerAuthInputData.PERFORM_ITEM_STACK_REQUEST)) {
            return;
        }
        Boar.debug(player.getSession().name() + ": item stack " + describeRequest(request) + " in PlayerAuthInputPacket, gameType=" + player.actorGameType.gameType, Boar.DebugMessage.INFO);
        player.compensatedInventory.inputRequest = request.getRequestId();
        if (!player.transactionValidator.handle(List.of(request))) {
            reportFailedRequests(player, context, 1);
        }
        if (!player.transactionValidator.getRefusedRequests().isEmpty()) {
            // A cancel of the input must not drop the predictions of the request that has this ID.
            player.compensatedInventory.inputRequest = null;
            if (!context.mitigationsOff()) {
                packet.setItemStackRequest(null);
                packet.getInputData().remove(PlayerAuthInputData.PERFORM_ITEM_STACK_REQUEST);
            }
        }
    }

    private static void reportFailedRequests(final BoarPlayer player, final BoarPacketContext context, final int requests) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final String details = "invalid item stack request: " + player.transactionValidator.getFailReason()
                + " | requests=" + requests
                + ", openContainer=" + (inventory.openContainer == null ? "none"
                        : inventory.openContainer.getType() + ":" + inventory.openContainer.getId())
                + ", gameType=" + player.actorGameType.gameType;

        if (context.mitigationsOff()) {
            player.getCheckHolder().manuallyFail(Inventory.class, details);
        } else {
            Boar.debug(player.getSession().name() + ": " + details, Boar.DebugMessage.WARNING);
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
        final List<ItemStackRequest> refused = player.transactionValidator.getRefusedRequests();
        for (final ItemStackRequest request : packet.getRequests()) {
            // The ID of a refused request belongs to another request.
            if (refused.stream().noneMatch(other -> other == request)) {
                player.compensatedInventory.dropRequest(request.getRequestId());
            }
        }
    }

    public static void dropCancelledInputRequest(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        final Integer handled = player.compensatedInventory.inputRequest;
        player.compensatedInventory.inputRequest = null;
        if (context.cancelled() && handled != null) {
            player.compensatedInventory.dropRequest(handled);
        }
    }

    public static void onMobEquipment(final BoarPlayer player, final BoarPacketContext context, final MobEquipmentPacket packet) {
        if (player.runtimeEntityId != packet.getRuntimeEntityId() || packet.getContainerId() != ContainerId.INVENTORY) {
            return;
        }
        if (!player.compensatedInventory.switchHeldSlot(packet.getHotbarSlot())) {
            context.cancel("hotbar slot out of range");
            return;
        }
        reportOtherItem(player, context, "invalid equipment", packet.getHotbarSlot(), packet.getItem());
    }

    // Neither an attack nor a MobEquipment is dropped for an item Boar may not know, since the server checks an attack's item against its own (ItemUseOnActorInventoryTransaction::handle).
    private static void reportOtherItem(final BoarPlayer player, final BoarPacketContext context, final String what, final int slot, final ItemData claimed) {
        if (!player.compensatedInventory.namesOtherItem(slot, claimed)) {
            return;
        }
        final String details = what + ": held item mismatch, hotbarSlot=" + slot
                + ", predicted=" + ItemTransactionValidator.describe(player.compensatedInventory.inventoryContainer.getItemFromSlot(slot).getData())
                + ", claimed=" + ItemTransactionValidator.describe(claimed);
        if (context.mitigationsOff()) {
            player.getCheckHolder().manuallyFail(Inventory.class, details);
        } else {
            Boar.debug(player.getSession().name() + ": " + details, Boar.DebugMessage.WARNING);
        }
    }

    // The client selects the slot of the server's MobEquipment for its own player and the inventory (LegacyClientNetworkHandler::handle, PlayerInventory::selectSlot), and keeps the item it has.
    public static void onServerMobEquipment(final BoarPlayer player, final BoarPacketContext context, final MobEquipmentPacket packet) {
        if (player.runtimeEntityId != packet.getRuntimeEntityId() || packet.getContainerId() != ContainerId.INVENTORY) {
            return;
        }
        final int slot = packet.getHotbarSlot();
        if (slot >= 0 && slot < 9) {
            player.sendLatencyStack(new HotbarSlotAck(slot));
        }
    }

    private static void sendWrite(final BoarPlayer player, final Acknowledgment ack, final int[] inventorySlots) {
        player.compensatedInventory.countWrites(inventorySlots, 1);
        player.sendLatencyStack(ack);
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

    // ClientNetworkHandler::handle(TrimDataPacket): the last pattern of an item counts (TrimPatternRegistry::initializeFromTrimPatterns), and the first material (TrimMaterialRegistry::getTrimMaterialByItemName).
    // Both are keyed by the full item name, as the client compares it with the item's.
    public static void onTrimData(final BoarPlayer player, final BoarPacketContext context, final TrimDataPacket packet) {
        final Map<String, String> patterns = new HashMap<>();
        packet.getPatterns().forEach(pattern -> patterns.put(pattern.getItemName(), pattern.getPatternId()));
        final Map<String, String> materials = new HashMap<>();
        packet.getMaterials().forEach(material -> materials.putIfAbsent(material.getItemName(), material.getMaterialId()));
        player.queueAcknowledgment(new TrimDataAck(patterns, materials));
    }

    public static void onContainerOpen(final BoarPlayer player, final BoarPacketContext context, final ContainerOpenPacket packet) {
        player.queueAcknowledgment(new ContainerOpenAck(packet.getId(), packet.getType(), packet.getBlockPosition(), packet.getUniqueEntityId()));
    }

    public static void onEnchantOptions(final BoarPlayer player, final BoarPacketContext context, final PlayerEnchantOptionsPacket packet) {
        player.queueAcknowledgment(new EnchantOptionsAck(List.copyOf(packet.getOptions())));
    }

    public static void onTrade(final BoarPlayer player, final BoarPacketContext context, final UpdateTradePacket packet) {
        // The client opens the trade for its own player and does not read the packet's player ID.
        player.sendLatencyStack(new UpdateTradeAck((byte) packet.getContainerId(), packet.getOffers(), packet.getTraderUniqueEntityId()));
    }

    public static void onSlot(final BoarPlayer player, final BoarPacketContext context, final InventorySlotPacket packet) {
        final InventorySlotAck ack = new InventorySlotAck(packet.getContainerId(), packet.getSlot(), packet.getItem(), packet.getStorageItem());
        sendWrite(player, ack, ack.inventorySlots());
    }

    public static void onContent(final BoarPlayer player, final BoarPacketContext context, final InventoryContentPacket packet) {
        final InventoryContentAck ack = new InventoryContentAck(packet.getContainerId(), packet.getContents(), packet.getStorageItem());
        sendWrite(player, ack, ack.inventorySlots());
    }

    public static void onStackResponse(final BoarPlayer player, final BoarPacketContext context, final ItemStackResponsePacket packet) {
        final List<ItemStackResponse> responses = new ArrayList<>(packet.getEntries());
        final ItemStackResponseAck ack = new ItemStackResponseAck(responses, ItemStackResponseAck.inventorySlots(responses));
        sendWrite(player, ack, ack.inventorySlots());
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
                case SHAPED, SHAPED_CHEMISTRY -> {
                    final ShapedRecipeData recipe = (ShapedRecipeData) data;
                    addRecipe(inv, recipe.getNetId(), recipe);
                }
                case SHAPELESS, SHULKER_BOX, SHAPELESS_CHEMISTRY -> {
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

    public static void applyEnchantOptions(final BoarPlayer player, final EnchantOptionsAck ack) {
        player.compensatedInventory.setEnchantOptions(ack.options());
    }

    public static void applyUpdateTrade(final BoarPlayer player, final UpdateTradeAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        // The client opens a trade whatever the packet's container type.
        inv.openContainer = new TradeContainerCache(inv, ack.offers(), ack.containerId(), ContainerType.TRADE, Vector3i.ZERO, ack.traderUniqueEntityId());
    }

    public static void applyInventorySlot(final BoarPlayer player, final InventorySlotAck ack) {
        final CompensatedInventory inv = player.compensatedInventory;
        if (ack.containerId() == ContainerId.CONTAINER_ID_REGISTRY) {
            final BundleData bundle = inv.bundleOf(ack.storageItem());
            if (bundle != null && bundle.getContainer().holdsSlot(ack.slot())) {
                bundle.getContainer().set(ack.slot(), ack.item());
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
            final BundleData bundle = inv.bundleOf(ack.storageItem());
            if (bundle == null) {
                return;
            }
            for (int i = 0; i < ack.contents().size() && bundle.getContainer().holdsSlot(i); i++) {
                bundle.getContainer().set(i, ack.contents().get(i));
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
            if (predictions == null || predictions.isEmpty() || response.getResult() == ItemStackResponseStatus.OK) {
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
                    // This request predicted nothing for the slot, so Boar puts the response's count and stack network ID on the server's item, but leaves a slot that another request
                    // predicts. The client does not take the response's name here, as it pushes a response slot only onto a prediction (SparseContainerClient::tryPushSlotPrediction).
                    if (cache.hasPrediction(slot)) {
                        continue;
                    }
                    if (slotInfo.getCount() <= 0) {
                        cache.set(slot, ItemData.AIR);
                        continue;
                    }

                    // Boar skipped or failed an action of the request, which may have put another item here, so the slot holds an item Boar does not know until the server sends it.
                    if (inv.isUnchecked(response.getRequestId())) {
                        cache.set(slot, withStack(new ItemCache(UnknownItem.of(1)), slotInfo));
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
                // For a slot the request emptied, the client takes the item the slot held before. It takes the response's name and damage too, also under a later request's prediction.
                final ItemCache predicted = prediction.item().isEmpty() ? prediction.before() : prediction.item();
                if (predicted.isEmpty()) {
                    continue;
                }
                final ItemCache named = predicted.clone();
                named.setData(withDamage(withCustomName(predicted.getData(), slotInfo.getCustomName(), slotInfo.getFilteredCustomName()), slotInfo.getDurabilityCorrection()));
                cache.pushSlotPrediction(response.getRequestId(), slot, withStack(named, slotInfo));
            }
        }
    }

    // The item with the response's count and stack network ID.
    private static ItemCache withStack(final ItemCache item, final ItemStackResponseSlot slotInfo) {
        final ItemCache cache = item.clone();
        cache.setData(item.getData().toBuilder().count(slotInfo.getCount()).usingNetId(true).netId(slotInfo.getStackNetworkId()).build());
        return cache;
    }

    // The item with the response's damage, 0 for an item without any (SparseContainerClient::tryPushSlotPrediction 1093c1c64)
    private static ItemData withDamage(final ItemData item, final int damage) {
        final NbtMap tag = item.getTag() == null ? NbtMap.EMPTY : item.getTag();
        return tag.getInt("Damage", 0) == damage ? item : item.toBuilder().tag(tag.toBuilder().putInt("Damage", damage).build()).build();
    }

    // The item with the response's custom name, which may differ from the requested one (SparseContainerClient::tryPushSlotPrediction 0x1093c1c64): for a name that is
    // not empty and differs from the item's, display.Name is the name, and display.FilteredName the filtered one, or none when that is empty (ItemStackBase::setCustomName 0x1098a3d90).
    private static ItemData withCustomName(final ItemData item, final String name, final String filtered) {
        if (name == null || name.isEmpty() || ItemTransactionValidator.isEmpty(item)) {
            return item;
        }
        final String filteredName = filtered == null ? "" : filtered;
        final NbtMap tag = item.getTag() == null ? NbtMap.EMPTY : item.getTag();
        final NbtMap display = tag.get("display") instanceof NbtMap compound ? compound : NbtMap.EMPTY;
        if (name.equals(display.get("Name")) && filteredName.equals(display.get("FilteredName") instanceof String current ? current : "")) {
            return item;
        }
        final NbtMapBuilder newDisplay = display.toBuilder().putString("Name", name);
        if (filteredName.isEmpty()) {
            newDisplay.remove("FilteredName");
        } else {
            newDisplay.putString("FilteredName", filteredName);
        }
        return item.toBuilder().tag(tag.toBuilder().putCompound("display", newDisplay.build()).build()).build();
    }

    public static void applyHotbarSlot(final BoarPlayer player, final HotbarSlotAck ack) {
        player.compensatedInventory.switchHeldSlot(ack.slot());
    }
}
