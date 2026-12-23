package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerVelocityPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.MovementEffectType;

public record MovementEffectAck(MovementEffectType type, int duration) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerVelocityPackets.applyMovementEffect(player, this);
    }
}
