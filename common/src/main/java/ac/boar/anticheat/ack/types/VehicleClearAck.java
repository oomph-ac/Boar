package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.teleport.data.TeleportData;

// The last teleport the server sent before removing the link, null if none, and whether the removal had the immediate or the rider-initiated bit.
public record VehicleClearAck(TeleportData lastTeleport, boolean exitBit) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        VehiclePackets.applyVehicleClear(player, this);
    }
}
