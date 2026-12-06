package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;

public record BlockUpdateAck(Vector3i position, int layer, int runtimeId) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerChunkPackets.applyBlockUpdate(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        player.blockPlacements.onServerUpdateDropped(this.position());
    }
}
