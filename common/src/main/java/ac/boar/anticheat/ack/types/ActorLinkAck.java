package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;

// A rider that gets on or off a vehicle. immediate and riderInitiated are the two exit bits of a removal. sentNs: when the server's packet passed.
public record ActorLinkAck(long vehicleUniqueId, long riderUniqueId, boolean remove, boolean immediate, boolean riderInitiated, float angularVelocity, long sentNs) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        VehiclePackets.queueLink(player, () -> VehiclePackets.applyLink(player, this));
    }
}
