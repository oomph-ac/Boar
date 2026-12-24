package ac.boar.anticheat.prediction.engine.base;

import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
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

    // The step of Levitation, which on the ground, in the air and in a liquid takes the place of the gravity. Returns whether the player has the effect. MobMovementLevitate::tickApplyLevitate (105b867b8)
    protected final boolean levitate() {
        final StatusEffect effect = player.getEffect(Effect.LEVITATION);
        if (effect == null) {
            return false;
        }
        player.stateVector.velocity.y = player.stateVector.velocity.y * 0.8F + (effect.getAmplifier() + 1) * 0.01F;
        return true;
    }

    protected final Vec3 applyClimbingSpeed(final Vec3 motion) {
        if (player.climbs(player.stateVector.position)) {
            player.fallDistance.fallDistance = 0;
            float g = Math.max(motion.y, -0.2F);
            if (g < 0.0 && player.onClimbable() && player.actorDataFlag.has(EntityFlag.SNEAKING)) {
                g = 0;
            }

            return new Vec3(motion.x, g, motion.z);
        }

        return motion;
    }
}
