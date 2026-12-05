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

    public static void fromClient(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        run(player, context, true);
    }

    public static void toClient(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        run(player, context, false);
    }

    // A check cancels through the event, and the cancel stays when the check throws after it. The cancel reason is the name of the first check that cancelled.
    private static void run(final BoarPlayer player, final BoarPacketContext context, final boolean fromClient) {
        final CloudburstPacketEvent event = context.event();
        for (final Check check : player.getCheckHolder().values()) {
            if (!(check instanceof PacketCheck packetCheck)) {
                continue;
            }

            try {
                if (fromClient) {
                    packetCheck.onPacketReceived(event);
                } else {
                    packetCheck.onPacketSend(event);
                }
            } finally {
                if (event.isCancelled()) {
                    context.cancel(check.getClass().getSimpleName());
                }
            }
        }
    }
}
