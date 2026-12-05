package ac.boar.anticheat.packets.other;

import ac.boar.anticheat.check.api.Check;
import ac.boar.anticheat.check.api.impl.PacketCheck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

public class PacketCheckRunner {
    public static void fromClient(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        run(player, context, true);
    }

    public static void toClient(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        run(player, context, false);
    }

    private static void run(final BoarPlayer player, final BoarPacketContext context, final boolean fromClient) {
        for (final Check check : player.getCheckHolder().values()) {
            if (!(check instanceof PacketCheck packetCheck)) {
                continue;
            }

            if (!packetCheck.readsOnly()) {
                context.setModified();
            }
            if (fromClient) {
                packetCheck.onPacketReceived(context);
            } else {
                packetCheck.onPacketSend(context);
            }
        }
    }
}
