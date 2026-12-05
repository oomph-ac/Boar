package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;

public record EntityMetadataAck(long runtimeEntityId, EntityDataMap metadata) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applyEntityMetadata(player, this);
    }
}
