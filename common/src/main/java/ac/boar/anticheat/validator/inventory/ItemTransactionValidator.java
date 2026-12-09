package ac.boar.anticheat.validator.inventory;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.StringUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.anticheat.validator.inventory.click.ItemRequestProcessor;
import ac.boar.anticheat.validator.place.BlockPlace;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.Items;
import lombok.Getter;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.codec.v1001.Bedrock_v1001;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ItemTransactionValidator {
    private final BoarPlayer player;
    private final BlockPlace blockPlace;

    public ItemTransactionValidator(final BoarPlayer player) {
        this.player = player;
        this.blockPlace = new BlockPlace(player);
    }

    // Holds the reason of the last failed validation. Used for debug output when mitigations are off.
    @Getter
    private String failReason;

    // True if the last transaction is valid but should not reach the server.
    @Getter
    private boolean shouldDropPacket;

    // The requests of the last handled list whose ID waits for an answer.
    @Getter
    private final List<ItemStackRequest> refusedRequests = new ArrayList<>();

    private long lastFailureDebugTick = Long.MIN_VALUE;
    private Vector3i lastFailureDebugPos;

    private boolean fail(final String reason) {
        this.failReason = reason;
        return false;
    }

    public boolean handle(final InventoryTransactionPacket packet) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final int selected = inventory.heldItemSlot;
        // The server selects a transaction's slot only while it handles it (ItemUseInventoryTransaction::handle).
        try {
            return this.handleTransaction(packet);
        } finally {
            inventory.heldItemSlot = selected;
        }
    }

    private boolean handleTransaction(final InventoryTransactionPacket packet) {
        this.failReason = null;
        this.shouldDropPacket = false;

        final CompensatedInventory inventory = player.compensatedInventory;
        switch (packet.getTransactionType()) {
            case NORMAL -> {
                if (packet.getActions().size() != 2) {
                    return fail("NORMAL: expected 2 actions, got " + packet.getActions().size());
                }

                // https://github.com/GeyserMC/Geyser/blob/3aeedfa6f207691d92d4f20106bc586b2ab883d4/core/src/main/java/org/geysermc/geyser/translator/protocol/bedrock/BedrockInventoryTransactionTranslator.java#L134
                boolean isPost26_30 = player.getSession().protocolVersion() >= Bedrock_v1001.CODEC.getProtocolVersion();

                final InventoryActionData world = isPost26_30 ? packet.getActions().get(1) : packet.getActions().get(0);
                final InventoryActionData container = isPost26_30 ? packet.getActions().get(0) : packet.getActions().get(1);

                if (world.getSource().getType() != InventorySource.Type.WORLD_INTERACTION || world.getSource().getFlag() != InventorySource.Flag.DROP_ITEM) {
                    return fail("NORMAL: bad world action, sourceType=" + world.getSource().getType() + ", flag=" + world.getSource().getFlag());
                }

                final int slot = container.getSlot();
                if (slot < 0 || slot > 8) {
                    return fail("NORMAL: container slot out of bounds: " + slot);
                }

                final ItemData slotData = inventory.inventoryContainer.getItemFromSlot(slot).getData();
                final ItemData claimedData = world.getToItem();
                final int dropCounts = claimedData.getCount();

                // Invalid drop, item or whatever
                if (dropCounts < 1 || dropCounts > slotData.getCount() || !validate(slotData, claimedData)) {
                    return fail("NORMAL: invalid drop, slot=" + slot + ", dropCount=" + dropCounts
                            + ", predicted=" + describe(slotData) + ", claimed=" + describe(claimedData));
                }

                // Since Geyser proceed to drop everything anyway, as long as you send anything larger than 1.
                // Also, it is possible to drop more than 1 but not all? I don't know.
                if (dropCounts > 1 && dropCounts < slotData.getCount()) {
                    final InventorySlotPacket slotPacket = new InventorySlotPacket();
                    slotPacket.setItem(ItemData.AIR);
                    slotPacket.setContainerId(ContainerId.INVENTORY);
                    slotPacket.setSlot(slot);
//                    player.cloudburstUpstream.sendPacket(slotPacket);
                }

                if (dropCounts == slotData.getCount()) {
                    inventory.inventoryContainer.set(slot, ItemData.AIR);
                } else {
                    ItemData.Builder builder = slotData.toBuilder();
                    builder.count(Math.max(0, slotData.getCount() - dropCounts));

                    inventory.inventoryContainer.set(slot, builder.build());
                }
            }

            // ItemReleaseInventoryTransaction::handle refuses a release from another slot than the selected one or with another item, and the use goes on.
            case ITEM_RELEASE -> {
                if (packet.getHotbarSlot() < 0 || packet.getHotbarSlot() > 8) {
                    return fail("ITEM_RELEASE: hotbar slot is invalid: " + packet.getHotbarSlot());
                }
                if (packet.getActionType() != 0 && packet.getActionType() != 1) {
                    return fail("ITEM_RELEASE: unknown action: " + packet.getActionType());
                }
                final ItemData held = inventory.inventoryContainer.getHeldItemData();
                final boolean heldUnknown = isEmpty(held) || UnknownItem.is(held);
                if (packet.getHotbarSlot() != inventory.heldItemSlot || !heldUnknown && !validate(held, packet.getItemInHand())) {
                    itemUseDebug("release refused, slot=" + packet.getHotbarSlot() + " heldSlot=" + inventory.heldItemSlot + " claimed=" + describe(packet.getItemInHand()) + " held=" + describe(held));
                    return true;
                }

                // TridentItem::releaseUsing spins the player only in water or rain and out of a vehicle. The client may have left a vehicle whose leave Boar still waits for.
                if (packet.getActionType() == 0 && inventory.inventoryContainer.getHeldItem().is(Items.TRIDENT) && (player.getVehicleData() == null || player.getVehicleData().pendingLeave)
                        && player.isInWaterOrRain()) {
                    player.setDirtyRiptide(player.sinceTridentUse, held);
                }
                if (player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
                    itemUseDebug("released (action=" + packet.getActionType() + ")");
                }
                player.getItemInUse().release();
            }

            // The server does not select an attack's slot (ItemUseOnActorInventoryTransaction::handle).
            case ITEM_USE_ON_ENTITY -> {
                if (packet.getActionType() == 1 && (packet.getHotbarSlot() < 0 || packet.getHotbarSlot() > 8)) {
                    return fail("ITEM_USE_ON_ENTITY(attack): hotbar slot is invalid: " + packet.getHotbarSlot());
                }
            }

            case ITEM_USE -> {
                final Vector3i position = packet.getBlockPosition();
                if (packet.getHotbarSlot() < 0 || packet.getHotbarSlot() > 8) {
                    return fail("ITEM_USE: hotbar slot is invalid: " + packet.getHotbarSlot());
                }
                inventory.heldItemSlot = packet.getHotbarSlot();

                final ItemData SD1 = inventory.inventoryContainer.getHeldItemData();
                boolean noActions = packet.getActions().isEmpty();
                if (!noActions) {
                    for (final InventoryActionData action : packet.getActions()) {
                        // Not only the hotbar: a filled bucket goes to the main inventory when the hotbar is full.
                        if (action.getSlot() < 0 || action.getSlot() >= inventory.inventoryContainer.getContainerSize()) {
                            return fail("ITEM_USE: action slot out of bounds: " + action.getSlot());
                        }

                        final ItemData SD2 = inventory.inventoryContainer.getItemFromSlot(action.getSlot()).getData();
                        if (!validate(SD2, action.getFromItem())) {
                            if (isEmpty(SD2)) {
                                continue;
                            }
                            return fail("ITEM_USE: action item mismatch, slot=" + action.getSlot() + ", predicted=" + describe(SD2) + ", claimed=" + describe(action.getFromItem()));
                        }
                    }
                }

                final boolean emptyHandInteraction = isEmpty(SD1) && isEmpty(packet.getItemInHand());
                if (noActions && !emptyHandInteraction && !isEmpty(SD1) && !validate(SD1, packet.getItemInHand())) {
                    return fail("ITEM_USE: held item mismatch, heldSlot=" + inventory.heldItemSlot + ", predicted=" + describe(SD1) + ", claimed=" + describe(packet.getItemInHand()));
                }

                // ItemUseInventoryTransaction::handle (0x109819d6c) measures from the player's position, which is the feet plus the Y offset, to the clicked block's corner.
                final Vec3 playerPosition = player.stateVector.position.up(player.getYOffset());
                float distance = playerPosition.toVector3f().distanceSquared(position.getX(), position.getY(), position.getZ());
                boolean isValidPos = MathUtil.isValid(position);
                // ItemUseInventoryTransaction::handle checks no reach for a click on the air or a spear jab, which name no block. GameMode::baseUseItemAsAttack sends the jab as action 3 at 0, 0, 0.
                final boolean jab = packet.getActionType() == 3 && Vector3i.ZERO.equals(packet.getBlockPosition());
                // The server allows getMaxPickRange (0x109833830, 12 in creative, 6.7 otherwise) plus 0.5. Outside creative Boar still allows 12.
                final float reach = player.actorGameType.gameType == GameType.CREATIVE ? 12.5F : 12;
                if (!isValidPos || packet.getActionType() != 1 && !jab && distance > reach * reach) {
                    if (isValidPos) {
                        BlockUtil.restoreCorrectBlock(player, BlockUtil.getBlockPosition(position, packet.getBlockFace()));
                        BlockUtil.restoreCorrectBlock(player, position);
                        placementDebug("denied clicked=" + position + " face=" + packet.getBlockFace() + " reason=too far from " + playerPosition + ", resynced");
                    }
                    return fail("ITEM_USE: invalid block position " + position + ", distanceSq=" + distance + ", pos=" + playerPosition);
                }

                // The rest is going to validate by Geyser.

                switch (packet.getActionType()) {
                    case 0 -> {
                        return this.handleBlockClick(packet, this.blockPlace.useItemOn(packet));
                    }

                    // This seems to for things that is not related to block interact and only for item interaction.
                    case 1 -> {
                        // Debug: every click-air while we think the player is using an item, to see if the "done eating" click arrives and why it might not count.
                        if (player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
                            final boolean matches = packet.getItemInHand() != null && validate(SD1, packet.getItemInHand());
                            itemUseDebug("click-air while using: heldMatches=" + matches
                                    + " finishing=" + (matches && player.getItemInUse().isFinishedConsuming(SD1))
                                    + " ticksLeft=" + player.getItemInUse().getDuration()
                                    + " claimed=" + describe(packet.getItemInHand()) + " predicted=" + describe(SD1)
                                    + " using=" + describe(player.getItemInUse().getStack()));
                        }

                        if (packet.getItemInHand() == null || UnknownItem.is(SD1) || !validate(SD1, packet.getItemInHand())) {
                            // If for some reason we don't have an item here in Boar's inventory we'll inspect the client-authoritative item. Shouldn't cause
                            // too many issues since it would result in a slow-down if anything with no benefits to a cheater.
                            // TODO: Look into potential inventory bugs
                            if ((isEmpty(SD1) || UnknownItem.is(SD1)) && !isEmpty(packet.getItemInHand())) {
                                final BoarItemStack claimed = BoarItemStack.of(player.getSession(), packet.getItemInHand());
                                if (claimed.item() != null) {
                                    this.handleUseClick(packet.getItemInHand(), claimed.item());
                                }
                            }
                            if (UnknownItem.is(SD1)) {
                                this.wearUnknown(packet.getItemInHand());
                            }
                            return true;
                        }

                        // Stop the slowdown since the client restarts it itself if it keeps using
                        if (player.getItemInUse().isFinishedConsuming(SD1)) {
                            itemUseDebug("finished consuming " + describe(SD1) + " with " + player.getItemInUse().getDuration() + " ticks left");
                            player.getItemInUse().release();
                            return true;
                        }

                        BoarItemStack item = BoarItemStack.of(player.getSession(), SD1);
                        if (item.is(Items.FIREWORK_ROCKET) && player.actorDataFlag.has(EntityFlag.GLIDING)) {
//                            player.glideBoostTicks = 20; // Latest geyser break this.
                        }

                        this.handleUseClick(SD1, item.item());

                        // The server wears the item whatever actions or legacy slots the click lists (ItemUseInventoryTransaction::handle), but refuses a click whose claimed item differs in count or in tags other than Damage (InventoryTransaction::checkTransactionItemsMatch 0x109816958).
                        if (SD1.getCount() == packet.getItemInHand().getCount() && Objects.equals(tagsButDamage(SD1), tagsButDamage(packet.getItemInHand()))) {
                            this.wear(SD1);
                        }
                    }
                }
            }
        }

        return true;
    }

    // Boar's rules for ghost blocks run after BlockPlace decides and before Boar's world and inventory follow the click, which they do only when the click goes on.
    private boolean handleBlockClick(final InventoryTransactionPacket packet, final BlockPlace.Result result) {
        final Vector3i position = result.clicked();
        switch (result.outcome()) {
            case NOTHING -> {
                return true;
            }
            case REFUSED -> {
                return fail(result.failReason());
            }
            case PREDICTED_FAILURE -> {
                // Prevent mega block desync. Boar's own held item decides, as the block definition in the click is the client's word and the server places the block anyway.
                final ItemData held = player.compensatedInventory.inventoryContainer.getHeldItemData();
                final boolean holdsBlock = UnknownItem.is(held) || !isEmpty(held) && BoarItemStack.of(player.getSession(), held).item().isBlock();
                this.shouldDropPacket = holdsBlock;

                if (this.lastFailureDebugTick != player.tick || !position.equals(this.lastFailureDebugPos)) {
                    this.lastFailureDebugTick = player.tick;
                    this.lastFailureDebugPos = position;
                    placementDebug("skipped clicked=" + position + " face=" + packet.getBlockFace() + " reason=client predicted failure dropped=" + holdsBlock);
                }
                return true;
            }
            case INTERACTED -> {
                this.applyWrites(result);
                if (result.note() != null) {
                    placementDebug(result.note());
                }
                return true;
            }
        }

        final Vector3i newBlockPos = result.neighbor();
        if (result.clickedBlock().isAir() && !player.blockPlacements.isUnansweredPlacement(position)) {
            // The player can "click" against AIR during SIMULATION_TICK placements, as MCBE's block chaining does not care if the block is air or not.
            BlockUtil.restoreCorrectBlock(player, newBlockPos);
            BlockUtil.restoreCorrectBlock(player, position);

            // At high ping the server can briefly turn a block the client stands on back into air (optimistic block updates for surrounding blocks)
            // Just keep the click from reaching the server for now
            this.shouldDropPacket = true;
            placementDebug("denied clicked=" + position + " face=" + result.face() + " reason=clicked block is air, resynced");
            if (Boar.getInstance().getPlatform().developerDebug()) {
                sendPopup("§cPLACE_AIR (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
            }
            return true;
        }

        if (player.blockPlacements.exceedsGhostBlockChain(position)) {
            BlockUtil.restoreCorrectBlock(player, newBlockPos);
            BlockUtil.restoreCorrectBlock(player, position);
            this.shouldDropPacket = true;
            placementDebug("denied clicked=" + position + " face=" + result.face() + " reason=clicked block is a refused ghost block");
            if (Boar.getInstance().getPlatform().developerDebug()) {
                sendPopup("§cGHOST_BLOCK (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
            }
            return true;
        }

        this.applyItemUse(packet, result);
        return true;
    }

    private void applyWrites(final BlockPlace.Result result) {
        for (final BlockPlace.BlockWrite write : result.writes()) {
            player.compensatedWorld.updateBlock(write.position(), write.layer(), write.runtimeId());
        }
    }

    private void applyItemUse(final InventoryTransactionPacket packet, final BlockPlace.Result result) {
        final CompensatedInventory inventory = player.compensatedInventory;
        this.applyWrites(result);
        switch (result.heldItemChange()) {
            case EMPTY_BUCKET -> this.emptyHeldBucket(inventory);
            case FILL_BUCKET -> {
                if (player.actorGameType.gameType != GameType.CREATIVE) {
                    fillHeldBucket(inventory, result.heldItem(), result.filledBucket());
                }
            }
            case NONE -> {
            }
        }

        final BlockPlace.Placement placement = result.placement();
        if (placement == null) {
            return;
        }
        final ItemCache heldItem = result.heldItem();
        final Vector3i placePos = placement.position();
        if (placePos == null) {
            placementDebug("unknown block... not mapped (or inv handling)? item=" + describe(packet.getItemInHand()));
            if (Boar.getInstance().getPlatform().developerDebug()) {
                sendPopup("§cUNMAPPED_ITEM_BLOCK");
            }
        } else if (placement.refusal() != null) {
            placementDebug("denied placePos=" + placePos + " reason=" + placement.refusal());
            BlockUtil.restoreCorrectBlock(player, placePos);
            return;
        } else {
            placementDebug("attempt clicked=" + result.clicked() + " face=" + result.face() + " placePos=" + placePos
                    + " replacesClicked=" + placement.replacesClicked() + " mergesSlab=" + placement.mergesSlab() + " item=" + describe(heldItem.getData())
                    + " prediction=" + result.prediction() + " playerBox=" + player.aabbShape.boundingBox);

            player.blockPlacements.onClientPlace(placePos, result.clicked(), Direction.fromInt(result.face()), placement.replacedRuntimeId());
            player.compensatedWorld.updateBlock(placePos, 0, placement.placedRuntimeId());
            placementDebug("placed placePos=" + placePos + " runtimeId=" + placement.placedRuntimeId());
        }

        if (player.actorGameType.gameType != GameType.CREATIVE) {
            if (heldItem.count() - 1 <= 0) {
                inventory.inventoryContainer.set(inventory.heldItemSlot, ItemCache.AIR);
            } else {
                inventory.inventoryContainer.set(inventory.heldItemSlot, heldItem.clone().count(heldItem.count() - 1));
            }
        }
    }

    // Checked also with no screen open, since the client sends requests from its hotbar keys and from its own inventory screen before Boar knows of it.
    public boolean handle(final ItemStackRequestPacket packet) {
        if (player.compensatedInventory.openContainer != null) {
            player.doingInventoryAction = true;
        }
        return this.handle(packet.getRequests());
    }

    public boolean handle(final List<ItemStackRequest> requests) {
        this.failReason = null;
        this.refusedRequests.clear();

        final ItemRequestProcessor processor = new ItemRequestProcessor(player);
        final Set<Integer> ids = new HashSet<>();
        for (final ItemStackRequest request : requests) {
            // The client never sends the ID of a request that waits for its answer, and the answer to that ID would apply the predictions of both requests.
            if (!ids.add(request.getRequestId()) || player.compensatedInventory.awaitsAnswer(request.getRequestId())) {
                processor.refuse(request);
                this.refusedRequests.add(request);
                continue;
            }
            if (request.getActions().length == 0) {
                continue;
            }
            player.compensatedInventory.awaitAnswer(request.getRequestId());

            // Failures do not drop the request. We process everything like before,
            // collect every fail reason, and report them all after the loop.
            processor.processAll(request);
        }

        final List<String> skipped = processor.getSkippedReasons();
        if (!skipped.isEmpty()) {
            Boar.debug(player.getSession().name() + ": item stack actions not checked, "  + skipped.size() + " [" + String.join(" | ", skipped) + "]", Boar.DebugMessage.INFO);
        }

        final List<String> reasons = processor.getFailReasons();
        if (!reasons.isEmpty()) {
            return fail("requests=" + requests.size() + ", failed actions=" + reasons.size()
                    + " [" + String.join(" | ", reasons) + "]");
        }

        return true;
    }

    // HumanoidArmorItem::use and the minecraft:wearable use (0x109696764): whether a click with this item puts it on over this worn piece.
    // A piece with Curse of Binding stays on outside creative, an item locked in its slot does not move, and the minecraft:wearable use swaps with a worn piece only a stack of 1.
    private boolean wears(final ItemData item, final ItemData worn) {
        if (lockedInSlot(item)) {
            return false;
        }
        if (isEmpty(worn)) {
            return true;
        }
        return !lockedInSlot(worn) && (player.actorGameType.gameType == GameType.CREATIVE || !CompensatedInventory.getEnchantments(worn).containsKey(Enchantment.BINDING_CURSE))
                && (componentsIfWearable(item) == null || item.getCount() == 1);
    }

    private void wear(final ItemData held) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final int armorSlot = armorSlotOf(held);
        if (armorSlot < 0) {
            return;
        }
        final ItemData worn = inventory.armorContainer.get(armorSlot).getData();
        if (!this.wears(held, worn)) {
            return;
        }
        // The minecraft:wearable use puts one item into an empty slot and takes it from the hand only outside creative.
        if (componentsIfWearable(held) != null && isEmpty(worn)) {
            inventory.armorContainer.set(armorSlot, held.toBuilder().count(1).build());
            if (player.actorGameType.gameType != GameType.CREATIVE) {
                inventory.inventoryContainer.set(inventory.heldItemSlot, held.getCount() > 1 ? held.toBuilder().count(held.getCount() - 1).build() : ItemData.AIR);
            }
            return;
        }
        // HumanoidArmorItem::use swaps the whole stack.
        inventory.inventoryContainer.set(inventory.heldItemSlot, inventory.armorContainer.getBacking(armorSlot));
        inventory.armorContainer.set(armorSlot, held);
    }

    // The server wears the item Boar does not know if it is the armor the client claims, so Boar knows neither the piece worn nor the one left in the hand.
    private void wearUnknown(final ItemData claimed) {
        final CompensatedInventory inventory = player.compensatedInventory;
        final int armorSlot = armorSlotOf(claimed);
        if (armorSlot < 0) {
            return;
        }
        if (!this.wears(claimed, inventory.armorContainer.get(armorSlot).getData())) {
            return;
        }
        inventory.armorContainer.set(armorSlot, UnknownItem.of(1));
        inventory.inventoryContainer.set(inventory.heldItemSlot, UnknownItem.of(inventory.inventoryContainer.get(inventory.heldItemSlot).getData().getCount()));
    }

    // ItemStackBase::getArmorSlot, whatever slot the transaction names: the slot of a minecraft:wearable component, else the kind a vanilla armor name ends in, or -1 for an item not worn by a click, as heads and pumpkins are not.
    private static int armorSlotOf(final ItemData item) {
        if (isEmpty(item) || item.getDefinition() == null || item.getDefinition().getIdentifier() == null) {
            return -1;
        }
        final ItemDefinition definition = item.getDefinition();
        final NbtMap components = componentsIfWearable(item);
        if (components != null) {
            if (components.containsKey("minecraft:block_placer") || !(((NbtMap) components.get("minecraft:wearable")).get("slot") instanceof String slot)) {
                return -1;
            }
            return switch (slot) {
                case "slot.armor.head" -> 0;
                case "slot.armor.chest" -> 1;
                case "slot.armor.legs" -> 2;
                case "slot.armor.feet" -> 3;
                case "slot.armor.body" -> 4;
                default -> -1;
            };
        }
        if (!definition.getIdentifier().startsWith("minecraft:")) {
            return -1;
        }
        final String name = definition.getIdentifier().substring("minecraft:".length());
        if (name.endsWith("_helmet")) {
            return 0;
        }
        if (name.endsWith("_chestplate") || name.equals("elytra")) {
            return 1;
        }
        if (name.endsWith("_leggings")) {
            return 2;
        }
        if (name.endsWith("_boots")) {
            return 3;
        }
        return -1;
    }

    // The components of an item with a minecraft:wearable component, or null.
    private static NbtMap componentsIfWearable(final ItemData item) {
        final ItemDefinition definition = item.getDefinition();
        return definition != null && definition.isComponentBased() && definition.getComponentData() != null && definition.getComponentData().get("components") instanceof NbtMap components
                && components.get("minecraft:wearable") instanceof NbtMap ? components : null;
    }

    // The minecraft:item_lock of lock_in_slot.
    private static boolean lockedInSlot(final ItemData item) {
        return item.getTag() != null && item.getTag().get("minecraft:item_lock") instanceof Number mode && mode.intValue() == 1;
    }

    private void handleUseClick(final ItemData usedItem, final Item item) {
        // A click in another slot starts a new use, as Player::startUsingItem replaces the item in use with the one of the selected slot.
        if (player.actorDataFlag.has(EntityFlag.USING_ITEM) && player.getItemInUse().getSlot() == player.compensatedInventory.heldItemSlot) {
            return;
        }
        if (player.getItemInUse().startFromTransaction(usedItem, item)) {
            itemUseDebug("started using " + describe(usedItem));
        }
    }

    private void itemUseDebug(final String message) {
        Boar.debug(player.getSession().name() + ": [item-use-debug] tick=" + player.tick + " " + message, Boar.DebugMessage.INFO);
    }

    private void sendPopup(final String message) {
        final TextPacket packet = new TextPacket();
        packet.setType(TextPacket.Type.POPUP);
        packet.setSourceName("");
        packet.setMessage(message);
        packet.setXuid("");
        player.getConnection().sendPacket(packet);
    }

    // BucketItem::_useOn leaves a player in creative the full bucket.
    private void emptyHeldBucket(final CompensatedInventory inventory) {
        if (player.actorGameType.gameType != GameType.CREATIVE) {
            inventory.inventoryContainer.set(inventory.heldItemSlot, BoarItemStack.of(player.getSession(), Items.BUCKET, 1).toItemData(player.getSession()));
        }
    }

    // Same as BucketItem::_useOn: one empty bucket comes off the held stack. The filled bucket takes the held slot if the stack ran out,
    // else the first empty inventory slot (hotbar first). With no empty slot it is dropped.
    private static void fillHeldBucket(final CompensatedInventory inventory, final ItemCache held, final ItemData filled) {
        final ItemCache left = held.clone().count(held.count() - 1);
        if (left.isEmpty()) {
            inventory.inventoryContainer.set(inventory.heldItemSlot, filled);
            return;
        }
        inventory.inventoryContainer.set(inventory.heldItemSlot, left);

        for (int slot = 0; slot < inventory.inventoryContainer.getContainerSize(); slot++) {
            if (inventory.inventoryContainer.getBacking(slot).isEmpty()) {
                inventory.inventoryContainer.set(slot, filled);
                return;
            }
        }
    }

    private void placementDebug(final String message) {
        Boar.debug(player.getSession().name() + ": [placement-debug] tick=" + player.tick + " " + message, Boar.DebugMessage.INFO);
    }

    // Turn an item into a short readable string for debug messages.
    public static String describe(final ItemData item) {
        if (item == null) {
            return "null";
        }

        return describe(item.getDefinition()) + " x" + item.getCount() + (item.getDamage() != 0 ? " dmg=" + item.getDamage() : "");
    }

    public static String describe(final ItemDefinition definition) {
        if (definition == null) {
            return "?";
        }

        return definition.getIdentifier() + "/" + definition.getRuntimeId();
    }

    public static boolean validate(final ItemData predicted, final ItemData claimed) {
        if (predicted == null) {
            // Our fault?
            return true;
        }

        if (claimed == null) {
            return false;
        }

        final ItemDefinition ID1 = predicted.getDefinition();
        final ItemDefinition ID2 = claimed.getDefinition();
        if (!(ID1 instanceof SimpleItemDefinition SID1) || !(ID2 instanceof SimpleItemDefinition SID2)) {
            return true;
        }

        if (!StringUtil.sanitizePrefix(SID1.getIdentifier()).equalsIgnoreCase(StringUtil.sanitizePrefix(SID2.getIdentifier()))) {
            return false;
        }

        return ID1.getRuntimeId() == ID2.getRuntimeId();
    }

    private static NbtMap tagsButDamage(final ItemData item) {
        if (item.getTag() == null) {
            return NbtMap.EMPTY;
        }
        final NbtMapBuilder tags = item.getTag().toBuilder();
        tags.remove("Damage");
        return tags.build();
    }

    public static boolean isEmpty(final ItemData itemData) {
        if (itemData == null) {
            return true;
        }

        final int runtimeId = itemData.getDefinition().getRuntimeId();
        return itemData.getCount() <= 0 || runtimeId == 0 || runtimeId == -1;
    }

    public static boolean validate(final ItemDefinition predicted, final ItemDefinition claimed) {
        if (predicted == null) {
            // Our fault?
            return true;
        }

        if (claimed == null) {
            return false;
        }

        if (!StringUtil.sanitizePrefix(predicted.getIdentifier()).equalsIgnoreCase(StringUtil.sanitizePrefix(claimed.getIdentifier()))) {
            return false;
        }

        return predicted.getRuntimeId() == claimed.getRuntimeId();
    }
}
