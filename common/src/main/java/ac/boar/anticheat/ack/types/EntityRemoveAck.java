package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.packets.server.ServerEntityPackets;
import ac.boar.anticheat.player.BoarPlayer;

public record EntityRemoveAck(long uniqueEntityId, EntityCache entity) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerEntityPackets.applyEntityRemove(player, this);
    }
}
