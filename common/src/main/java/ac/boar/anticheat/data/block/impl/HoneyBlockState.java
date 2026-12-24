package ac.boar.anticheat.data.block.impl;

import ac.boar.anticheat.data.block.AbstractBoarBlockState;
import ac.boar.anticheat.data.block.BoarBlockStateDelegate;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Mutable;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

public class HoneyBlockState extends AbstractBoarBlockState {
    public HoneyBlockState(BoarBlockStateDelegate delegate) {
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
    public void entityInside(BoarPlayer player, Mutable pos) {
        // The client leaves honey out in water (EntityInsideSystemImpl::EntityInside 1051884b8).
        if (player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE)) {
            return;
        }
        player.stateVector.velocity = player.stateVector.velocity.multiply(0.40000001F, 1, 0.40000001F);
        player.stateVector.velocity.y = Math.max(-0.12F, player.stateVector.velocity.y);
    }

    // HoneyBlock::getBounciness (109cdd494): -1 takes away the player's own bounce
    @Override
    public float getBlockBounciness() {
        return -1;
    }
}
