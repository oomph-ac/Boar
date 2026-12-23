package ac.boar.anticheat.collision;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.util.math.Box;
import org.cloudburstmc.math.vector.Vector3i;

// Only the shape of a block has a state and a position. entity: the shape is a boat's or a shulker's. missingColumn: the shape is a chunk column the client does not have.
public record CollisionRecord(Box shape, BoarBlockState blockState, Vector3i sourcePosition, boolean entity, boolean missingColumn) {
}
