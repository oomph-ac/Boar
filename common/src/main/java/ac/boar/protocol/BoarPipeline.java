package ac.boar.protocol;

import ac.boar.anticheat.Boar;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.Set;

// Where a platform gives Boar each packet between the client and the server.
public final class BoarPipeline {
    private BoarPipeline() {
    }

    public static void fromClient(BoarPacketContext context) {
        if (context.sender() != BoarPacketContext.Sender.CLIENT) {
            throw new IllegalArgumentException("fromClient takes only packets from the client, not from " + context.sender());
        }
        run(context, BoarClientRoutes.get(context.packet().getClass()));
    }

    public static void fromServer(BoarPacketContext context) {
        if (context.sender() == BoarPacketContext.Sender.CLIENT) {
            throw new IllegalArgumentException("fromServer takes only packets from the server or Boar, not from " + context.sender());
        }
        final int held = context.player().beginServerRoute(!context.mitigationsOff);
        try {
            run(context, BoarServerRoutes.get(context.packet().getClass()));
        } finally {
            context.player().endServerRoute(held, context.dropped);
        }
    }

    // The packet types that have a route in Boar, from the client.
    public static Set<Class<? extends BedrockPacket>> fromClientTypes() {
        return BoarClientRoutes.types();
    }

    // The same, to the client.
    public static Set<Class<? extends BedrockPacket>> fromServerTypes() {
        return BoarServerRoutes.types();
    }

    private static void run(BoarPacketContext context, BoarRoute<?> route) {
        final boolean fromClient = context.sender() == BoarPacketContext.Sender.CLIENT;
        final BoarPacketHookRegistry hooks = Boar.getInstance().getPacketHookRegistry();
        if (hooks.isEmpty()) {
            route.run(context);
        } else {
            hooks.run(context, true, fromClient);
            route.run(context);
            hooks.run(context, false, fromClient);
        }
        if (context.cancelled() && !context.consumed && Boar.getConfig().debugMode()) {
            Boar.debug(context.player().getSession().name() + ": [packet-debug] cancelled " + context.packet().getClass().getSimpleName() + direction(fromClient) + " step=" + context.cancelStep()
                    + " reason=" + context.cancelReason(), Boar.DebugMessage.INFO);
        }
    }

    static String direction(boolean fromClient) {
        return fromClient ? " from the client" : " to the client";
    }
}
