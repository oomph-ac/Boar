package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;

public record BlockEntityUpdateAck(Vector3i position, NbtMap data) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerChunkPackets.applyBlockEntityUpdate(player, this);
    }
}
