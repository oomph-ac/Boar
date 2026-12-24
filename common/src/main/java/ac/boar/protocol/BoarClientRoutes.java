package ac.boar.protocol;

import ac.boar.anticheat.packets.input.AuthInputPackets;
import ac.boar.anticheat.packets.input.PostAuthInputPackets;
import ac.boar.anticheat.packets.other.NetworkLatencyPackets;
import ac.boar.anticheat.packets.other.PacketCheckRunner;
import ac.boar.anticheat.packets.other.VehiclePackets;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.packets.server.ServerChunkPackets;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.InteractPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.ServerboundLoadingScreenPacket;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

// What Boar does with each packet from the client, in order. A packet type with no route gets the packet checks only.
public final class BoarClientRoutes {
    private static final Map<Class<? extends BedrockPacket>, BoarRoute<?>> ROUTES = new IdentityHashMap<>();
    private static final BoarRoute<BedrockPacket> CHECKS_ONLY = new BoarRoute<BedrockPacket>(true).always("checks", PacketCheckRunner::fromClient);

    static {
        client(InventoryTransactionPacket.class)
                .step("inventory", PlayerInventoryPackets::onTransaction)
                .always("checks", PacketCheckRunner::fromClient);
        client(ItemStackRequestPacket.class)
                .step("inventory", PlayerInventoryPackets::onItemStackRequest)
                .always("checks", PacketCheckRunner::fromClient)
                .always("cancelled requests", PlayerInventoryPackets::dropCancelledRequests);
        client(InteractPacket.class)
                .step("vehicle", VehiclePackets::onInteract)
                .always("checks", PacketCheckRunner::fromClient);
        client(ContainerClosePacket.class)
                .step("inventory", PlayerInventoryPackets::onContainerClose)
                .always("checks", PacketCheckRunner::fromClient);
        client(MobEquipmentPacket.class)
                .step("inventory", PlayerInventoryPackets::onMobEquipment)
                .always("checks", PacketCheckRunner::fromClient);
        // The first steps of these three routes record what the client did, so they run also for a cancelled packet.
        client(NetworkStackLatencyPacket.class)
                .always("latency", NetworkLatencyPackets::onAnswer)
                .always("checks", PacketCheckRunner::fromClient);
        client(ServerboundLoadingScreenPacket.class)
                .always("loading screen", ServerChunkPackets::onLoadingScreen)
                .always("checks", PacketCheckRunner::fromClient);
        client(PlayerActionPacket.class)
                .always("dimension change", ServerChunkPackets::onPlayerAction)
                .always("checks", PacketCheckRunner::fromClient);
        final AuthInputPackets input = new AuthInputPackets();
        // An input Boar refused does not count down the placement timers or move the flying state, so a client cannot run them faster by sending inputs faster than time allows.
        // An input whose vehicle is gone ran its tick, so it is cancelled after that step.
        client(PlayerAuthInputPacket.class).modifies()
                .always("checks", PacketCheckRunner::fromClient)
                .step("tick", input::onInput)
                .always("end", PostAuthInputPackets::onInputEnd)
                .step("placements and flying", PostAuthInputPackets::tickPlacementsAndFlying)
                .always("vehicle gone", PostAuthInputPackets::cancelIfVehicleGone)
                .always("dead mount", PostAuthInputPackets::leaveDeadMount)
                .always("cancelled request", PlayerInventoryPackets::dropCancelledInputRequest);
    }

    private BoarClientRoutes() {
    }

    private static <P extends BedrockPacket> BoarRoute<P> client(Class<P> type) {
        final BoarRoute<P> route = new BoarRoute<>(true);
        ROUTES.put(type, route);
        return route;
    }

    static Set<Class<? extends BedrockPacket>> types() {
        return Set.copyOf(ROUTES.keySet());
    }

    static BoarRoute<?> get(Class<? extends BedrockPacket> type) {
        final BoarRoute<?> route = ROUTES.get(type);
        return route == null ? CHECKS_ONLY : route;
    }
}
