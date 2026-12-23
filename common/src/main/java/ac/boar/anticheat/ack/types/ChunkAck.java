package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;

// What a chunk packet changes in one column of the world
public interface ChunkAck extends Acknowledgment {
    int chunkX();

    int chunkZ();

    Dimension dimension();

    void load(CompensatedWorld world);

    @Override
    default void apply(BoarPlayer player) {
        try {
            if (this.dimension() == player.compensatedWorld.getDimension()) {
                this.load(player.compensatedWorld);
            }
        } finally {
            player.ghostBlocks.onChunkAnswered(this.chunkX(), this.chunkZ());
        }
    }

    @Override
    default void discard(BoarPlayer player) {
        player.ghostBlocks.onChunkAnswered(this.chunkX(), this.chunkZ());
    }
}
