package ac.boar.anticheat.prediction.engine.impl.fluid;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.util.math.Vec3;

public class LavaPredictionEngine extends PredictionEngine {
    public LavaPredictionEngine(final BoarPlayer player, final Vec3 input) {
        super(player, input);
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        return this.moveRelative(vec3, 0.02F);
    }

    @Override
    public void finalizeMovement() {
        this.finalizeMovement(null);
    }

    @Override
    public void finalizeMovement(final BounceGravityCorrection correction) {
        float gravity = player.getEffectiveGravity();
        player.stateVector.velocity = player.stateVector.velocity.multiply(0.5F);

        if (gravity != 0.0) {
            // MobMovementGravity::tickLavaGravity
            player.stateVector.velocity.y = BounceGravityCorrection.applyGravity(player.stateVector.velocity.y, -0.02F, correction);
        }
    }
}