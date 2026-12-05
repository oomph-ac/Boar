package ac.boar.protocol;

import ac.boar.anticheat.packets.other.PacketCheckRunner;
import ac.boar.protocol.api.PacketListener;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public final class BoarDefaultPacketListeners {
    private static final Set<Class<?>> OWN = Arrays.stream(listeners()).map(Object::getClass).collect(Collectors.toUnmodifiableSet());

    private BoarDefaultPacketListeners() {
    }

    public static void registerAll() {
        PacketEvents.getApi().register(listeners());
    }

    private static PacketListener[] listeners() {
        return new PacketListener[]{
                new PacketCheckRunner()
        };
    }

    // Whether this is one of the listeners that registerAll registers.
    static boolean isOwn(PacketListener listener) {
        return OWN.contains(listener.getClass());
    }
}
