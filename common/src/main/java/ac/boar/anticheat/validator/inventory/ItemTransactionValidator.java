package ac.boar.anticheat.validator.inventory;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.InteractionResult;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.StringUtil;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.util.math.Axis;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.anticheat.validator.inventory.click.ItemRequestProcessor;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Property;
import ac.boar.mappings.block.Properties;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;
import ac.boar.mappings.item.Items;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.codec.v1001.Bedrock_v1001;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryActionData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventorySource;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@RequiredArgsConstructor
public final class ItemTransactionValidator {
    private final BoarPlayer player;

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

                final BoarBlockState boarState = player.compensatedWorld.getBlockState(position, 0);
                final Block block = boarState.block();
                switch (packet.getActionType()) {
                    case 0 -> { // TODO: Maybe... move this into a separate class?
                        if (packet.getItemInHand() == null) {
                            return true;
                        }

                        if (packet.getClientInteractPrediction() == ItemUseTransaction.PredictedResult.FAILURE) {
                            // Prevent mega block desync. Boar's own held item decides, as the block definition in the click is the client's word and the server places the block anyway.
                            final ItemData held = inventory.inventoryContainer.getHeldItemData();
                            final boolean holdsBlock = UnknownItem.is(held) || !isEmpty(held) && BoarItemStack.of(player.getSession(), held).item().isBlock();
                            this.shouldDropPacket = holdsBlock;

                            if (this.lastFailureDebugTick != player.tick || !position.equals(this.lastFailureDebugPos)) {
                                this.lastFailureDebugTick = player.tick;
                                this.lastFailureDebugPos = position;
                                placementDebug("skipped clicked=" + position + " face=" + packet.getBlockFace() + " reason=client predicted failure dropped=" + holdsBlock);
                            }
                            return true; // Player claimed to be failing this action, no need to process it.
                        }

                        if (packet.getBlockPosition() == null) {
                            return fail("ITEM_USE(place): null block position");
                        }

                        if (player.mappingInfo.isItemFrame(packet.getBlockDefinition())) {
                            return true;
                        }

                        int blockFace = packet.getBlockFace();
                        if (blockFace < 0 || blockFace > 5) {
                            return fail("ITEM_USE(place): invalid block face " + blockFace);
                        }

                        ItemCache heldItem = inventory.inventoryContainer.getHeldItemCache();
                        BoarItemStack geyserItemStack = BoarItemStack.of(player.getSession(), heldItem.getData());
                        Item item = geyserItemStack.item();

                        boolean heldItemExist = !heldItem.isEmpty();
                        boolean doingSecondaryAction = player.input.has(PlayerAuthInputData.SNEAKING) && heldItemExist;

                        if (!doingSecondaryAction) {
                            InteractionResult result = InteractionResult.TRY_WITH_EMPTY_HAND;
                            // useItemOn part.
                            if (boarState.is(Blocks.CAULDRON) &&
                                    (item.is(Items.WATER_BUCKET) || item.is(Items.LAVA_BUCKET) ||
                                            item.is(Items.POWDER_SNOW_BUCKET))) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.CAKE) && (ItemMappings.get().getCandleItems().contains(item) || boarState.get(Properties.BITES) == 0)) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (BlockMappings.get().getCandleBlocks().contains(block) && (geyserItemStack.isEmpty() && boarState.get(Properties.LIT))) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.CHISELED_BOOKSHELF)) {
//                                if (!tagCache.is(ItemTag.BOOKSHELF_BOOKS, item)) {
//                                    result = InteractionResult.TRY_WITH_EMPTY_HAND;
//                                }
//                                OptionalInt optionalInt = this.getHitSlot(blockHitResult, blockState);
//                                if (optionalInt.isEmpty()) {
//                                    return InteractionResult.PASS;
//                                }
//                                if (((Boolean)blockState.getValue(SLOT_OCCUPIED_PROPERTIES.get(optionalInt.getAsInt()))).booleanValue()) {
//                                    return InteractionResult.TRY_WITH_EMPTY_HAND;
//                                }
//                                ChiseledBookShelfBlock.addBook(level, blockPos, player, chiseledBookShelfBlockEntity, itemStack, optionalInt.getAsInt());
//                                return InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.LECTERN)) {
                                if (!boarState.get(Properties.HAS_BOOK) && geyserItemStack.isEmpty()) {
                                    result = InteractionResult.SUCCESS;
                                }
                            }

                            if (boarState.is(Blocks.NOTE_BLOCK)) {
                                if (ItemMappings.get().getHeadItems().contains(item) && blockFace == Direction.UP.ordinal()) {
                                    result = InteractionResult.SUCCESS;
                                }
                            }

                            if (boarState.is(Blocks.PUMPKIN) || boarState.is(Blocks.REDSTONE_ORE)) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.RESPAWN_ANCHOR)) {
                                if (item.is(Items.GLOWSTONE) && boarState.get(Properties.RESPAWN_ANCHOR_CHARGES) < 4) {
                                    result = InteractionResult.SUCCESS;
                                }
                            }

                            if (BlockMappings.get().getSignBlocks().contains(block)) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.SWEET_BERRY_BUSH)) {
                                if (boarState.get(Properties.AGE_3) != 3 && item.is(Items.BONE_MEAL)) {
                                    result = InteractionResult.SUCCESS;
                                }
                            }

                            if (boarState.is(Blocks.TNT)) {
                                if (item.is(Items.FLINT_AND_STEEL) || item.is(Items.FIRE_CHARGE)) {
                                    result = InteractionResult.SUCCESS;
                                }
                            }

                            if (boarState.is(Blocks.VAULT) && (geyserItemStack.isEmpty() || !boarState.get(Properties.VAULT_STATE).equals("active"))) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (result != InteractionResult.TRY_WITH_EMPTY_HAND) {
                                return true;
                            }
                            // useWithoutItem part.

                            if (boarState.is(Blocks.FURNACE) || boarState.is(Blocks.BLAST_FURNACE) || boarState.is(Blocks.ANVIL) ||
                                    boarState.is(Blocks.CHIPPED_ANVIL) || boarState.is(Blocks.DAMAGED_ANVIL) || boarState.is(Blocks.BARREL) ||
                                    boarState.is(Blocks.BEACON) || BlockMappings.get().getBedBlocks().contains(block) || boarState.is(Blocks.BREWING_STAND) ||
                                    BlockMappings.get().getButtonBlocks().contains(block) || BlockMappings.get().getChestBlocks().contains(block) ||
                                    boarState.is(Blocks.LEVER)) {
                                result = InteractionResult.SUCCESS;
                            }

                            if (boarState.is(Blocks.BELL) && packet.getClickPosition() != null && isProperHit(boarState, Direction.values()[blockFace], packet.getClickPosition().getY() - packet.getBlockPosition().getY())) {
                                result = InteractionResult.SUCCESS;
                            }

                            final Boolean open = getOrNull(boarState, Properties.OPEN);
                            if (open != null) {
                                player.compensatedWorld.updateBlock(position, 0,
                                        player.mappingInfo.fromIntermediary().applyAsInt(boarState.with(Properties.OPEN, !open).intermediaryId()));
                                result = InteractionResult.SUCCESS;

                                if (BlockMappings.get().getDoorBlocks().contains(block)) {
                                    final Vector3i bottomPos = BlockUtil.getDoorBottom(player, position, boarState);
                                    final BoarBlockState bottom = player.compensatedWorld.getBlockState(bottomPos, 0);
                                    if (!bottomPos.equals(position) && bottom.is(block)) {
                                        final boolean bottomOpen = !bottom.get(Properties.OPEN);
                                        player.compensatedWorld.updateBlock(bottomPos, 0, player.mappingInfo.fromIntermediary().applyAsInt(bottom.with(Properties.OPEN, bottomOpen).intermediaryId()));
                                        placementDebug("door top clicked=" + position + " -> bottom " + bottomPos + " open=" + bottomOpen);
                                    }
                                }
                            }

                            if (result != InteractionResult.TRY_WITH_EMPTY_HAND) {
                                return true;
                            }
                        }

                        Vector3i newBlockPos = BlockUtil.getBlockPosition(packet.getBlockPosition(), packet.getBlockFace());
                        if (item.is(Items.SCAFFOLDING)) {
                            // ScaffoldingBlockItem::_useOn (0x109936f38) grows the column up for a click on scaffolding, or on the top or bottom of a spot with scaffolding behind it (face ^ 1 is the opposite face).
                            // The client then places nothing; the server places the block and sends it.
                            // The clicked block can be one the server just placed and Boar does not have yet, so Boar must not refuse the click as a click on the air.
                            final boolean scaffoldingBehind = player.compensatedWorld.getBlockState(BlockUtil.getBlockPosition(position, blockFace ^ 1), 0).is(Blocks.SCAFFOLDING);
                            if (scaffoldingBehind ? blockFace <= 1 : boarState.is(Blocks.SCAFFOLDING)) {
                                return true;
                            }
                            // Any other click places as a block item does, also a side click on scaffolding with scaffolding behind it. A spot that holds scaffolding takes no block.
                            if (player.compensatedWorld.getBlockState(newBlockPos, 0).is(Blocks.SCAFFOLDING)) {
                                return true;
                            }
                        }

                        if (boarState.isAir() && !player.blockPlacements.isUnansweredPlacement(position)) {
                            // The player can "click" against AIR during SIMULATION_TICK placements, as MCBE's block chaining does not care if the block is air or not.
                            BlockUtil.restoreCorrectBlock(player, newBlockPos);
                            BlockUtil.restoreCorrectBlock(player, packet.getBlockPosition());


                            // At high ping the server can briefly turn a block the client stands on back into air (optimistic block updates for surrounding blocks)
                            // Just keep the click from reaching the server for now
                            this.shouldDropPacket = true;
                            placementDebug("denied clicked=" + position + " face=" + blockFace + " reason=clicked block is air, resynced");
                            if (Boar.getInstance().getPlatform().developerDebug()) {
                                sendPopup("§cPLACE_AIR (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
                            }
                            return true;
                        }

                        if (player.blockPlacements.exceedsGhostBlockChain(position)) {
                            BlockUtil.restoreCorrectBlock(player, newBlockPos);
                            BlockUtil.restoreCorrectBlock(player, packet.getBlockPosition());
                            this.shouldDropPacket = true;
                            placementDebug("denied clicked=" + position + " face=" + blockFace + " reason=clicked block is a refused ghost block");
                            if (Boar.getInstance().getPlatform().developerDebug()) {
                                sendPopup("§cGHOST_BLOCK (" + position.getX() + ", " + position.getY() + ", " + position.getZ() + ")");
                            }
                            return true;
                        }

                        // BucketItem::_useOn (0x109846180) ends the click with the bucket's own step. Geyser takes the powder snow bucket as a block item too, which must not place a second time.
                        if (item.is(Items.WATER_BUCKET)) {
                            // Water placed in the Nether should be gone right away/never placed down
                            if (!Dimension.THE_NETHER.equals(player.compensatedWorld.getDimension())) {
                                // BucketItem::emptyContents - a block that can hold water (e.g - slab, stairs) gets the water in its second layer
                                // Clicking one that already holds water, or any other block, puts the water next to it instead (see BucketItem::emptyContents)
                                final boolean fillClicked = canHoldWater(boarState) && !player.compensatedWorld.getBlockState(position, 1).is(Blocks.WATER);
                                final Vector3i target = fillClicked ? position : newBlockPos;
                                final BoarBlockState targetState = fillClicked ? boarState : player.compensatedWorld.getBlockState(newBlockPos, 0);
                                final int layer = !targetState.isAir() && canHoldWater(targetState) ? 1 : 0;
                                player.compensatedWorld.updateBlock(target, layer, player.mappingInfo.waterId());
                            }

                            this.emptyHeldBucket(inventory);
                            return true;
                        } else if (item.is(Items.LAVA_BUCKET)) {
                            player.compensatedWorld.updateBlock(newBlockPos, 0, player.mappingInfo.lavaDefinition().getRuntimeId());

                            this.emptyHeldBucket(inventory);
                            return true;
                        } else if (item.is(Items.POWDER_SNOW_BUCKET)) {
                            player.compensatedWorld.updateBlock(newBlockPos, 0, player.mappingInfo.powderSnowDefinition().getRuntimeId());

                            this.emptyHeldBucket(inventory);
                            return true;
                        } else if (item.is(Items.BUCKET)) {
                            final BoarBlockState secondLayer = player.compensatedWorld.getBlockState(position, 1);
                            Reference<Item> itemRef = null;
                            int layer = 0;
                            if (boarState.is(Blocks.WATER) && isSource(boarState)) {
                                itemRef = Items.WATER_BUCKET;
                            } else if (secondLayer.is(Blocks.WATER) && isSource(secondLayer)) {
                                layer = 1;
                                itemRef = Items.WATER_BUCKET;
                            } else if (boarState.is(Blocks.LAVA) && isSource(boarState)) {
                                itemRef = Items.LAVA_BUCKET;
                            } else if (boarState.is(Blocks.POWDER_SNOW)) {
                                itemRef = Items.POWDER_SNOW_BUCKET;
                            }

                            if (itemRef == null) {
                                return true;
                            }

                            player.compensatedWorld.updateBlock(position, layer, player.mappingInfo.airId());
                            if (player.actorGameType.gameType != GameType.CREATIVE) {
                                fillHeldBucket(inventory, heldItem, BoarItemStack.of(player.getSession(), itemRef, 1).toItemData(player.getSession()));
                            }
                            return true;
                        }

                        // When Boar does not know the held item, it places the block of the item the client names only if that block moves a player as stone does.
                        final boolean claimed = UnknownItem.is(heldItem.getData()) && packet.getItemInHand() != null;
                        final Item placedItem = claimed ? BoarItemStack.of(player.getSession(), packet.getItemInHand()).item() : item;
                        if (placedItem.isBlock()) { // Handle block item after bucket.
                            Block mappedBlock = BlockMappings.get().getItemToBlock().get(placedItem);
                            boolean known = mappedBlock != null && !mappedBlock.is(Blocks.AIR);

                            // Clicking a replaceable block (tall grass, snow layer...) puts the new block in its spot instead of next to it.
                            // Placing the same block on itself doesn't count, same as Java. Air is skipped since here it means
                            // a client block we couldn't model (see isUnansweredPlacement above), not an empty spot.
                            boolean replacesClicked = !boarState.isAir() && boarState.isReplaceable(player) && !(known && boarState.is(mappedBlock));
                            Vector3i placePos = replacesClicked ? position : newBlockPos;

                            if (known) {
                                // System.out.println(player.getSession().getBlockMappings().getBedrockBlock(mappedBlock.defaultBlockState().javaId()));
                                final float clickY = packet.getClickPosition() != null ? packet.getClickPosition().getY() : 0;
                                BoarBlockState state1 = BlockUtil.getPlacementState(player, mappedBlock, packet.getBlockPosition(), blockFace, clickY);

                                // Slab merging is skipped when the click replaces the clicked block (tall grass...), since where the client looks then is not known.
                                final Vector3i slabMergePos = !replacesClicked && BlockUtil.getSlabType(state1) != null
                                        ? BlockUtil.getSlabMergePosition(player, mappedBlock, position, blockFace) : null;
                                if (slabMergePos != null) {
                                    placePos = slabMergePos;
                                    state1 = player.compensatedWorld.getBlockState(slabMergePos, 0)
                                            .with(Properties.SLAB_TYPE, "double").with(Properties.WATERLOGGED, false);
                                }
                                if (claimed && !movesAsStone(state1)) {
                                    placementDebug("denied placePos=" + placePos + " reason=claimed block " + state1.block() + " of an item Boar does not know");
                                    BlockUtil.restoreCorrectBlock(player, placePos);
                                    return true;
                                }
                                final int placedRuntimeId = player.mappingInfo.fromIntermediary().applyAsInt(state1.intermediaryId());

                                // Don't place block if position is obstructed
                                final String blocker = this.findPlacementBlocker(placePos, placedRuntimeId, slabMergePos != null);
                                if (blocker != null) {
                                    placementDebug("denied placePos=" + placePos + " reason=" + blocker);
                                    BlockUtil.restoreCorrectBlock(player, placePos);
                                    return true;
                                }

                                placementDebug("attempt clicked=" + position + " face=" + blockFace + " placePos=" + placePos
                                        + " replacesClicked=" + replacesClicked + " mergesSlab=" + (slabMergePos != null) + " item=" + describe(heldItem.getData())
                                        + " prediction=" + packet.getClientInteractPrediction() + " playerBox=" + player.aabbShape.boundingBox);

                                player.blockPlacements.onClientPlace(placePos, packet.getBlockPosition(), Direction.fromInt(packet.getBlockFace()), player.compensatedWorld.getRawBlockAt(placePos.getX(), placePos.getY(), placePos.getZ(), 0));
                                player.compensatedWorld.updateBlock(placePos, 0, placedRuntimeId);
                                placementDebug("placed placePos=" + placePos + " runtimeId=" + placedRuntimeId);
                            } else {
                                placementDebug("unknown block... not mapped (or inv handling)? item=" + describe(packet.getItemInHand()));
                                if (Boar.getInstance().getPlatform().developerDebug()) {
                                    sendPopup("§cUNMAPPED_ITEM_BLOCK");
                                }
                            }

                            if (player.actorGameType.gameType != GameType.CREATIVE) {
                                if (heldItem.count() - 1 <= 0) {
                                    inventory.inventoryContainer.set(inventory.heldItemSlot, ItemCache.AIR);
                                } else {
                                    inventory.inventoryContainer.set(inventory.heldItemSlot, heldItem.clone().count(heldItem.count() - 1));
                                }
                            }
                        }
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

    // Entities the client lets you place blocks into (dropped items, orbs, projectiles...).
    private static final Set<String> NON_BLOCKING_ENTITIES = Set.of(
            "minecraft:item", "minecraft:xp_orb", "minecraft:arrow", "minecraft:snowball", "minecraft:egg",
            "minecraft:ender_pearl", "minecraft:thrown_trident", "minecraft:splash_potion", "minecraft:lingering_potion",
            "minecraft:xp_bottle", "minecraft:fishing_hook", "minecraft:fireball", "minecraft:small_fireball",
            "minecraft:dragon_fireball", "minecraft:wither_skull", "minecraft:wither_skull_dangerous",
            "minecraft:shulker_bullet", "minecraft:llama_spit", "minecraft:wind_charge_projectile",
            "minecraft:breeze_wind_charge_projectile", "minecraft:fireworks_rocket", "minecraft:eye_of_ender_signal",
            "minecraft:lightning_bolt", "minecraft:area_effect_cloud", "minecraft:evocation_fang",
            "minecraft:leash_knot", "minecraft:painting"
    );

    // A full block with stone's friction and jump, that does not bounce and is not climbed.
    private static boolean movesAsStone(final BoarBlockState state) {
        return state.isFullBlock() && state.getFriction() == 0.6F && state.getJumpFactor() == 1 && state.getBlockBounciness() == 0
                && !BlockMappings.get().getClimbableBlocks().contains(state.block());
    }

    // Returns why a block can't go at this spot, or null if it can.
    // mergesSlab: the spot holds a single slab that turns into a double slab. Entities still block it (SlabBlockItemUtil::convertToDoubleBlock).
    private String findPlacementBlocker(final Vector3i placePos, final int runtimeId, final boolean mergesSlab) {
        final BoarBlockState current = player.compensatedWorld.getBlockState(placePos, 0);
        if (!mergesSlab && !current.isReplaceable(player)) {
            return "spot not replaceable (" + current.block() + ")";
        }

        // Blocks with no collision (torches, flowers...) can go inside the player or entities.
        // The world stores Bedrock IDs, but block states are built from our own IDs, so convert first.
        final BoarBlockState placed = BoarBlockState.create(player.fromRawBlockId(runtimeId), placePos, 0);
        final List<Box> boxes = placed.findCollision(player, placePos, Box.EMPTY, false);
        if (boxes.isEmpty()) {
            return null;
        }

        for (final Box box : boxes) {
            if (box.intersects(player.aabbShape.boundingBox)) {
                return "intersects player box=" + box;
            }
        }

        // Entity positions are lag-compensated, so this is what the client sees.
        for (final EntityCache entity : player.compensatedWorld.getEntities().values()) {
            if (entity.getCurrent() == null || NON_BLOCKING_ENTITIES.contains(entity.getDefinition().identifier())) {
                continue;
            }

            final Box entityBox = entity.getCurrent().getBoundingBox();
            if (entityBox.getLengthX() <= 0 || entityBox.getLengthY() <= 0) {
                continue; // e.g. Geyser's zero-size nametag entities.
            }

            for (final Box box : boxes) {
                if (box.intersects(entityBox)) {
                    return "intersects entity id=" + entity.getRuntimeId() + " type=" + entity.getDefinition().identifier() + " box=" + entityBox;
                }
            }
        }

        return null;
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

    private static boolean canHoldWater(final BoarBlockState state) {
        return getOrNull(state, Properties.WATERLOGGED) != null;
    }

    private static boolean isSource(final BoarBlockState state) {
        final Integer level = getOrNull(state, Properties.LEVEL);
        return level == null || level == 0;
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

    private static <T extends Comparable<T>> T getOrNull(final BoarBlockState state, final Property<T> property) {
        try {
            return state.get(property);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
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

    private static boolean isProperHit(BoarBlockState blockState, Direction direction, float d) {
        if (direction.getAxis() == Axis.Y || d > 0.8124f) {
            return false;
        }
        Direction direction2 = blockState.get(Properties.HORIZONTAL_FACING);
        String bellAttachType = blockState.get(Properties.BELL_ATTACHMENT);
        return switch (bellAttachType) {
            case "floor" -> direction2.getAxis() == direction.getAxis();
            case "single_wall", "double_wall" -> direction2.getAxis() != direction.getAxis();
            case "ceiling" -> true;
            default -> false;
        };
    }
}
