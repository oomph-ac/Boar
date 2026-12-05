package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.player.PlayerVelocityPackets;
import ac.boar.anticheat.player.BoarPlayer;

public record GlideBoostAck(int duration) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        PlayerVelocityPackets.applyGlideBoost(player, this);
    }
}
