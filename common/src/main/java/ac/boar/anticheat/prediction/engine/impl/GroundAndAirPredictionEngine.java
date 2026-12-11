package ac.boar.anticheat.prediction.engine.impl;

import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.util.block.specific.PowderSnowBlock;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

// Ground and Air, that how they call it in BDS I guess.
public class GroundAndAirPredictionEngine extends PredictionEngine {
    private float prevSlipperiness = 0.6F;
    // The flight toggle's FrictionModifierOverrideComponent, or 1
    private final float frictionOverride;

    public GroundAndAirPredictionEngine(final BoarPlayer player, final Vec3 input, final float frictionOverride) {
        super(player, input);
        this.frictionOverride = frictionOverride;
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        Vector3i blockPos = player.getBlockPosBelowThatAffectsMyMovement();
        this.prevSlipperiness = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) ? player.compensatedWorld.getBlockState(blockPos, 0).getFriction() : 1.0f;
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

        player.stateVector.velocity.y *= 0.98F;

        // Seems to be the case here!
        if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) && (player.onClimbable() || player.getInBlockState().is(Blocks.POWDER_SNOW) && PowderSnowBlock.canEntityWalkOnPowderSnow(player))) {
            player.stateVector.velocity.y = 0.2F;
        }

        // MobMovementFriction::tickNormalFriction<Ground/Air> (105b713bc, 105b738f4), which zeroes a horizontal velocity of at most FLT_EPSILON instead of the multiply.
        float g = this.prevSlipperiness * this.frictionOverride * 0.91F;
        player.stateVector.velocity.x *= Math.abs(player.stateVector.velocity.x) > Math.ulp(1.0F) ? g : 0;
        player.stateVector.velocity.z *= Math.abs(player.stateVector.velocity.z) > Math.ulp(1.0F) ? g : 0;
    }

    private Vec3 halfRelativeMovementCalculate(Vec3 vec3, float f) {
        final float speed = player.getFrictionInfluencedSpeed(f);
        player.getMovementTrace().log("air/ground: slipperiness=" + f + " speed=" + speed);

        vec3 = this.moveRelative(vec3, speed);
        final boolean collidedOrJumping = player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) || player.input.has(PlayerAuthInputData.JUMPING);
        if (collidedOrJumping && (player.onClimbable() || player.getInBlockState().is(Blocks.POWDER_SNOW) && PowderSnowBlock.canEntityWalkOnPowderSnow(player))) {
            player.getMovementTrace().log("air/ground: climbable/powder snow ascent");
            vec3.y = 0.2F; // kb is overriden, see MobMovementClimb::tickAutoClimbingMob
        }

        return this.applyClimbingSpeed(vec3);
    }
}
