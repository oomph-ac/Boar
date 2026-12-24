package ac.boar.anticheat.data.block;

import ac.boar.anticheat.data.FluidState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Reference;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Mutable;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Property;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.List;

public interface BoarBlockState {
    int intermediaryId();

    Block block();

    BlockDefinition definition(BoarPlayer player);

    <T extends Comparable<T>> BoarBlockState with(Property<T> property, T value);

    boolean isWaterlogged();

    boolean isFaceSturdy(BoarPlayer player);

    // Whether the client takes the block for solid, whatever its shape: true for soul sand, false for glass and shulker boxes
    boolean isSolidBlocking();

    boolean isAir();

    // True if placing a block against this one replaces it (tall grass, snow layer, etc.) instead of going next to it.
    boolean isReplaceable(BoarPlayer player);

    // The seconds to mine this state, below 0 when it cannot be mined
    default float destroyTime() {
        return this.block().destroyTime();
    }

    // Whether a player holding this item can mine this state, which the client allows for seconds of 0 or more
    default boolean canBeMined(ItemData held) {
        return this.destroyTime() >= 0;
    }

    // The seconds PlayerDestroy::getDestroyProgress takes to mine this state with the held item in the player's game, below 0 when it cannot be mined. When Boar cannot tell which of a block's item times names the held item, the least of them.
    default float destroyTime(BoarPlayer player, ItemData held) {
        return this.destroyTime();
    }

    // The block's tags in the player's client version, such as "minecraft:is_pickaxe_item_destructible", or null when Boar does not have them
    default List<String> tags(BoarPlayer player) {
        return null;
    }

    // The block's name in the player's game, such as "minecraft:web", or null when Boar does not have it
    default String name(BoarPlayer player) {
        return null;
    }

    // Whether the break divides by 100 instead of 30 without a tool that can harvest the block, or null when Boar does not know
    default Boolean requiresCorrectToolForDrops(BoarPlayer player) {
        return null;
    }

    // Whether destroyTime, tags, name and requiresCorrectToolForDrops give what the player's Bedrock client reads
    default boolean hasBedrockMining(BoarPlayer player) {
        return false;
    }

    boolean blocksMotion(BoarPlayer player);

    void entityInside(BoarPlayer player, Mutable pos);

    default boolean isSolid(BoarPlayer player) {
        List<Box> boxes = findCollision(player, Vector3i.ZERO, Box.EMPTY, false);
        if (boxes.isEmpty()) {
            return false;
        } else {
            Box box = new Box(0, 0, 0, 0, 0, 0);
            for (Box box1 : boxes) {
                box = box1.union(box);
            }

            return box.getAverageSideLength() >= 0.7291666666666666 || box.getLengthY() >= 1.0;
        }
    }

    void updateEntityMovementAfterFallOn(BoarPlayer player, boolean living);

    List<Box> findCollision(BoarPlayer player, Vector3i pos, Box playerAABB, boolean checkAAB);

    // The one box the client takes for a block, or null (BlockType::getCollisionShape 109e5a164)
    default Box collisionShape(BoarPlayer player, Vector3i pos) {
        final List<Box> boxes = this.findCollision(player, pos, Box.EMPTY, false);
        // ScaffoldingBlock::getCollisionShape 109d46560 and PowderSnowBlock::getCollisionShape 109d2e484 give one only for an entity.
        if (boxes.isEmpty() || this.is(Blocks.SCAFFOLDING) || this.is(Blocks.POWDER_SNOW)) {
            return null;
        }
        if (boxes.size() > 1) {
            // A hopper and a brewing stand give a box of their own (HopperBlock 109cdd4a4, BrewingStandBlock::getCollisionShape 109e62a20), and a piston's arm keeps the full block of its constructor (PistonArmBlock::getCollisionShape 109d242c0).
            final Box own = this.is(Blocks.HOPPER) || this.is(Blocks.PISTON_ARM) || this.is(Blocks.STICKY_PISTON_ARM) ? Box.FULL_BLOCK
                    : this.is(Blocks.BREWING_STAND) ? new Box(0.125F, 0, 0.125F, 0.875F, 0.875F, 0.875F)
                    : null;
            if (own != null) {
                return own.offset(pos.getX(), pos.getY(), pos.getZ());
            }
        }
        Box around = boxes.getFirst();
        for (Box box : boxes) {
            around = around.union(box);
        }
        return around;
    }

    List<Box> getCollisionBoxes();

    default boolean isFullBlock() {
        final List<Box> boxes = this.getCollisionBoxes();
        return boxes.size() == 1 && boxes.getFirst().equals(Box.FULL_BLOCK);
    }

    default boolean isVanilla() {
        return false;
    }

    float getJumpFactor();

    float getFriction();

    float getBlockBounciness();

    Vector3i getPosition();

    int getLayer();

    FluidState getFluidState(int level);

    boolean is(Block block);

    boolean is(Reference<Block> block);

    <T extends Comparable<T>> T get(Property<T> property);

    // What this block does to an entity inside it. EntityInsideSystem::tickSetEntityInside (0x10514b458) picks it by the block's name.
    default InsideBlock insideBlock() {
        if (this.is(Blocks.COBWEB)) {
            return InsideBlock.WEB;
        } else if (this.is(Blocks.HONEY_BLOCK)) {
            return InsideBlock.HONEY;
        } else if (this.is(Blocks.POWDER_SNOW)) {
            return InsideBlock.POWDER_SNOW;
        } else if (this.is(Blocks.SWEET_BERRY_BUSH)) {
            return InsideBlock.SWEET_BERRY_BUSH;
        } else if (this.is(Blocks.BUBBLE_COLUMN)) {
            return InsideBlock.BUBBLE_COLUMN;
        } else if (this.is(Blocks.LILY_PAD)) {
            return InsideBlock.WATERLILY;
        }
        return InsideBlock.NONE;
    }

    static BoarBlockState create(int blockId, Vector3i pos, int layer) {
        return BoarBlockStateInst.factory().create(blockId, pos, layer);
    }
}
