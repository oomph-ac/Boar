package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;

// The vehicle the link names, and the two exit bits of the removal.
public record VehicleClearAck(long vehicleUniqueId, boolean immediate, boolean riderInitiated) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        VehiclePackets.applyVehicleClear(player, this);
    }
}
