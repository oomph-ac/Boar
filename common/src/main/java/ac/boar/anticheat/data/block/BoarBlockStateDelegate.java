package ac.boar.anticheat.data.block;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.mappings.block.Block;
import ac.boar.mappings.block.Property;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.List;

// The platform's part of a block state, which answers identity, property and collision questions.
public interface BoarBlockStateDelegate {

    int intermediaryId();

    Block block();

    BlockDefinition definition(BoarPlayer player);

    <T extends Comparable<T>> BoarBlockState with(Property<T> property, T value);

    boolean isWaterlogged();

    boolean is(Block block);

    <T extends Comparable<T>> T get(Property<T> property);

    List<Box> getCollisionBoxes();

    boolean isFaceSturdy(BoarPlayer player);

    boolean isSolidBlocking();

    Vector3i getPosition();

    int getLayer();

    // A block of the game's own, not one the server added.
    default boolean isVanilla() {
        return false;
    }

    // The seconds to mine this state, below 0 when it cannot be mined
    default float destroyTime() {
        return this.block().destroyTime();
    }

    // Whether a player holding this item can mine this state, which the client allows for seconds of 0 or more
    default boolean canBeMined(ItemData held) {
        return this.destroyTime() >= 0;
    }

    default float destroyTime(BoarPlayer player, ItemData held) {
        return this.destroyTime();
    }

    default List<String> tags(BoarPlayer player) {
        return null;
    }

    default String name(BoarPlayer player) {
        return null;
    }

    default Boolean requiresCorrectToolForDrops(BoarPlayer player) {
        return null;
    }

    default boolean hasBedrockMining(BoarPlayer player) {
        return false;
    }

    // True if placing a block against this one replaces it (tall grass, snow layer, etc.) instead of going next to it
    default boolean isReplaceable(BoarPlayer player) {
        return false;
    }

    // The local boxes of a block built from the blocks around it (fences, panes, bars, stairs, chorus plants), or null to use the state's own boxes.
    default List<Box> connectionCollisionOverride(BoarPlayer player, Vector3i pos) {
        return null;
    }
}
