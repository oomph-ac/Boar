package ac.boar.anticheat.prediction.engine.impl;

import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3i;

// Ground and Air, that how they call it in BDS I guess.
public class GroundAndAirPredictionEngine extends PredictionEngine {
    private float prevSlipperiness = 0.6F;
    private boolean ground = true;
    // The flight toggle's FrictionModifierOverrideComponent, or null
    private final Float frictionOverride;

    public GroundAndAirPredictionEngine(final BoarPlayer player, final Vec3 input, final Float frictionOverride) {
        super(player, input);
        this.frictionOverride = frictionOverride;
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        Vector3i blockPos = player.getBlockPosBelowThatAffectsMyMovement();
        this.ground = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
        this.prevSlipperiness = this.ground ? player.compensatedWorld.getBlockState(blockPos, 0).getFriction() : 1.0f;
        return this.halfRelativeMovementCalculate(vec3, this.prevSlipperiness);
    }

    @Override
    public void finalizeMovement() {
        this.finalizeMovement(null);
    }

    @Override
    public void finalizeMovement(final BounceGravityCorrection correction) {
        if (!player.scaffoldDescend || player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            final StatusEffect effect = player.getEffect(Effect.LEVITATION);
            if (effect != null) {
                player.stateVector.velocity.y += (0.05f * (effect.getAmplifier() + 1) - player.stateVector.velocity.y) * 0.2f;
            } else {
                player.stateVector.velocity.y = BounceGravityCorrection.applyGravity(player.stateVector.velocity.y, -player.getEffectiveGravity(), correction);
            }
        }

        // MobMovementDrag::tickApplyGroundVerticalDrag and tickApplyAirVerticalDrag (105b69e88)
        player.stateVector.velocity.y *= player.getAirDrag(1 - 0.98F);

        // MobMovementClimb::tickAutoClimbingMob (105b3bc3c)
        if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) && player.climbs(player.stateVector.position)) {
            player.stateVector.velocity.y = 0.2F;
        }

        // MobMovementFriction::tickNormalFriction<Ground/Air> (105b713bc, 105b738f4), which zeroes a horizontal velocity of at most FLT_EPSILON instead of the multiply.
        float g = player.getHorizontalDrag(this.prevSlipperiness, this.ground, this.frictionOverride);
        player.stateVector.velocity.x *= Math.abs(player.stateVector.velocity.x) > Math.ulp(1.0F) ? g : 0;
        player.stateVector.velocity.z *= Math.abs(player.stateVector.velocity.z) > Math.ulp(1.0F) ? g : 0;
    }

    private Vec3 halfRelativeMovementCalculate(Vec3 vec3, float f) {
        final float speed = player.getFrictionInfluencedSpeed(f);
        player.getMovementTrace().log("air/ground: slipperiness=" + f + " speed=" + speed);

        return this.applyClimbingSpeed(this.moveRelative(vec3, speed));
    }
}
