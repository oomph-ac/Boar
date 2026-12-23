package ac.boar.anticheat.player.accessor;

import org.cloudburstmc.math.vector.Vector3i;

/**
 * Accessor for accessing world data from the server.
 */
public interface WorldAccessor {

    boolean isItemFrameAt(Vector3i position);
}
