package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.Set;

public record PlayerMetadataAck(Float width, Float height, Float scale, Set<EntityFlag> flags, Boolean swimming, Vector3i bedPosition, long sentTick) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applyPlayerMetadata(player, this);
    }
}
