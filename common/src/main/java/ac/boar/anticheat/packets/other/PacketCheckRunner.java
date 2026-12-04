package ac.boar.anticheat.packets.other;

import ac.boar.anticheat.check.api.Check;
import ac.boar.anticheat.check.api.impl.PacketCheck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import ac.boar.protocol.api.CloudburstPacketEvent;
import ac.boar.protocol.api.PacketListener;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

public class PacketCheckRunner implements PacketListener {
    @Override
    public void onPacketSend(final CloudburstPacketEvent event) {
        for (final Check check : event.getPlayer().getCheckHolder().values()) {
            if (!(check instanceof PacketCheck packetCheck)) {
                continue;
            }

            packetCheck.onPacketSend(event);
        }
    }

    @Override
    public void onPacketReceived(final CloudburstPacketEvent event) {
        for (final Check check : event.getPlayer().getCheckHolder().values()) {
            if (!(check instanceof PacketCheck packetCheck)) {
                continue;
            }

            packetCheck.onPacketReceived(event);
        }
    }

    // A check cancels through the event, and the cancel stays when the check throws after it. The cancel reason is the name of the first check that cancelled.
    public static void fromClient(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        final CloudburstPacketEvent event = context.event();
        for (final Check check : player.getCheckHolder().values()) {
            if (!(check instanceof PacketCheck packetCheck)) {
                continue;
            }

            try {
                packetCheck.onPacketReceived(event);
            } finally {
                if (event.isCancelled()) {
                    context.cancel(check.getClass().getSimpleName());
                }
            }
        }
    }
}
