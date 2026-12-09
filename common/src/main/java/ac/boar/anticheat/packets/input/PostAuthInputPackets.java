package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public class PostAuthInputPackets {
    public static void onInputEnd(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        player.dirtyRiptide = false;
        player.thisTickSpinAttack = false;
        player.doingInventoryAction = false;

        // Although I'd like to avoid to do this at all times, it's justttt to be safe.
        // Shouldn't desync, since we already set it to be the unvalidated position if offset is close enough
        // Look at LegacyAuthInputPackets#doPostPrediction line 58
        if (!player.disableMitigations()) {
            // A teleport is pending, so the client has not received it yet. Send the teleport destination, not the old position.
            // Not while riding: the position is then the vehicle position.
            if (player.getTeleportUtil().getPendingTeleports() > 0 && player.getVehicleData() == null) {
                packet.setPosition(player.getTeleportUtil().getPendingTeleportPosition().toVector3f());
            } else {
                packet.setPosition(player.stateVector.position.add(0, player.getYOffset(), 0).toVector3f());
            }
        }
        LegacyAuthInputPackets.correctInputData(player, packet);
    }

    public static void tickPlacementsAndFlying(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        player.blockPlacements.tick();
        player.abilities.tickFlying();
    }

    public static void cancelIfVehicleGone(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        // While leaving, the platform can drop the vehicle before we get the link removal ack.
        if (player.getVehicleData() != null && !player.getVehicleData().pendingLeave && player.getEntity().vehicle() == null && !player.disableMitigations()) {
            context.cancel("vehicle gone");
        }
    }
}
