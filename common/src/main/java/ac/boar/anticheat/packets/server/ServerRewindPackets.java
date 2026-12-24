package ac.boar.anticheat.packets.server;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;

public final class ServerRewindPackets {
    // A tick that the client does not have. With tick 0 a correction would undo the packet, and with a tick from its history the client would play its inputs again from there, which Boar does not.
    public static final long KEPT_BY_CORRECTIONS = Integer.MIN_VALUE;

    public static void onMobEffect(final BoarPlayer player, final BoarPacketContext context, final MobEffectPacket packet) {
        packet.setTick(keptTick(player, packet.getRuntimeEntityId()));
    }

    public static void onMovePlayer(final BoarPlayer player, final BoarPacketContext context, final MovePlayerPacket packet) {
        packet.setTick(0L);
    }

    public static void onEntityData(final BoarPlayer player, final BoarPacketContext context, final SetEntityDataPacket packet) {
        if (context.sender() != BoarPacketContext.Sender.BOAR) {
            packet.setTick(0L);
        }
    }

    public static void onMotion(final BoarPlayer player, final BoarPacketContext context, final SetEntityMotionPacket packet) {
        packet.setTick(keptTick(player, packet.getRuntimeEntityId()));
    }

    public static void onAttributes(final BoarPlayer player, final BoarPacketContext context, final UpdateAttributesPacket packet) {
        if (context.sender() != BoarPacketContext.Sender.BOAR) {
            packet.setTick(keptTick(player, packet.getRuntimeEntityId()));
        }
    }

    // The client has a history of the player and of the vehicle it steers. It takes such a packet at once and keeps it with its current tick, for a replay from an earlier one (ReplayStateComponent::_applyCorrection 1048041a8).
    private static long keptTick(final BoarPlayer player, final long runtimeEntityId) {
        final EntityCache vehicle = player.serverVehicle();
        return runtimeEntityId == player.runtimeEntityId || vehicle != null && runtimeEntityId == vehicle.getRuntimeId() ? KEPT_BY_CORRECTIONS : 0;
    }
}
