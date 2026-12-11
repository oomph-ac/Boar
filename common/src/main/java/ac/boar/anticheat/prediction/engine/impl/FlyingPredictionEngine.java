package ac.boar.anticheat.prediction.engine.impl;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.base.PredictionEngine;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// The travel of a flying player, the client's PlayerFlyingTravel. Its vertical control runs before the travel, with the input (LivingTicker.controlVerticalFlySpeed).
public class FlyingPredictionEngine extends PredictionEngine {
    private final float frictionOverride;
    private float friction = 1.0F;

    public FlyingPredictionEngine(final BoarPlayer player, final Vec3 input, final float frictionOverride) {
        super(player, input);
        this.frictionOverride = frictionOverride;
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        if (player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            // FlyingPlayerStuckOnGroundWorkaroundSystem::tickAutoLiftoff (105b5a978)
            if (vec3.y == 0) {
                vec3 = new Vec3(vec3.x, Float.MIN_VALUE, vec3.z);
            }
            // DefaultMoveSystems::horizontalMovement (105144790): the friction of the block under the box, or 0.6 over air. Off the ground it is 1.
            final BoarBlockState below = player.compensatedWorld.getBlockState(GenericMath.floor(player.stateVector.position.x),
                    GenericMath.floor(player.aabbShape.boundingBox.minY - 0.1F), GenericMath.floor(player.stateVector.position.z), 0);
            this.friction = below.isAir() ? 0.6F : below.getFriction();
        }

        // MobMovementSpeed::tickPlayerFlyingSpeed (105b87178)
        final float speed = player.abilities.getFlySpeed() * (player.actorDataFlag.has(EntityFlag.SPRINTING) ? 2 : 1);
        player.getMovementTrace().log("flying: speed=" + speed + " friction=" + this.friction + " override=" + this.frictionOverride);
        return this.moveRelative(vec3, speed);
    }

    @Override
    public void finalizeMovement() {
        final Vec3 velocity = player.stateVector.velocity;
        // MobMovementDrag::tickApplyPlayerFlyingVerticalDrag (105b6c028)
        velocity.y *= 1 - 0.39999998F;

        // MobMovementFriction::tickNormalFriction<PlayerFlyingTravelComponent> (105b756a4)
        final float horizontal = this.friction * this.frictionOverride * 0.91F;
        velocity.x *= horizontal;
        velocity.z *= horizontal;
        if (Math.abs(velocity.x) <= Math.ulp(1.0F)) {
            velocity.x = 0;
        }
        if (Math.abs(velocity.z) <= Math.ulp(1.0F)) {
            velocity.z = 0;
        }
    }
}
