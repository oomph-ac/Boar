package ac.boar.anticheat.data.block.impl;

import ac.boar.anticheat.data.block.AbstractBoarBlockState;
import ac.boar.anticheat.data.block.BoarBlockStateDelegate;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.codec.v944.Bedrock_v944;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

public class SlimeBlockState extends AbstractBoarBlockState {
    public SlimeBlockState(BoarBlockStateDelegate delegate) {
        super(delegate);
    }

    @Override
    public void onSteppedOn(BoarPlayer player, Vector3i vector3i) {
        float d = Math.abs(player.stateVector.velocity.y);
        if (d < 0.1 && !player.actorDataFlag.has(EntityFlag.SNEAKING)) {
            float e = 0.4F + d * 0.2F;
            player.stateVector.velocity = player.stateVector.velocity.multiply(e, 1, e);
        }
    }

    @Override
    public void updateEntityMovementAfterFallOn(BoarPlayer player, boolean living) {
        if (player.actorDataFlag.has(EntityFlag.SNEAKING)) {
            player.stateVector.velocity.y = 0;
        } else {
            if (player.stateVector.velocity.y < 0.0) {
                player.stateVector.velocity.y = -player.stateVector.velocity.y * (living ? 1 : 0.8F);
            } else if (player.getSession().protocolVersion() >= Bedrock_v944.CODEC.getProtocolVersion()) {
                player.stateVector.velocity.y = 0;
            }
        }
    }

    @Override
    public float getBlockBounciness() {
        return 1;
    }
}
