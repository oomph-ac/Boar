package ac.boar.anticheat.prediction.engine.base;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

public abstract class PredictionEngine {
    protected final BoarPlayer player;
    // The move vector of the tick after its slowdowns.
    protected final Vec3 input;

    protected PredictionEngine(final BoarPlayer player, final Vec3 input) {
        this.player = player;
        this.input = input;
    }

    public abstract Vec3 travel(Vec3 vec3);
    public abstract void finalizeMovement();

    public void finalizeMovement(final BounceGravityCorrection correction) {
        this.finalizeMovement();
    }

    protected final Vec3 moveRelative(Vec3 delta, float f) {
        return delta.add(MathUtil.getInputVector(this.input, f, player.actorRotation.yaw));
    }

    protected final Vec3 applyClimbingSpeed(final Vec3 motion) {
        if (player.onClimbable()) {
            float g = Math.max(motion.y, -0.2F);
            if (g < 0.0 && !player.compensatedWorld.getBlockState(player.stateVector.position.toVector3i(), 0).is(Blocks.SCAFFOLDING) && player.actorDataFlag.has(EntityFlag.SNEAKING)) {
                g = 0;
            }

            return new Vec3(motion.x, g, motion.z);
        }

        return motion;
    }
}
