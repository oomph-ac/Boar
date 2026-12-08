package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.ack.types.GlideBoostAck;
import ac.boar.anticheat.ack.types.VelocityAck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.prediction.engine.data.VectorType;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.data.MovementEffectType;
import org.cloudburstmc.protocol.bedrock.packet.MovementEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;

public class PlayerVelocityPackets {
    public static void onMotion(final BoarPlayer player, final BoarPacketContext context, final SetEntityMotionPacket packet) {
        if (packet.getRuntimeEntityId() == player.runtimeEntityId) {
            player.sendLatencyStack(new VelocityAck(new Vec3(packet.getMotion())));
        }
    }

    public static void onMovementEffect(final BoarPlayer player, final BoarPacketContext context, final MovementEffectPacket packet) {
        if (packet.getEntityRuntimeId() != player.runtimeEntityId || packet.getEffectType() != MovementEffectType.GLIDE_BOOST) {
            return;
        }

        // If you have rewind history that is not 0 and send tick id 0 this will fucked up the movement~~~:tm:
        // Well anyway.... if you just send a valid tick id or send an invalid id it works fine :D
        packet.setTick(Integer.MIN_VALUE);
        player.sendLatencyStack(new GlideBoostAck(packet.getDuration()));
    }

    public static void applyVelocity(final BoarPlayer player, final VelocityAck ack) {
        player.certainVelocity = new Vector(VectorType.VELOCITY, ack.motion());
    }

    public static void applyGlideBoost(final BoarPlayer player, final GlideBoostAck ack) {
        if (player.movementEffects.glideBoostTicks == 0 && ack.duration() == 0 || ack.duration() == Integer.MAX_VALUE) {
            player.movementEffects.glideBoostTicks = 1;
            return;
        }
        player.movementEffects.glideBoostTicks = Math.max(1, ack.duration() / 2);
    }
}
