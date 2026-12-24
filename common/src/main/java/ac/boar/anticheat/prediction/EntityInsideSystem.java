package ac.boar.anticheat.prediction;

import ac.boar.anticheat.collision.OneWayCollision;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Mutable;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.GameType;

// Applies the blocks the player's box is in to its velocity and to the slowdown of its next move, and collects the one-way ones (EntityInsideSystem::tickSetEntityInside 10514b458)
public final class EntityInsideSystem {
    private EntityInsideSystem() {
    }

    public static void tick(final BoarPlayer player) {
        // The client looks for no blocks inside a spectator (EntityInsideSystem::tickSpectatorSkipEntityInside 10514b31c).
        if (player.actorGameType.gameType == GameType.SPECTATOR) {
            return;
        }
        final Box box = player.aabbShape.boundingBox;
        // SpatialQueryUtility::forEachBlockInAABB (105bd6bc8) rounds these sums as floats, and takes no block when a chunk in the range is missing.
        final Vector3i min = Vector3i.from(box.minX + 0.001F, box.minY + 0.001F, box.minZ + 0.001F);
        final Vector3i max = Vector3i.from(box.maxX - 0.001F, box.maxY - 0.001F, box.maxZ - 0.001F);
        if (!player.compensatedWorld.hasChunksAt(min.getX(), min.getZ(), max.getX(), max.getZ())) {
            return;
        }
        final Mutable pos = new Mutable();
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int y = min.getY(); y <= max.getY(); y++) {
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    pos.set(x, y, z);
                    final BoarBlockState state = player.compensatedWorld.getBlockState(x, y, z, 0);
                    state.entityInside(player, pos);
                    OneWayCollision.collectInsideBlock(player, player.depenetration, box, state, Vector3i.from(x, y, z));
                }
            }
        }
    }
}
