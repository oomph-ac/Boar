package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;

public record ContainerOpenAck(byte id, ContainerType type, Vector3i blockPosition, long uniqueEntityId) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerInventoryPackets.applyContainerOpen(player, this);
    }
}
