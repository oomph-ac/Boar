package ac.boar.anticheat.packets.other;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;

/**
 * {@link #onPing} gives a NetworkStackLatency packet on its way to the client, and {@link #onAnswer} an answer of the client,
 * to the player's {@link ac.boar.anticheat.ack.BoarAcknowledgmentTransport}, which decides what each one does.
 */
public class NetworkLatencyPackets {
    public final static long LATENCY_MAGNITUDE = 1000000L;
    public final static long PS5_LATENCY_MAGNITUDE = 1000L;

    public static void onPing(final BoarPlayer player, final BoarPacketContext context, final NetworkStackLatencyPacket packet) {
        player.getAckTransport().onPingSent(packet.getTimestamp(), !packet.isFromServer());
        packet.setFromServer(true);
    }

    public static void onAnswer(final BoarPlayer player, final BoarPacketContext context, final NetworkStackLatencyPacket packet) {
        // Bedrock player have different latency magnitude depending on the platform. We only
        // know about PS5 currently — see BedrockPlatform.PS4 (misleading name).
        long id = packet.getTimestamp() / (player.getSession().requiresPingMagnitude() ? PS5_LATENCY_MAGNITUDE : LATENCY_MAGNITUDE);
        if (player.getAckTransport().onPingReceived(id)) {
            context.consume("answer to Boar's own latency packet");
        }
    }
}
