package ac.boar.anticheat.packets.player;

import ac.boar.anticheat.ack.types.MobEffectAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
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
            final MobEffectAck ack = new MobEffectAck(effect, packet.getEvent(), packet.getAmplifier(), packet.getDuration());
            if (effect == Effect.HASTE || effect == Effect.CONDUIT_POWER || effect == Effect.MINING_FATIGUE) {
                player.mobEffects.unacknowledgedBreakEffects.add(ack);
            }
            player.sendLatencyStack(ack);
        } else if (effect == Effect.JUMP_BOOST) {
            final EntityCache horse = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
            if (horse != null && horse.getVehicleType() == VehicleType.HORSE) {
                player.sendLatencyStack(new MobEffectAck(effect, packet.getEvent(), packet.getAmplifier(), packet.getDuration(), horse,
                        player.acceptedInputCount, player.acceptedInputEpoch));
            }
        }
    }

    public static void applyMobEffect(final BoarPlayer player, final MobEffectAck ack) {
        if (ack.horse() != null) {
            // The ACK holds the exact horse that was sent. A new entity may have reused its runtime ID, so compare the cached actor by identity.
            // The effect is always jump boost: PlayerEffectPackets only makes a horse effect ack for it.
            if (player.compensatedWorld.getEntity(ack.horse().getRuntimeId()) == ack.horse()) {
                if (ack.event() == MobEffectPacket.Event.ADD || ack.event() == MobEffectPacket.Event.MODIFY) {
                    ack.horse().getHorseJumpEffect().update(ack.amplifier(), ack.duration(),
                            ack.sentInputEpoch() == player.acceptedInputEpoch ? ack.sentInput() : -1, player.acceptedInputCount);
                } else if (ack.event() == MobEffectPacket.Event.REMOVE) {
                    ack.horse().getHorseJumpEffect().remove();
                }
            }
            return;
        }
        player.mobEffects.unacknowledgedBreakEffects.remove(ack);
        if (ack.event() == MobEffectPacket.Event.ADD || ack.event() == MobEffectPacket.Event.MODIFY) {
            if (ack.effect().equals(Effect.SPEED) || ack.effect().equals(Effect.SLOWNESS)) {
                player.clientNeedsMovementSpeedAttributeUpdate = true;
            }
            final StatusEffect running = player.getEffect(ack.effect());
            if (running != null && !running.hasEndedInTheClient()) {
                running.update(ack.amplifier(), ack.duration());
            } else {
                player.mobEffects.activeEffects.put(ack.effect(), new StatusEffect(ack.amplifier(), ack.duration()));
            }
        } else if (ack.event() == MobEffectPacket.Event.REMOVE) {
            player.mobEffects.activeEffects.remove(ack.effect());
        }
    }
}
