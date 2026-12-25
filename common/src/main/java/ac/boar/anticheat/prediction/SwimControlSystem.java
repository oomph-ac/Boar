package ac.boar.anticheat.prediction;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// SwimControlSystemImpl::doSwimControl 104c7c5dc. A look above level pulls only with a liquid block in the first layer at the eyes (PlayerBoundingBoxStateUpdateSystem 104b63fd0), so the water in kelp, seagrass or a waterlogged block does not count.
public final class SwimControlSystem {
    private SwimControlSystem() {
    }

    public static void tick(final BoarPlayer player) {
        final boolean jumping = player.input.has(PlayerAuthInputData.JUMPING) || player.input.has(PlayerAuthInputData.AUTO_JUMPING_IN_WATER);
        if (!player.actorDataFlag.has(EntityFlag.SWIMMING) || jumping) {
            return;
        }
        final float up = MathUtil.getRotationVector(player.actorRotation.pitch, player.actorRotation.yaw).y;
        final Vector3i head = LiquidPhysicsSystem.headCell(player);
        final BoarBlockState block = player.compensatedWorld.getBlockState(head, 0);
        if (up <= 0 || block.is(Blocks.WATER) || block.is(Blocks.LAVA) || block.is(Blocks.BUBBLE_COLUMN)) {
            final float pull = up < -0.2F ? 0.085F : 0.06F;
            player.stateVector.velocity.y += pull * (up - player.stateVector.velocity.y);
        } else {
            player.stateVector.velocity.y = 0;
        }
        player.getMovementTrace().log("swim: up=" + up + " head cell=" + head + " block=" + block.block() + ", vel=" + player.stateVector.velocity);
    }
}
