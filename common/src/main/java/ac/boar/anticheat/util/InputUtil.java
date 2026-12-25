package ac.boar.anticheat.util;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public class InputUtil {
    // The client scales the move keys of a mob on foot by this (104af7760).
    public static final float WALKING_INPUT = 0.98F;

    public static Vec3 moveVector(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        Vec3 input = Vec3.ZERO.clone();

        // Player literally can't move in these cases. An immobile player still sends the keys it holds, but Mob::isImmobile stops it from moving.
        if (player.doingInventoryAction || player.isImmobile() || packet.getMotion().getX() == 0 && packet.getMotion().getY() == 0) {
            return input;
        }

        return heldMoveVector(packet.getRawMoveVector());
    }

    // The raw vector of the keys held, clamped and normalised.
    public static Vec3 heldMoveVector(final Vector2f raw) {
        Vec3 input = new Vec3(MathUtil.clamp(raw.getX(), -1, 1), 0, MathUtil.clamp(raw.getY(), -1, 1));
        if (MathUtil.sign(input.x) == input.x && MathUtil.sign(input.z) == input.z && input.x != 0 && input.z != 0) {
            // Avoid the use of sqrt if possible.
            input = input.multiply(0.70710677F);
        } else {
            float length = input.horizontalLength();
            // Player input should only be normalized if player won't gain any advantage after normalizing input.
            if (length >= 1) {
                input = new Vec3(input.x / length, 0, input.z / length);
            }
        }

        return input;
    }
}
