package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;

// A rider joining or leaving a vehicle, for the passenger order the client keeps. The vehicle is null when Boar does not track it.
public record PassengerLinkAck(long vehicleUniqueId, EntityCache vehicle, long riderUniqueId, boolean remove, float angularVelocity) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        VehiclePackets.applyPassengerLink(player, this);
    }
}
