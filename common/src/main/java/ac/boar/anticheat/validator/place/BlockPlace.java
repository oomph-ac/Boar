package ac.boar.anticheat.validator.place;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.InteractionResult;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.ItemCache;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.block.BlockUtil;
import ac.boar.anticheat.util.math.Axis;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import ac.boar.mappings.block.Property;
import ac.boar.mappings.item.Item;
import ac.boar.mappings.item.ItemMappings;
import ac.boar.mappings.item.Items;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// A click on a block (ITEM_USE action 0), in the steps of GameMode::useItemOn (0x109355154): the block's own use, the place position, whether the block may go there, and the item's use.
// It decides what the click does in Boar's world and inventory and changes neither.
public final class BlockPlace {
    private final BoarPlayer player;

    public BlockPlace(final BoarPlayer player) {
        this.player = player;
    }

    public enum Outcome {
        // The click goes to the server and changes nothing in Boar's model.
        NOTHING,
        // The click is invalid.
        REFUSED,
        // The client says its own use failed.
        PREDICTED_FAILURE,
        // The clicked block's own use ran, so the item was not used.
        INTERACTED,
        // The item was used on the clicked block.
        USED_ITEM
    }

    public enum HeldItemChange {
        NONE,
        EMPTY_BUCKET,
        FILL_BUCKET
    }

    public record BlockWrite(Vector3i position, int layer, int runtimeId) {
    }

    // The block a block item puts down, or for an item whose block Boar does not know, a placement with no position and no state.
    public record Placement(@Nullable Vector3i position, int replacedRuntimeId, int placedRuntimeId, boolean replacesClicked, boolean mergesSlab, @Nullable String refusal) {
        public boolean placesBlock() {
            return this.position != null && this.refusal == null;
        }
    }

    public record Result(Outcome outcome, @Nullable String failReason, Vector3i clicked, int face, @Nullable BoarBlockState clickedBlock, ItemUseTransaction.PredictedResult prediction,
                         @Nullable ItemCache heldItem, List<BlockWrite> writes, @Nullable String note, HeldItemChange heldItemChange, @Nullable ItemData filledBucket,
                         @Nullable Placement placement) {
        public Vector3i neighbor() {
            return BlockUtil.getBlockPosition(this.clicked, this.face);
        }

        static Result of(final Outcome outcome, final InventoryTransactionPacket packet) {
            return new Result(outcome, null, packet.getBlockPosition(), packet.getBlockFace(), null, packet.getClientInteractPrediction(), null, List.of(), null, HeldItemChange.NONE, null, null);
        }

        static Result refused(final String reason, final InventoryTransactionPacket packet) {
            return new Result(Outcome.REFUSED, reason, packet.getBlockPosition(), packet.getBlockFace(), null, packet.getClientInteractPrediction(), null, List.of(), null, HeldItemChange.NONE, null, null);
        }
    }

    public Result useItemOn(final InventoryTransactionPacket packet) {
        final Vector3i position = packet.getBlockPosition();
        final BoarBlockState clicked = player.compensatedWorld.getBlockState(position, 0);
        if (packet.getItemInHand() == null) {
            return Result.of(Outcome.NOTHING, packet);
        }

        if (packet.getClientInteractPrediction() == ItemUseTransaction.PredictedResult.FAILURE) {
            return Result.of(Outcome.PREDICTED_FAILURE, packet);
        }

        if (packet.getBlockPosition() == null) {
            return Result.refused("ITEM_USE(place): null block position", packet);
        }

        if (player.gameContent.blocks().isItemFrame(packet.getBlockDefinition())) {
            return Result.of(Outcome.NOTHING, packet);
        }

        final int face = packet.getBlockFace();
        if (face < 0 || face > 5) {
            return Result.refused("ITEM_USE(place): invalid block face " + face, packet);
        }

        final ItemCache heldItem = player.compensatedInventory.inventoryContainer.getHeldItemCache();
        final BoarItemStack heldStack = BoarItemStack.of(player.getSession(), heldItem.getData());
        final Item item = heldStack.item();

        final boolean doingSecondaryAction = player.input.has(PlayerAuthInputData.SNEAKING) && !heldItem.isEmpty();
        if (!doingSecondaryAction) {
            final BlockUse use = this.use(packet, clicked, heldStack, item);
            if (use != null) {
                return new Result(Outcome.INTERACTED, null, position, face, clicked, packet.getClientInteractPrediction(), heldItem, use.writes(), use.note(), HeldItemChange.NONE, null, null);
            }
        }

        if (item.is(Items.SCAFFOLDING) && this.scaffoldingPlacesNothing(clicked, position, face)) {
            return Result.of(Outcome.NOTHING, packet);
        }

        return this.useOn(packet, clicked, heldItem, item);
    }

