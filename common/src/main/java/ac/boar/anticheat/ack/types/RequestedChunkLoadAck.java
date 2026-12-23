package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.geyser.BoarChunkSection;

// A chunk column whose sections below firstAirSection the client asks the server for
public record RequestedChunkLoadAck(int chunkX, int chunkZ, Dimension dimension, int firstAirSection, BoarChunkSection air) implements ChunkAck {
    @Override
    public void load(CompensatedWorld world) {
        world.putRequested(this.chunkX, this.chunkZ, this.firstAirSection, this.air);
    }
}
