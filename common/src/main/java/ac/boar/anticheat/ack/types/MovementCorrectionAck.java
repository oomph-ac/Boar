package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.teleport.TeleportUtil;

public record MovementCorrectionAck() implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        TeleportUtil.applyMovementCorrection(player, this);
    }
}
