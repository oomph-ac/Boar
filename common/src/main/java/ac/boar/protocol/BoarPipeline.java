package ac.boar.protocol;

import ac.boar.protocol.api.CloudburstPacketEvent;
import ac.boar.protocol.api.PacketListener;

// Where a platform gives Boar each packet between the client and the server.
public final class BoarPipeline {
    private BoarPipeline() {
    }

    public static void fromClient(BoarPacketContext context) {
        run(context, true);
    }

    public static void fromServer(BoarPacketContext context) {
        run(context, false);
    }

    private static void run(BoarPacketContext context, boolean fromClient) {
        CloudburstPacketEvent event = context.event;
        for (PacketListener listener : PacketEvents.getApi().getListeners()) {
            try {
                if (fromClient) {
                    listener.onPacketReceived(event);
                } else {
                    listener.onPacketSend(event);
                }
            } catch (Throwable t) {
                context.player().fault("listener " + listener.getClass().getSimpleName() + " on " + event.getPacket().getClass().getSimpleName() + (fromClient ? " from the client" : " to the client"), t);
            }
        }
    }
}
