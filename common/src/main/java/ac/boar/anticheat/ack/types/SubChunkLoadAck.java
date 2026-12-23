package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.geyser.BoarChunkSection;

public record SubChunkLoadAck(int chunkX, int chunkZ, int sectionY, Dimension dimension, BoarChunkSection section, boolean known) implements ChunkAck {
    @Override
    public void load(CompensatedWorld world) {
        world.updateSection(this.chunkX, this.chunkZ, this.sectionY, this.section, this.known);
    }
}
