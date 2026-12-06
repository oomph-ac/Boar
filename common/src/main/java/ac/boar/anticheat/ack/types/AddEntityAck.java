package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.packets.server.ServerEntityPackets;
import ac.boar.anticheat.player.BoarPlayer;

public record AddEntityAck(EntityCache entity, CompensatedWorld.ReplacedEntity replaced) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerEntityPackets.applyAddEntity(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        player.compensatedWorld.removeAdded(this.entity, this.replaced);
    }
}
