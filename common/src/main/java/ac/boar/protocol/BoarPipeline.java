package ac.boar.protocol;

import ac.boar.anticheat.Boar;
import ac.boar.protocol.api.CloudburstPacketEvent;
import ac.boar.protocol.api.PacketListener;

// Where a platform gives Boar each packet between the client and the server.
public final class BoarPipeline {
    private BoarPipeline() {
    }

    public static void fromClient(BoarPacketContext context) {
        final BoarRoute<?> route = BoarClientRoutes.get(context.packet().getClass());
        if (route == null) {
            run(context, true);
        } else {
            run(context, route, true);
        }
    }

    public static void fromServer(BoarPacketContext context) {
        final BoarRoute<?> route = BoarServerRoutes.get(context.packet().getClass());
        if (route == null) {
            run(context, false);
        } else {
            run(context, route, false);
        }
    }

    // The listeners can clear a cancel of the event among themselves. A cancel of the context stays.
    private static void run(BoarPacketContext context, boolean fromClient) {
        CloudburstPacketEvent event = context.event;
        try {
            for (PacketListener listener : PacketEvents.getApi().getListeners()) {
                try {
                    if (fromClient) {
                        listener.onPacketReceived(event);
                    } else {
                        listener.onPacketSend(event);
                    }
                } catch (Throwable t) {
                    context.player().fault("listener " + name(listener) + " on " + event.getPacket().getClass().getSimpleName() + direction(fromClient), t);
                }
            }
        } finally {
            context.cancelled |= event.isCancelled();
        }
    }

    // The route takes the place of Boar's own listeners and runs where the first of them is, so it does not run when none of them is in the list.
    // The other listeners run in their place on the shared event, which has the cancel flag of the context, and a cancel that one of them sets drops the packet.
    private static void run(BoarPacketContext context, BoarRoute<?> route, boolean fromClient) {
        final CloudburstPacketEvent event = context.event;
        boolean routed = false;
        for (PacketListener listener : PacketEvents.getApi().getListeners()) {
            if (BoarDefaultPacketListeners.isOwn(listener)) {
                if (!routed) {
                    route.run(context);
                    routed = true;
                }
                continue;
            }
            event.setCancelled(context.cancelled());
            try {
                if (fromClient) {
                    listener.onPacketReceived(event);
                } else {
                    listener.onPacketSend(event);
                }
            } catch (Throwable t) {
                context.player().fault("listener " + name(listener) + " on " + event.getPacket().getClass().getSimpleName() + direction(fromClient), t);
            }
            if (event.isCancelled() && !context.cancelled()) {
                context.cancel("listener " + name(listener), "set the cancel flag of the event");
            }
        }
        if (context.cancelled() && !context.consumed && Boar.getConfig().debugMode()) {
            Boar.debug(context.player().getSession().name() + ": [packet-debug] cancelled " + event.getPacket().getClass().getSimpleName() + direction(fromClient) + " step=" + context.cancelStep()
                    + " reason=" + context.cancelReason(), Boar.DebugMessage.INFO);
        }
    }

    private static String direction(boolean fromClient) {
        return fromClient ? " from the client" : " to the client";
    }

    // An anonymous class has no simple name.
    private static String name(PacketListener listener) {
        final String name = listener.getClass().getSimpleName();
        return name.isEmpty() ? listener.getClass().getName() : name;
    }
}
