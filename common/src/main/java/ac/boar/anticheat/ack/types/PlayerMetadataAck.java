package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.Map;

public record PlayerMetadataAck(Float width, Float height, Float scale, Map<EntityFlag, Boolean> flags, Vector3i bedPosition, long sentTick) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applyPlayerMetadata(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        if (this.flags != null && this.flags.containsKey(EntityFlag.USING_ITEM)) {
            player.getItemInUse().onServerFlagsAnswered();
        }
    }
}