    // ScaffoldingBlockItem::_useOn (0x109936f38) grows the column up for a click on scaffolding, or on the top or bottom of a spot with scaffolding behind it (face ^ 1 is the opposite face).
    // The client then places nothing; the server places the block and sends it.
    // The clicked block can be one the server just placed and Boar does not have yet, so Boar must not refuse the click as a click on the air.
    // Any other click places as a block item does, also a side click on scaffolding with scaffolding behind it.
    private boolean scaffoldingPlacesNothing(final BoarBlockState clicked, final Vector3i position, final int face) {
        final boolean scaffoldingBehind = player.compensatedWorld.getBlockState(BlockUtil.getBlockPosition(position, face ^ 1), 0).is(Blocks.SCAFFOLDING);
        return scaffoldingBehind ? face <= 1 : clicked.is(Blocks.SCAFFOLDING);
    }

    // The writes of a block's own use, and a line for the debug log.
    private record BlockUse(List<BlockWrite> writes, @Nullable String note) {
    }

    // Block::use (0x109e252a4): the clicked block's own use when it runs instead of the item's, or null.
    @Nullable
    private BlockUse use(final InventoryTransactionPacket packet, final BoarBlockState clicked, final BoarItemStack heldStack, final Item item) {
        final List<BlockWrite> writes = new ArrayList<>();
        String note = null;
        final Vector3i position = packet.getBlockPosition();
        final Block block = clicked.block();
        final int face = packet.getBlockFace();
        InteractionResult result = InteractionResult.TRY_WITH_EMPTY_HAND;
        // useItemOn part.
        if (clicked.is(Blocks.CAULDRON) && (item.is(Items.WATER_BUCKET) || item.is(Items.LAVA_BUCKET) || item.is(Items.POWDER_SNOW_BUCKET))) {
            result = InteractionResult.SUCCESS;
        }

        if (clicked.is(Blocks.CAKE) && (ItemMappings.get().getCandleItems().contains(item) || clicked.get(Properties.BITES) == 0)) {
            result = InteractionResult.SUCCESS;
        }

        if (BlockMappings.get().getCandleBlocks().contains(block) && (heldStack.isEmpty() && clicked.get(Properties.LIT))) {
            result = InteractionResult.SUCCESS;
        }

        if (clicked.is(Blocks.LECTERN)) {
            if (!clicked.get(Properties.HAS_BOOK) && heldStack.isEmpty()) {
                result = InteractionResult.SUCCESS;
            }
        }

        if (clicked.is(Blocks.NOTE_BLOCK)) {
            if (ItemMappings.get().getHeadItems().contains(item) && face == Direction.UP.ordinal()) {
                result = InteractionResult.SUCCESS;
            }
        }

        if (clicked.is(Blocks.PUMPKIN) || clicked.is(Blocks.REDSTONE_ORE)) {
            result = InteractionResult.SUCCESS;
        }

        if (clicked.is(Blocks.RESPAWN_ANCHOR)) {
            if (item.is(Items.GLOWSTONE) && clicked.get(Properties.RESPAWN_ANCHOR_CHARGES) < 4) {
                result = InteractionResult.SUCCESS;
            }
        }

        if (BlockMappings.get().getSignBlocks().contains(block)) {
            result = InteractionResult.SUCCESS;
        }

        if (clicked.is(Blocks.SWEET_BERRY_BUSH)) {
            if (clicked.get(Properties.AGE_3) != 3 && item.is(Items.BONE_MEAL)) {
                result = InteractionResult.SUCCESS;
            }
        }

        if (clicked.is(Blocks.TNT)) {
            if (item.is(Items.FLINT_AND_STEEL) || item.is(Items.FIRE_CHARGE)) {
                result = InteractionResult.SUCCESS;
            }
        }

        if (clicked.is(Blocks.VAULT) && (heldStack.isEmpty() || !clicked.get(Properties.VAULT_STATE).equals("active"))) {
            result = InteractionResult.SUCCESS;
        }

        if (result != InteractionResult.TRY_WITH_EMPTY_HAND) {
            return new BlockUse(List.of(), null);
        }
        // useWithoutItem part.

        if (clicked.is(Blocks.FURNACE) || clicked.is(Blocks.BLAST_FURNACE) || clicked.is(Blocks.ANVIL) ||
                clicked.is(Blocks.CHIPPED_ANVIL) || clicked.is(Blocks.DAMAGED_ANVIL) || clicked.is(Blocks.BARREL) ||
                clicked.is(Blocks.BEACON) || BlockMappings.get().getBedBlocks().contains(block) || clicked.is(Blocks.BREWING_STAND) ||
                BlockMappings.get().getButtonBlocks().contains(block) || BlockMappings.get().getChestBlocks().contains(block) ||
                clicked.is(Blocks.LEVER)) {
            result = InteractionResult.SUCCESS;
        }

        if (clicked.is(Blocks.BELL) && packet.getClickPosition() != null && isProperHit(clicked, Direction.values()[face], packet.getClickPosition().getY() - packet.getBlockPosition().getY())) {
            result = InteractionResult.SUCCESS;
        }

        final Boolean open = getOrNull(clicked, Properties.OPEN);
        if (open != null) {
            writes.add(new BlockWrite(position, 0, player.gameContent.blocks().fromIntermediary().applyAsInt(clicked.with(Properties.OPEN, !open).intermediaryId())));
            result = InteractionResult.SUCCESS;

            if (BlockMappings.get().getDoorBlocks().contains(block)) {
                final Vector3i bottomPos = BlockUtil.getDoorBottom(player, position, clicked);
                final BoarBlockState bottom = player.compensatedWorld.getBlockState(bottomPos, 0);
                if (!bottomPos.equals(position) && bottom.is(block)) {
                    final boolean bottomOpen = !bottom.get(Properties.OPEN);
                    writes.add(new BlockWrite(bottomPos, 0, player.gameContent.blocks().fromIntermediary().applyAsInt(bottom.with(Properties.OPEN, bottomOpen).intermediaryId())));
                    note = "door top clicked=" + position + " -> bottom " + bottomPos + " open=" + bottomOpen;
                }
            }
        }

        return result != InteractionResult.TRY_WITH_EMPTY_HAND ? new BlockUse(List.copyOf(writes), note) : null;
    }

