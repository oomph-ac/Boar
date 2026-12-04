package ac.boar.protocol;

import ac.boar.anticheat.packets.input.AuthInputPackets;
import ac.boar.anticheat.packets.input.PostAuthInputPackets;
import ac.boar.anticheat.packets.other.NetworkLatencyPackets;
import ac.boar.anticheat.packets.other.PacketCheckRunner;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.packets.player.PlayerEffectPackets;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.packets.player.PlayerVelocityPackets;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.packets.server.ServerEntityPackets;
import ac.boar.anticheat.packets.server.ServerRewindPackets;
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

    // Boar's own listeners, in the order in which they run.
    private static PacketListener[] listeners() {
        return new PacketListener[]{
                new ServerRewindPackets(),
                new NetworkLatencyPackets(),
                new ServerChunkPackets(),
                new ServerEntityPackets(),
                new ServerDataPackets(),
                new PlayerEffectPackets(),
                new PlayerVelocityPackets(),
                new PlayerInventoryPackets(),
                new VehiclePackets(),
                new PacketCheckRunner(),
                new AuthInputPackets(),
                new PostAuthInputPackets()
        };
    }

    // Whether this is one of the listeners that registerAll registers.
    static boolean isOwn(PacketListener listener) {
        return OWN.contains(listener.getClass());
    }
}
