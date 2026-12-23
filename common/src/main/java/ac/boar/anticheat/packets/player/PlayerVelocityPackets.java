package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.ack.types.MovementEffectAck;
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
        if (packet.getEntityRuntimeId() != player.runtimeEntityId) {
            return;
        }

        // A tick the client does not have: with one from its history it would run its ticks again from there, and Boar does not.
        packet.setTick(Integer.MIN_VALUE);
        player.sendLatencyStack(new MovementEffectAck(packet.getEffectType(), packet.getDuration()));
    }

    public static void applyVelocity(final BoarPlayer player, final VelocityAck ack) {
        player.certainVelocity = new Vector(VectorType.VELOCITY, ack.motion());
    }

    public static void applyMovementEffect(final BoarPlayer player, final MovementEffectAck ack) {
        // TickMovementEffectsSystem (1051fd98c) never ends an effect of -1 ticks, and ends one of 0 only after the tick's move.
        final int ticks = ack.duration() == -1 ? Integer.MAX_VALUE : Math.max(1, ack.duration());
        if (ack.type() == MovementEffectType.GEYSER_BOOST) {
            player.movementEffects.geyserBoostTicks = ticks;
        } else if (ack.type() == MovementEffectType.DOLPHIN_BOOST) {
            player.movementEffects.dolphinBoostTicks = ticks;
            player.movementEffects.dolphinBoost = true;
        } else if (ack.type() == MovementEffectType.GLIDE_BOOST) {
            final boolean single = player.movementEffects.glideBoostTicks == 0 && ack.duration() == 0 || ack.duration() == Integer.MAX_VALUE;
            player.movementEffects.glideBoostTicks = single ? 1 : Math.max(1, ack.duration() / 2);
        }
    }
}