    // ItemStack::useOn: BucketItem::_useOn (0x109846180) for the buckets, then BlockItem::_useOn (0x10982c914) for a block item.
    private Result useOn(final InventoryTransactionPacket packet, final BoarBlockState clicked, final ItemCache heldItem, final Item item) {
        final Vector3i position = packet.getBlockPosition();
        final int face = packet.getBlockFace();
        final Vector3i neighbor = BlockUtil.getBlockPosition(position, face);
        final List<BlockWrite> writes = new ArrayList<>();
        // BucketItem::_useOn ends the click with the bucket's own step. Boar's item mappings take the powder snow bucket as a block item too, which must not place a second time.
        if (item.is(Items.WATER_BUCKET)) {
            // Water placed in the Nether should be gone right away/never placed down
            if (!Dimension.THE_NETHER.equals(player.compensatedWorld.getDimension())) {
                // BucketItem::emptyContents - a block that can hold water (e.g - slab, stairs) gets the water in its second layer
                // Clicking one that already holds water, or any other block, puts the water next to it instead (see BucketItem::emptyContents)
                final boolean fillClicked = canHoldWater(clicked) && !player.compensatedWorld.getBlockState(position, 1).is(Blocks.WATER);
                final Vector3i target = fillClicked ? position : neighbor;
                final BoarBlockState targetState = fillClicked ? clicked : player.compensatedWorld.getBlockState(neighbor, 0);
                final int layer = !targetState.isAir() && canHoldWater(targetState) ? 1 : 0;
                writes.add(new BlockWrite(target, layer, player.gameContent.blocks().waterId()));
            }
            return this.usedItem(packet, clicked, heldItem, writes, HeldItemChange.EMPTY_BUCKET, null, null);
        } else if (item.is(Items.LAVA_BUCKET)) {
            writes.add(new BlockWrite(neighbor, 0, player.gameContent.blocks().lavaDefinition().getRuntimeId()));
            return this.usedItem(packet, clicked, heldItem, writes, HeldItemChange.EMPTY_BUCKET, null, null);
        } else if (item.is(Items.POWDER_SNOW_BUCKET)) {
            writes.add(new BlockWrite(neighbor, 0, player.gameContent.blocks().powderSnowDefinition().getRuntimeId()));
            return this.usedItem(packet, clicked, heldItem, writes, HeldItemChange.EMPTY_BUCKET, null, null);
        } else if (item.is(Items.BUCKET)) {
            final BoarBlockState secondLayer = player.compensatedWorld.getBlockState(position, 1);
            Reference<Item> itemRef = null;
            int layer = 0;
            if (clicked.is(Blocks.WATER) && isSource(clicked)) {
                itemRef = Items.WATER_BUCKET;
            } else if (secondLayer.is(Blocks.WATER) && isSource(secondLayer)) {
                layer = 1;
                itemRef = Items.WATER_BUCKET;
            } else if (clicked.is(Blocks.LAVA) && isSource(clicked)) {
                itemRef = Items.LAVA_BUCKET;
            } else if (clicked.is(Blocks.POWDER_SNOW)) {
                itemRef = Items.POWDER_SNOW_BUCKET;
            }

            if (itemRef == null) {
                return this.usedItem(packet, clicked, heldItem, writes, HeldItemChange.NONE, null, null);
            }

            writes.add(new BlockWrite(position, layer, player.gameContent.blocks().airId()));
            return this.usedItem(packet, clicked, heldItem, writes, HeldItemChange.FILL_BUCKET, BoarItemStack.of(player.getSession(), itemRef, 1).toItemData(player.getSession()), null);
        }

        // When Boar does not know the held item, it places the block of the item the client names only if that block moves a player as stone does.
        final boolean claimed = UnknownItem.is(heldItem.getData()) && packet.getItemInHand() != null;
        final Item placedItem = claimed ? BoarItemStack.of(player.getSession(), packet.getItemInHand()).item() : item;
        Placement placement = null;
        if (placedItem.isBlock()) {
            final Block mappedBlock = BlockMappings.get().getItemToBlock().get(placedItem);
            final boolean known = mappedBlock != null && !mappedBlock.is(Blocks.AIR);
            placement = known ? this.placeBlock(packet, clicked, mappedBlock, claimed) : new Placement(null, 0, -1, false, false, null);
        }
        return this.usedItem(packet, clicked, heldItem, List.of(), HeldItemChange.NONE, null, placement);
    }

