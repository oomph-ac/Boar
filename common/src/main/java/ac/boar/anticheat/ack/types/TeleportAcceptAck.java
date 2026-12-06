package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.math.Vec3;

// previous, previousTick and previousPosition are TeleportUtil's last queued teleport, its tick and the pending position from before this one.
public record TeleportAcceptAck(TeleportData data, long generation, TeleportData previous, long previousTick, Vec3 previousPosition) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        TeleportUtil.applyTeleportAccept(player, this);
    }

    @Override
    public void discard(BoarPlayer player) {
        player.getTeleportUtil().discard(this);
    }
}
