package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.teleport.data.TeleportData;

public record TeleportAcceptAck(TeleportData data, long generation) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        TeleportUtil.applyTeleportAccept(player, this);
    }
}
