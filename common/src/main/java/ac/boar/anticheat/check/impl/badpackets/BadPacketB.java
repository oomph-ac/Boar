package ac.boar.anticheat.check.impl.badpackets;

import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.anticheat.check.api.impl.PacketCheck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

@CheckInfo(name = "Bad Packet", type = "B")
public final class BadPacketB extends BaseCheck implements PacketCheck {
    public BadPacketB(BoarPlayer player) {
        super(player);
    }

    @Override
    public boolean readsOnly() {
        return true;
    }

    @Override
    public void onPacketReceived(BoarPacketContext context) {
        if (!(context.packet() instanceof PlayerAuthInputPacket packet)) {
            return;
        }

        float yaw = packet.getRotation().getY();
        float wrappedX = MathUtil.clamp(packet.getRotation().getX(), -90, 90);
        // Java sends an unwrapped yaw, Bedrock does not. Both -180 and 180 pass, since they are the same direction.
        if (!(yaw >= -180 && yaw <= 180)) {
            fail("claimedYaw=" + yaw + ", wrappedYaw=" + MathUtil.wrapDegrees(yaw));
        } else if (wrappedX != packet.getRotation().getX()) {
            fail("claimedPitch=" + packet.getRotation().getX() + ", wrappedPitch=" + wrappedX);
        } else {
            return;
        }

        // Should be safe to kick?
        if (!player.disableMitigations()) {
            player.kick("Invalid auth input packet!");
        }
    }
}
