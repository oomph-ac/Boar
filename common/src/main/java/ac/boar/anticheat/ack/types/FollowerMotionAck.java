package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.packets.server.ServerEntityPackets;
import ac.boar.anticheat.player.BoarPlayer;

// A vehicle motion packet for the follower history, with the time it was sent.
public record FollowerMotionAck(long sentNs, boolean onGround, EntityCache entity) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerEntityPackets.applyFollowerMotion(player, this);
    }
}
