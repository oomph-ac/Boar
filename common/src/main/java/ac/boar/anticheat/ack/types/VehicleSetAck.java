package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;

public record VehicleSetAck(long vehicleRuntimeId, long vehicleUniqueId, long sentTick, long sentNs) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        VehiclePackets.applyVehicleSet(player, this);
    }
}
