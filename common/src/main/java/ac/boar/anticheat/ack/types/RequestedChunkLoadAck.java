package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.geyser.BoarChunkSection;

// A chunk column whose sections below firstAirSection the client asks the server for
public record RequestedChunkLoadAck(int chunkX, int chunkZ, Dimension dimension, int firstAirSection, BoarChunkSection air) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerChunkPackets.applyRequestedChunkLoad(player, this);
    }
}
