package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.geyser.BoarChunkSection;

public record ChunkLoadAck(int chunkX, int chunkZ, Dimension dimension, BoarChunkSection[] sections, boolean[] knownSections) implements ChunkAck {
    @Override
    public void load(CompensatedWorld world) {
        world.put(this.chunkX, this.chunkZ, this.sections, this.knownSections);
    }
}