    private Result usedItem(final InventoryTransactionPacket packet, final BoarBlockState clicked, final ItemCache heldItem, final List<BlockWrite> writes, final HeldItemChange heldItemChange,
                            @Nullable final ItemData filledBucket, @Nullable final Placement placement) {
        return new Result(Outcome.USED_ITEM, null, packet.getBlockPosition(), packet.getBlockFace(), clicked, packet.getClientInteractPrediction(), heldItem, List.copyOf(writes), null,
                heldItemChange, filledBucket, placement);
    }

    // BlockItem::_useOn (0x10982c914) for a block Boar knows: the place position, the state, and whether the block may go there.
    private Placement placeBlock(final InventoryTransactionPacket packet, final BoarBlockState clicked, final Block mappedBlock, final boolean claimed) {
        final Vector3i position = packet.getBlockPosition();
        final int face = packet.getBlockFace();
        final PlacePos calculated = this.calculatePlacePos(clicked, mappedBlock, position, face);
        final boolean replacesClicked = calculated.replacesClicked();
        Vector3i placePos = calculated.position();

        final float clickY = packet.getClickPosition() != null ? packet.getClickPosition().getY() : 0;
        BoarBlockState state = BlockUtil.getPlacementState(player, mappedBlock, position, face, clickY);

        // Slab merging is skipped when the click replaces the clicked block (tall grass...), since where the client looks then is not known.
        // SlabBlockItem::_calculatePlacePos (0x10a001720)
        final Vector3i slabMergePos = !replacesClicked && BlockUtil.getSlabType(state) != null ? BlockUtil.getSlabMergePosition(player, mappedBlock, position, face) : null;
        if (slabMergePos != null) {
            placePos = slabMergePos;
            state = player.compensatedWorld.getBlockState(slabMergePos, 0).with(Properties.SLAB_TYPE, "double").with(Properties.WATERLOGGED, false);
        }
        final int replacedRuntimeId = player.compensatedWorld.getRawBlockAt(placePos.getX(), placePos.getY(), placePos.getZ(), 0);
        if (claimed && !movesAsStone(state)) {
            return new Placement(placePos, replacedRuntimeId, -1, replacesClicked, slabMergePos != null, "claimed block " + state.block() + " of an item Boar does not know");
        }
        final int placedRuntimeId = player.gameContent.blocks().fromIntermediary().applyAsInt(state.intermediaryId());

        // Don't place block if position is obstructed
        final String blocker = this.mayPlace(placePos, placedRuntimeId, slabMergePos != null);
        return new Placement(placePos, replacedRuntimeId, placedRuntimeId, replacesClicked, slabMergePos != null, blocker);
    }

