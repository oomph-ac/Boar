package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.ack.types.MobEffectAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;

public class PlayerEffectPackets {
    public static void onMobEffect(final BoarPlayer player, final BoarPacketContext context, final MobEffectPacket packet) {
        Effect effect = Effect.byId(packet.getEffectId());
        if (effect == null) {
            return;
        }

        if (packet.getRuntimeEntityId() == player.runtimeEntityId) {
            player.sendLatencyStack(new MobEffectAck(effect, packet.getEvent(), packet.getAmplifier(), packet.getDuration()));
        } else if (effect == Effect.JUMP_BOOST) {
            final EntityCache horse = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
            if (horse != null && horse.getVehicleType() == VehicleType.HORSE) {
                player.sendLatencyStack(new MobEffectAck(effect, packet.getEvent(), packet.getAmplifier(), packet.getDuration(), horse,
                        player.acceptedInputCount, player.acceptedInputEpoch));
            }
        }
    }
}
