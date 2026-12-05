package ac.boar.protocol;

import ac.boar.anticheat.Boar;

// Where a platform gives Boar each packet between the client and the server.
public final class BoarPipeline {
    private BoarPipeline() {
    }

    public static void fromClient(BoarPacketContext context) {
        run(context, BoarClientRoutes.get(context.packet().getClass()), true);
    }

    public static void fromServer(BoarPacketContext context) {
        run(context, BoarServerRoutes.get(context.packet().getClass()), false);
    }

    private static void run(BoarPacketContext context, BoarRoute<?> route, boolean fromClient) {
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
