package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.api.CloudburstPacketEvent;
import ac.boar.protocol.api.PacketListener;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public class PostAuthInputPackets implements PacketListener {
    @Override
    public void onPacketReceived(final CloudburstPacketEvent event) {
        final BoarPlayer player = event.getPlayer();

        if (event.getPacket() instanceof PlayerAuthInputPacket packet) {
            player.dirtyRiptide = false;
            player.thisTickSpinAttack = false;
            player.doingInventoryAction = false;

            // While leaving, the platform can drop the vehicle before we get the link removal ack.
            if (player.vehicleData != null && !player.vehicleData.pendingLeave && player.getEntity().vehicle() == null) {
                event.setCancelled(true);
            }

            // The server gets Boar's position, not the client's. While a teleport is pending it gets the destination, since the client has not had the teleport yet; not while riding, as the position is then the vehicle's.
            if (player.getTeleportUtil().getPendingTeleports() > 0 && player.vehicleData == null) {
                packet.setPosition(player.getTeleportUtil().getPendingTeleportPosition().toVector3f());
            } else {
                packet.setPosition(player.position.add(0, player.getYOffset(), 0).toVector3f());
            }
            LegacyAuthInputPackets.correctInputData(player, packet);

            player.blockPlacements.tick();
            player.getFlagTracker().tickFlying();
        }
    }
}