    private record PlacePos(Vector3i position, boolean replacesClicked) {
    }

    // BlockItem::_calculatePlacePos (0x10982f8a8): the clicked block's own spot when the new block replaces it (tall grass, snow layer...), else the neighbor on the clicked face.
    // The client also turns the face to UP for a replaced block, which Boar does not.
    private PlacePos calculatePlacePos(final BoarBlockState clickedBlock, final Block placed, final Vector3i clicked, final int face) {
        // Placing the same block on itself doesn't count, same as Java. Air is skipped: here it means a client block Boar could not model, not an empty spot.
        final boolean replacesClicked = !clickedBlock.isAir() && clickedBlock.isReplaceable(player) && !clickedBlock.is(placed);
        return new PlacePos(replacesClicked ? clicked : BlockUtil.getBlockPosition(clicked, face), replacesClicked);
    }

    // BlockSource::mayPlace (0x1097370d0): returns why a block can't go at this spot, or null if it can.
    // mergesSlab: the spot holds a single slab that turns into a double slab. Entities still block it (SlabBlockItemUtil::convertToDoubleBlock).
    private String mayPlace(final Vector3i placePos, final int runtimeId, final boolean mergesSlab) {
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

    private static boolean canHoldWater(final BoarBlockState state) {
        return getOrNull(state, Properties.WATERLOGGED) != null;
    }

    private static boolean isSource(final BoarBlockState state) {
        final Integer level = getOrNull(state, Properties.LEVEL);
        return level == null || level == 0;
    }

    private static <T extends Comparable<T>> T getOrNull(final BoarBlockState state, final Property<T> property) {
        try {
            return state.get(property);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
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
