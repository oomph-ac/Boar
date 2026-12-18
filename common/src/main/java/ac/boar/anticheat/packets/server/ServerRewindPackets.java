package ac.boar.anticheat.packets.server;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;

public final class ServerRewindPackets {
    public static void onMobEffect(final BoarPlayer player, final BoarPacketContext context, final MobEffectPacket packet) {
        packet.setTick(0L);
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
        packet.setTick(0L);
    }

    public static void onAttributes(final BoarPlayer player, final BoarPacketContext context, final UpdateAttributesPacket packet) {
        if (context.sender() != BoarPacketContext.Sender.BOAR) {
            packet.setTick(0L);
        }
    }
}
