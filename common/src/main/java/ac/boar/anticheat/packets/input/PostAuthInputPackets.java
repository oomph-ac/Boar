package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public class PostAuthInputPackets {
    public static void onInputEnd(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        player.dirtyRiptide = false;
        player.thisTickSpinAttack = false;
        player.spinHits = -1;
        player.doingInventoryAction = false;

        // Although I'd like to avoid to do this at all times, it's justttt to be safe.
        // Shouldn't desync, since we already set it to be the unvalidated position if offset is close enough
        if (!player.disableMitigations()) {
            // A teleport is pending, so the client has not received it yet. Send the teleport destination, not the old position.
            // Not while riding: the ride then decides the position.
            if (player.getTeleportUtil().getPendingTeleports() > 0 && player.getVehicleData() == null) {
                packet.setPosition(player.getTeleportUtil().getPendingTeleportPosition().toVector3f());
            } else {
                packet.setPosition(player.judged().nativePosition().toVector3f());
            }
        }
        LegacyAuthInputPackets.correctInputData(player, packet);
    }

    public static void tickPlacementsAndFlying(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        player.ghostBlocks.tick();
        player.abilities.tickFlying();
    }

    public static void cancelIfVehicleGone(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        // The server ended the ride, and the client moved the vehicle before it knew.
        if (player.getVehicleData() != null && !player.getVehicleData().pendingLeave && player.serverVehicle() == null && !player.disableMitigations()) {
            context.cancel("vehicle gone");
        }
    }

    // After the input, so that a packet that comes before the next one finds the player on foot.
    public static void leaveDeadMount(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle != null && vehicle.mountedEntity != null && vehicle.mountedEntity.dropsRiders()) {
            player.getMovementTrace().log("ride: the mount died");
            vehicle.invalidateJumpInputUnlessLeaving(player);
            VehiclePackets.endRide(player, vehicle, null, VehiclePackets.takenOff(player, vehicle, false));
        }
    }
}
