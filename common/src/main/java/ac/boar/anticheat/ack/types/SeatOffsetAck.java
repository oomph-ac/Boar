package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3f;

public record SeatOffsetAck(Vector3f seatOffset) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applySeatOffset(player, this);
    }
}
