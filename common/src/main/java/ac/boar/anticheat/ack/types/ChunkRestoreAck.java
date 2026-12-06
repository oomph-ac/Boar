package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.player.BoarPlayer;

// Puts back a chunk column that a step changed at once, for a chunk packet Boar dropped. It never reaches the client, so apply does nothing.
public record ChunkRestoreAck(CompensatedWorld.SavedChunk saved) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
    }

    @Override
    public void discard(BoarPlayer player) {
        player.compensatedWorld.restoreChunk(this.saved);
    }
}
