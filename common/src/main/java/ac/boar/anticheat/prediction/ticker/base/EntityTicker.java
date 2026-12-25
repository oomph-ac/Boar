package ac.boar.anticheat.prediction.ticker.base;

import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.MoveTowardsClosestSpaceFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.collision.Collider;
import ac.boar.anticheat.collision.MovementCollision;
import ac.boar.anticheat.prediction.LiquidPhysicsSystem;
import ac.boar.anticheat.prediction.engine.data.BounceGravityCorrection;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;
import lombok.RequiredArgsConstructor;

import org.cloudburstmc.protocol.bedrock.codec.v975.Bedrock_v975;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@RequiredArgsConstructor
public class EntityTicker {
    private static final float COLLISION_EPSILON = 1.0E-5f;
    private static final float FLT_EPSILON = 1.1920929E-7f;
    private static final float MIN_BOUNCE_SPEED = 0.08f + FLT_EPSILON;

    protected final BoarPlayer player;

    public void tick() {
        this.baseTick();
    }

    public void baseTick() {
        player.inBlockState = null;

        LiquidPhysicsSystem.senseEyes(player, LiquidPhysicsSystem.senseWater(player));
        this.updateSwimming();
    }

    private void updateSwimming() {
        if (player.actorDataFlag.has(EntityFlag.SWIMMING)) {
            player.actorDataFlag.set(EntityFlag.SWIMMING, player.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) && player.getVehicleData() == null);
        }
    }

    public final BounceGravityCorrection doSelfMove(Vec3 vec3) {
        if (player.abilities.abilities.contains(Ability.NO_CLIP)) {
            player.getMovementTrace().log("move: noclip, no collision applied");
            player.setPos(player.stateVector.position.add(vec3));
            player.boxFromPosition = false;
            return null;
        }

        if (player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier.lengthSquared() > 1.0E-7) {
            player.getMovementTrace().log("move: stuck multiplier " + player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier
                    + " applied, velocity zeroed");
            vec3 = vec3.multiply(player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier);
            player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier = Vec3.ZERO;
            player.stateVector.velocity = Vec3.ZERO.clone();
        }

        Vec3 oldVec3 = vec3.clone();
        boolean wasOnGround = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
        // Where Boar took its position from the client's eyes, it can sit up to one float step of the eyes' Y inside the floor the client's box stands on (0.000015 at Y 256), so a move that asks for no Y, or for the lift-off of a flight, and only lifts the box out of that step is no vertical collision.
        // After a server position the client's box is rounded the same way (boxFromPosition), so there the lift is a vertical collision.
        final float eyesUlp = player.boxFromPosition ? 0 : Math.ulp(Math.abs(player.stateVector.position.y) + player.getPlayerYOffset());
        final boolean pushTowardsClosestSpace = this.player.actorDataFlag.has(EntityFlag.PUSH_TOWARDS_CLOSEST_SPACE);
        final Collider.MoveResult moveResult = Collider.collideMove(player, Collider.maybeBackOffFromEdge(player, vec3), this.player.depenetration, pushTowardsClosestSpace);
        // ActorMoveSystemImpl::updateDepenetration 105071694
        player.entityContext.addOrRemoveComponent(MoveTowardsClosestSpaceFlagComponent.TYPE, pushTowardsClosestSpace && this.player.depenetration.penetratedLastMove());
        vec3 = moveResult.requestedMovement();
        final Vec3 vec32 = moveResult.clippedMovement();
        player.setPos(player.stateVector.position.add(vec32));

        player.getMovementTrace().log("move: input=" + oldVec3 + " afterEdgeBackoff=" + vec3
                + " afterCollide=" + vec32 + " penetrationSum=" + this.player.depenetration.lastPenetrationSum()
                + " depenetrationFlags=" + this.player.depenetration.flags() + " newPos=" + this.player.stateVector.position);

        boolean collidedX = Math.abs(vec3.x - vec32.x) >= COLLISION_EPSILON;
        boolean collidedZ = Math.abs(vec3.z - vec32.z) >= COLLISION_EPSILON;
        player.setHorizontalCollision(collidedX, collidedZ);
        // FinalizeMoveSystemImpl::tickFinalizeMoveSystem
        final float lift = vec32.y - vec3.y;
        final boolean eyesRoundingLift = (vec3.y == 0 || vec3.y == Float.MIN_VALUE) && lift > 0 && lift <= eyesUlp;
        player.boxFromPosition = false;
        player.entityContext.addOrRemoveComponent(VerticalCollisionFlagComponent.TYPE, Math.abs(vec3.y - vec32.y) > FLT_EPSILON && !eyesRoundingLift);
        player.entityContext.addOrRemoveComponent(OnGroundFlagComponent.TYPE, (player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) && vec3.y < 0.0F) || (wasOnGround && !player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) && vec3.y == 0));

        // Vanilla zeroes the velocity on each axis that the sneak edge guard reduced to zero
        // (SneakMovementSystem::tickSneakMovementSystem, 1.26.30, FLT_EPSILON test).
        final boolean edgeBackedOffX = oldVec3.x != vec3.x, edgeBackedOffZ = oldVec3.z != vec3.z;
        if (edgeBackedOffX || edgeBackedOffZ) {
            player.stateVector.velocity = new Vec3(
                    Math.abs(vec3.x) <= FLT_EPSILON ? 0 : player.stateVector.velocity.x,
                    player.stateVector.velocity.y,
                    Math.abs(vec3.z) <= FLT_EPSILON ? 0 : player.stateVector.velocity.z
            );
            player.getMovementTrace().log("move: edge backoff velocity, vel=" + player.stateVector.velocity);
        }

        final MovementCollision.StandingBlock standing = MovementCollision.selectStandingBlock(moveResult.finalBox(), moveResult.records());
        final boolean stopsHorizontal = (collidedX || collidedZ) && !moveResult.nearMissingColumn(), stopsX = collidedX && stopsHorizontal, stopsZ = collidedZ && stopsHorizontal;
        final BounceGravityCorrection bounceCorrection;
        if (player.getSession().protocolVersion() >= Bedrock_v975.CODEC.getProtocolVersion()) {
            bounceCorrection = restituteMovementAfterCollisions(standing, stopsX, stopsZ, moveResult);
        } else {
            bounceCorrection = null;
            if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE)) {
                player.stateVector.velocity = new Vec3(stopsX ? 0 : player.stateVector.velocity.x, player.stateVector.velocity.y, stopsZ ? 0 : player.stateVector.velocity.z);
            }
            if (player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE)) {
                if (standing == null) { // mainly can happen with teleports
                    player.stateVector.velocity.y = 0.0F;
                } else {
                    standing.state().updateEntityMovementAfterFallOn(player, true);
                }
            }
        }
        player.fallDistance.move(vec32.y, player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));

        player.beforeCollision = vec3.clone();
        player.afterCollision = vec32.clone();
        player.edgeBackedOffX = edgeBackedOffX;
        player.edgeBackedOffZ = edgeBackedOffZ;

        player.getMovementTrace().log("move done: hColl=" + player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) + " (x=" + collidedX
                + " z=" + collidedZ + ") vColl=" + player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) + " onGround=" + player.entityContext.hasComponent(OnGroundFlagComponent.TYPE)
                + " bounceCorrection=" + bounceCorrection + " vel=" + player.stateVector.velocity);
        return bounceCorrection;
    }

    private BounceGravityCorrection restituteMovementAfterCollisions(final MovementCollision.StandingBlock standing, final boolean stopsX, final boolean stopsZ, final Collider.MoveResult moveResult) {
        final Vec3 requested = moveResult.requestedMovement(), actual = moveResult.clippedMovement();
        final Vec3 incoming = player.stateVector.velocity;
        final boolean collidedY = player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE), sneaking = player.actorDataFlag.has(EntityFlag.SNEAKING);
        // ComputeEntityRestitutionSystem::tick (1051240f4)
        float bounciness = player.attributes.get(Attribute.BOUNCINESS).getValue();
        if (Math.abs(bounciness) <= FLT_EPSILON || sneaking || moveResult.nearMissingColumn()) {
            bounciness = 0;
        }
        float restitutionY = collidedY && (incoming.y >= 0 || Math.abs(incoming.y) >= MIN_BOUNCE_SPEED) ? 0 - incoming.y * bounciness : 0;
        // ComputeBlockRestitutionSystem::tick (1050fe364)
        if (collidedY && incoming.y < 0.0F && Math.abs(incoming.y) >= MIN_BOUNCE_SPEED && !sneaking && standing != null) {
            final float blockBounciness = standing.state().getBlockBounciness();
            if (Math.abs(blockBounciness) > FLT_EPSILON) {
                restitutionY = blockBounciness == -1 && restitutionY > 0 ? 0 : Math.max(restitutionY, -(incoming.y * blockBounciness));
            }
        }
        final BounceGravityCorrection correction = BounceGravityCorrection.fromMove(restitutionY, requested.y, actual.y);
        player.stateVector.velocity = new Vec3(stopsX ? 0 - incoming.x * bounciness : incoming.x, collidedY ? restitutionY : incoming.y, stopsZ ? 0 - incoming.z * bounciness : incoming.z);
        player.getMovementTrace().log("restitution: incoming=" + incoming + " requested=" + requested + " actual=" + actual
                + " block=" + (standing == null ? "none" : standing.state().block() + " at " + standing.position())
                + " restitutionY=" + restitutionY + " correction=" + correction);
        return correction;
    }
}
