package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.StaticSeatTracker;

// epoch is StaticSeatTracker's sent epoch: the actor's epoch, or the new epoch for RESET. Acks from an older epoch are dropped. immediate, riderInitiated: the bits of an UNLINK
public record StaticSeatAck(StaticSeatTracker.Actor actor, Kind kind, long epoch, boolean immediate, boolean riderInitiated) implements Acknowledgment {
    public enum Kind { SPAWN, LINK, UNLINK, REMOVE, MOVE, ROTATE, RESET }

    public StaticSeatAck(StaticSeatTracker.Actor actor, Kind kind) {
        this(actor, kind, actor.epoch, false, false);
    }

    @Override
    public void apply(BoarPlayer player) {
        if (this.kind == Kind.LINK || this.kind == Kind.UNLINK) {
            VehiclePackets.queueLink(player, () -> player.staticSeatTracker.acknowledge(player, this));
        } else {
            player.staticSeatTracker.acknowledge(player, this);
        }
    }

    @Override
    public void discard(BoarPlayer player) {
        player.staticSeatTracker.discard(this);
    }
}
