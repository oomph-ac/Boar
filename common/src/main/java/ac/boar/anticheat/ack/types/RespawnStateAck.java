package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.input.AuthInputPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;

/** The client received a RespawnPacket for itself. */
public record RespawnStateAck(RespawnPacket.State state) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        AuthInputPackets.applyRespawnState(player, this);
    }
}
