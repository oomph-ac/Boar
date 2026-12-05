package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.player.BoarPlayer;

public record ChunkRadiusUpdateAck(int radius) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerChunkPackets.applyChunkRadiusUpdate(player, this);
    }
}
