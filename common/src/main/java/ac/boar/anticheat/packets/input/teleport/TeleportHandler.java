package ac.boar.anticheat.packets.input.teleport;

import ac.boar.anticheat.ack.types.VelocityAck;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.PlayerData;
import ac.boar.anticheat.prediction.GeyserBoost;
import ac.boar.anticheat.prediction.LiquidPhysicsSystem;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.prediction.ScaffoldingActionSystem;
import ac.boar.anticheat.prediction.SpinAttackSystem;
import ac.boar.anticheat.prediction.SwimControlSystem;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.reach.PositionInterpolator;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.function.Predicate;

public class TeleportHandler {
    // About the lift of a jump, and the reach of a tick's walk
    private static final float EXEMPT_VELOCITY_MARGIN = 0.5F;
    // So that a box built from a claimed centre does not reach into a wall it touches
    private static final float GROUND_PROBE_INSET = 1.0E-4F;

    protected boolean processTeleport(final BoarPlayer player) {
        final TeleportUtil teleports = player.getTeleportUtil();
        final TeleportData data = teleports.takeAcceptedTeleport();
        if (data != null) {
            player.staticSeat = null;
            player.fallDistance.fallDistance = 0;
            teleports.markCorrected();
            player.getMovementTrace().log("teleport: accepted source=" + data.getSource()
                    + " target=" + data.getPosition() + " onGround=" + data.isOnGround());
        }

        final int steps = teleports.getInterpolationTicks();
        if (steps > 0) {
            // MovementInterpolatorSystemImpl::_tickSystem clears velocity before each interpolation step
            final Vec3 target = teleports.getInterpolationTarget();
            final Vec3 origin = player.nativePosition();
            final Vec3 next = PositionInterpolator.step(origin, target, steps);
            teleports.setPacketPosition(next);
            player.stateVector.velocity = Vec3.ZERO.clone();
            player.certainVelocity = null;
            teleports.tickInterpolation();
            player.getMovementTrace().log("teleport: interpolation remaining=" + teleports.getInterpolationTicks() + " origin=" + next);
        }
        // The client loses the tick of a teleport while it changes its dimension, on the loading screen and as long as it stands behind it (measured on 1.26.51). Else it keeps that tick until it has the chunk there: RemoveFromAllEntitiesInViewSystem 101675a80 takes HasTeleportedFlagComponent only from an actor with a movement tick.
        final boolean changeTakesTick = player.changesDimension && (player.inLoadingScreen || player.standingInputs > 0);
        final boolean skipTravel = (changeTakesTick || !player.insideUnloadedChunk) && teleports.takeSkipTravel();
        final boolean applyInput = skipTravel && teleports.takeApplyTeleportInput();
        if (skipTravel) {
            if (player.certainVelocity != null) {
                player.stateVector.velocity = player.certainVelocity.getVelocity().clone();
                player.certainVelocity = null;
            }
            if (!standsForLoadingScreen(player)) {
                if (applyInput && LiquidPhysicsSystem.pushAfterTeleport(player)) {
                    applyInputAfterTeleport(player);
                }
                GeyserBoost.push(player, player.aabbShape.boundingBox);
            }
            player.bestPossibility = Vector.NONE;
            player.lastTickFinalVelocity = player.stateVector.velocity.clone();
            teleports.updateLastKnownValid(player.nativePosition());
        }
        return skipTravel;
    }

    private static void applyInputAfterTeleport(final BoarPlayer player) {
        ScaffoldingActionSystem.tick(player);
        if (player.abilities.travelsFlying()) {
            return;
        }
        final boolean jumping = player.input.has(PlayerAuthInputData.JUMPING) || player.input.has(PlayerAuthInputData.AUTO_JUMPING_IN_WATER) || player.input.has(PlayerAuthInputData.ASCEND_BLOCK);
        if (jumping && (player.selectedFluid == Fluid.WATER || player.ascends() || player.climbs(player.stateVector.position))) {
            LiquidPhysicsSystem.senseEyes(player, player.selectedFluid == Fluid.WATER);
            player.stateVector.velocity = player.jump(player.stateVector.velocity);
            player.getMovementTrace().log("teleport: jump, vel=" + player.stateVector.velocity);
        } else {
            SwimControlSystem.tick(player);
        }
    }

    // The client has no movement tick on a loading screen (SkipMovementTickOnEntitiesWithComponentSystem 101670280), and names the same place and velocity in each input from the end of the screen to its first movement tick.
    protected static boolean standsForLoadingScreen(final BoarPlayer player) {
        if (player.inLoadingScreen) {
            return true;
        }
        if (player.standingInputs == 0) {
            return false;
        }
        final Vec3 velocity = player.certainVelocity != null ? player.certainVelocity.getVelocity() : player.stateVector.velocity;
        final VelocityAck early = player.getLatencyUtil().unansweredVelocity();
        final float limit = player.getPosAcceptanceLimit();
        final boolean stands = player.claim.position().distanceTo(player.stateVector.position) < limit
                && (player.claim.delta().distanceTo(velocity) < limit || early != null && player.claim.delta().distanceTo(early.motion()) < limit);
        if (!stands && player.getTeleportUtil().getPendingTeleports() > 0) {
            // The input can name the place or the velocity of a teleport that the client answers after it.
            return true;
        }
        player.standingInputs = stands ? player.standingInputs - 1 : 0;
        return player.standingInputs > 0;
    }

    // A run of inputs whose claimed velocity Boar bounds, from this velocity
    protected static void startRun(final BoarPlayer player, final Vec3 velocity) {
        player.boundVelocity = velocity.clone();
        player.boundInputs = 0;
    }

    protected void processImmobile(BoarPlayer player) {
        player.clearMovementForImmobileInput();
        boundAtRest(player, Vec3.ZERO);
    }

    // The client does not move in this input and keeps this velocity, so its claimed velocity can be at most this one, and a run of bounded inputs starts from it after this one.
    protected static void boundAtRest(final BoarPlayer player, final Vec3 velocity) {
        startRun(player, velocity);
        player.boundTick = player.tick;
        player.boundY = player.boundMinY = velocity.y;
        player.boundLength = velocity.horizontalLength();
    }

    // The client does not move the player in a column it lacks, and keeps its velocity for the tick after the column arrives: InitialTickFilterSystem::validChunkFilterTickEntity
    // (0x104a540bc) only removes the movement tick and copies the position into the previous one, so posDelta stays. A knockback the client took meanwhile is that velocity.
    protected void processUnloaded(BoarPlayer player) {
        this.processSkipped(player);
        // With mitigations off Boar takes the claimed position, as on every other input, so a claim that leaves the column is predicted from where it is.
        if (player.disableMitigations()) {
            player.setPos(player.claim.position().clone());
            player.nativeOriginY = player.claim.nativeOriginY();
        }
    }

    // An input without a movement tick in the client: the player stays where it is, and keeps its velocity.
    protected void processSkipped(BoarPlayer player) {
        if (player.certainVelocity != null) {
            player.stateVector.velocity = player.certainVelocity.getVelocity().clone();
            player.certainVelocity = null;
        }
        player.bestPossibility = Vector.NONE;
    }

    // An exempt input writes the claimed position into the player's state, and the claimed velocity, which Boar never checked, only within what the client can reach this tick.
    protected void processExempted(BoarPlayer player) {
        ScaffoldingActionSystem.tick(player);
        final Vec3 velocity = boundExemptVelocity(player, null);
        player.setPos(player.claim.position().clone());
        player.nativeOriginY = player.claim.nativeOriginY();
        // The client moved by itself, so its box no longer comes from a server position.
        // A frozen (NO_AI) client takes this path before the immobile one, but it does not move.
        if (!player.isImmobile()) {
            player.boxFromPosition = false;
            // The client's move used up the slowdown (BlockMovementSlowdownMultiplierSystemImpl::applySlowdownOnMove 1050cb89c).
            player.blockMovementSlowdownMultiplier.stuckSpeedMultiplier = Vec3.ZERO;
        }
        // The next input's travel reads the ground state after this move, and Boar does not know the move the client asked for: on the ground when the move neither started a jump nor rose more than a step, and a block is right under the box at the claimed height, at the claimed X and Z, or at the last input's as the client moves Y before X and Z. The last input's place counts only for a move within the input's bound, with the box there free of blocks.
        final Vec3 from = player.prevClaim.position(), to = player.claim.position();
        final boolean withinBound = (float) Math.hypot(to.x - from.x, to.z - from.z) <= player.boundLength;
        // A flight is on the ground only after a vertical collision: the client lifts a level one off the floor (FlyingPlayerStuckOnGroundWorkaroundSystem::tickAutoLiftoff 105b5a978).
        final boolean hovers = player.abilities.travelsFlying() && !player.claim.verticalCollision();
        final boolean onGround = !hovers && to.y - from.y <= PlayerData.STEP_HEIGHT + feetError(player, to.y) && !player.input.has(PlayerAuthInputData.START_JUMPING)
                && (groundUnder(player, to.x, to.y, to.z) || withinBound && freeOverGround(player, from.x, to.y, from.z) && groundUnder(player, from.x, to.y, from.z));
        player.entityContext.addOrRemoveComponent(OnGroundFlagComponent.TYPE, onGround);
        player.fallDistance.move(to.y - from.y, onGround);

        // Clear velocity out manually since we haven't handled em.
        player.certainVelocity = null;

        if (velocity.distanceTo(player.claim.delta()) > 0) {
            player.getMovementTrace().log("exempt: capped claimed velocity " + player.claim.delta() + " to " + velocity);
        }
        player.stateVector.velocity = velocity;

        player.bestPossibility = Vector.NONE;
    }

    // The claimed velocity within the bound of the input in its run: y between the bound's lowest and highest, and the horizontal length at most the bound's. Boar's own velocity for the input, if it has one, is within the bound. The run's next input starts from it.
    public static Vec3 boundExemptVelocity(final BoarPlayer player, final Vec3 own) {
        if (player.boundTick != player.tick) {
            player.boundTick = player.tick;
            player.boundInputs++;
            bound(player, own);
        }
        final Vec3 claimed = player.claim.delta();
        final float claimedLength = claimed.horizontalLength();
        final float scale = claimedLength > player.boundLength ? player.boundLength / claimedLength : 1;
        player.boundVelocity = new Vec3(claimed.x * scale, MathUtil.clamp(claimed.y, player.boundMinY, player.boundY), claimed.z * scale);
        return player.boundVelocity.clone();
    }

    // The first input of a run reaches 0.5 above and below the velocity the run starts from, Boar's or the server's, and its horizontal length plus 0.5, or plus a flight's push if that is more. A later input reaches the last input's bounded velocity after the gravity, drag and friction of the medium Boar sees the player in, the air's where it sees none, with the push of its own tick, so a lift, a fall or a speed is not held over the run. Each input also reaches the largest lift of its own tick.
    private static void bound(final BoarPlayer player, final Vec3 own) {
        final boolean first = player.boundInputs == 1;
        final Vec3 velocity = player.boundVelocity;
        final float length = velocity.horizontalLength();
        final Vec3 start = player.prevClaim.position(), end = player.claim.position();
        final Box startBox = player.dimensions.getBoxAt(start), endBox = player.dimensions.getBoxAt(end);
        // Boar's ground before the input, or a block right under the box there. The box from a claimed centre can miss an edge the player stands on.
        final boolean groundAtStart = player.boundStartOnGround || groundUnder(player, start.x, start.y, start.z);
        final boolean gliding = player.actorDataFlag.has(EntityFlag.GLIDING);
        final boolean water = touches(player, startBox, Fluid.WATER) || touches(player, endBox, Fluid.WATER);
        final boolean lava = touches(player, startBox, Fluid.LAVA) || touches(player, endBox, Fluid.LAVA);
        // Water, lava and a glide also pull a player without gravity down.
        final float airGravity = player.actorDataFlag.has(EntityFlag.HAS_GRAVITY) ? PlayerData.GRAVITY : 0, maxGravity = Math.max(airGravity, gliding ? PlayerData.GRAVITY : lava ? 0.02F : water ? 0.005F : 0);
        final boolean flying = player.abilities.travelsFlying();
        // The fly speed can be negative: the client then flies backward.
        final float flightPush = flying ? Math.abs(player.getFlyingSpeed()) : 0;
        float maxY, minY, maxLength;
        // The y above which a glide's lift costs it horizontal speed
        float liftFrom = Float.MAX_VALUE;
        // The highest lift of the tick that is not a glide's: a glide's lift costs it horizontal speed only above it. A landing on a block stops a glide's fall with its speed.
        float lift = player.claim.verticalCollision() && (groundUnder(player, end.x, end.y, end.z) || bounceUnder(player, end)) ? 0 : Float.NEGATIVE_INFINITY;
        if (first) {
            maxY = velocity.y + EXEMPT_VELOCITY_MARGIN;
            minY = velocity.y - EXEMPT_VELOCITY_MARGIN;
            maxLength = length + Math.max(EXEMPT_VELOCITY_MARGIN, flightPush);
        } else {
            // Water, lava, a glide and a flight with no key held have a drag of their own, so the bound keeps at least what the player keeps with modifiers of 1.
            final float drag = Math.max(player.getVerticalDrag(), 0.98F);
            maxY = (velocity.y - airGravity) * drag;
            minY = (velocity.y - maxGravity) * drag;
            // A flight can hover right over a block without being on the ground.
            final float blockFriction = groundAtStart && !flying ? player.compensatedWorld.getBlockState(start.down(0.1F).toVector3i(), 0).getFriction() : 1;
            float friction = Math.max(player.getHorizontalDrag(blockFriction, flying, null), blockFriction * 0.91F);
            // The push of the tick: in a flight the flight's, on the ground the walk at the speed attribute (with Speed and the sprint) on the block's friction, and a sprint jump's 0.2 for a jump that rose or met a ceiling, and in the air the sprint's 0.026.
            final boolean jumped = player.input.has(PlayerAuthInputData.START_JUMPING) && player.actorDataFlag.has(EntityFlag.SPRINTING) && (player.claim.nativeOriginY() > player.prevClaim.nativeOriginY() || ceilingOver(player, start.x, start.y, start.z));
            final float ratio = 0.54600006F / (blockFriction * 0.91F);
            final float push = flying ? flightPush : groundAtStart ? ratio * ratio * ratio * player.getSpeed() + (jumped ? 0.2F : 0) : 0.026F;
            if (water) {
                // A swim up adds 0.04 and a sneak takes 0.04, the swim control moves the velocity at most 0.085 of the way to 1 or -1, and the water keeps 0.8 of the velocity, or 0.9 of the horizontal in a sprint.
                maxY = Math.max(maxY, (velocity.y + Math.max(0.04F, 0.085F * Math.max(0, 1 - velocity.y))) * 0.8F);
                minY = Math.min(minY, (velocity.y - 0.04F - 0.085F * Math.max(0, 1 + velocity.y)) * 0.8F - 0.005F);
                friction = Math.max(friction, 0.9F);
            }
            if (lava) {
                // A swim up adds 0.04, and the lava keeps half the velocity.
                maxY = Math.max(maxY, (velocity.y + 0.04F) * 0.5F);
                minY = Math.min(minY, velocity.y * 0.5F - 0.02F);
            }
            if (gliding) {
                // The glide's gravity is g × (0.25 + 0.75 × sin²) at the pitch's sine, a fall turns at most a tenth of itself into lift and into horizontal speed, and a pitch up turns 0.04 × sin of the horizontal speed into 3.2 times that lift, before the drag of 0.98 and 0.99. So the lift reaches at most 0.128 × sin × speed − 0.675 × g × sin² at its best pitch, and costs at least 0.28 of itself in horizontal speed. It has no walk.
                final float gravity = player.getGlideGravity();
                final float level = velocity.y - 0.25F * gravity;
                final float noLift = level < 0 ? 0.9F * level : level;
                final float sin = Math.min(1, 0.128F * length / (1.35F * gravity));
                maxY = Math.max(maxY, (noLift + 0.128F * sin * length - 0.675F * gravity * sin * sin) * 0.98F);
                // The client's float order can land within 1e-5 of this
                minY -= 1.0E-5F;
                maxLength = (length + 0.1F * Math.max(0, gravity - velocity.y)) * 0.99F + 1.0E-5F;
                liftFrom = noLift * 0.98F;
            } else {
                maxLength = Math.max(EXEMPT_VELOCITY_MARGIN, (length + push) * friction);
            }
        }
        // A landing, a cobweb, powder snow or a ladder can stop a fall within the tick, so a velocity that does not rise is the client's.
        maxY = Math.max(maxY, 0);
        // A ceiling can stop a rise within the tick, so a velocity that does not fall is the client's.
        minY = Math.min(minY, 0);
        if (groundAtStart) {
            lift = Math.max(lift, player.getJumpPower());
        }
        // Boar accepts the sideways collision this claim or the last one reports
        final boolean collided = player.claim.horizontalCollision() || player.prevClaim.horizontalCollision();
        final boolean jumping = player.input.has(PlayerAuthInputData.JUMPING);
        final boolean climbable = player.climbs(start) || player.climbs(end);
        // MobMovementClimb::tickAutoClimbingMob (105b3bc3c) sets the velocity to 0.2 after the move for a wall climber, or on a climbable block or powder snow it can walk on at the feet, when the move collided sideways. MobJumpSystem::doMobJumpSystem (104af4e4c) sets it to 0.2 before the move for a wall climber, or on a climbable block or powder snow it can walk on at the feet, with the jump held.
        final boolean climber = climbable || player.actorDataFlag.has(EntityFlag.WALL_CLIMBING);
        if ((collided || jumping) && climber) {
            lift = Math.max(lift, 0.2F);
        }
        // MobJumpSystem::doMobJumpSystem (104af4e4c) sets the velocity to 0.15 in scaffolding, or in powder snow it can walk on, with the jump or the ascend held.
        final boolean ascends = jumping || player.input.has(PlayerAuthInputData.ASCEND_BLOCK);
        if (ascends && (player.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING) || player.actorDataFlag.has(EntityFlag.IN_ASCENDABLE_BLOCK) || anyIn(player, startBox, pos -> isScaffolding(player, pos)) || anyIn(player, endBox, pos -> isScaffolding(player, pos)))) {
            lift = Math.max(lift, 0.15F);
        }
        if ((water || lava) && collided) {
            // MobMovementClimbOutOfLiquid::climbOutOfLiquid (105b3cd8c) sets the velocity to 0.3 for a hop out of a liquid at a wall.
            lift = Math.max(lift, 0.3F);
        }
        if (player.abilities.abilities.contains(Ability.MAY_FLY) || player.abilities.isFlying()) {
            // VerticalFlySpeedControlSystem::doFlySpeedControlSystem (105ab9608) adds at most 0.2 times the vertical fly speed a tick up, and 0.37 times it down, before the flight's drag. With an air drag modifier of 1 the velocity settles at 0.3 times the vertical fly speed up and 0.56 times it down.
            final float flySpeed = player.abilities.getVerticalFlySpeed(), kept = player.getAirDrag(0.6F);
            lift = Math.max(lift, Math.max(0.3F * flySpeed, (velocity.y + 0.2F * flySpeed) * kept));
            minY = Math.min(minY, Math.min(-0.56F * flySpeed, (velocity.y - 0.37F * flySpeed) * kept));
        }
        maxY = Math.max(maxY, lift);
        if (SpinAttackSystem.starts(player)) {
            final float launch = SpinAttackSystem.strength(player) + 0.08F;
            maxY = Math.max(maxY, velocity.y + launch);
            minY = Math.min(minY, velocity.y - launch);
            maxLength = Math.max(maxLength, length + launch);
            liftFrom = Float.MAX_VALUE;
        }
        if (gliding && player.movementEffects.glideBoostTicks > 0) {
            // A firework moves the glide's velocity halfway to 1.5 along the look and adds 0.1 along it, before the drag, so it reaches at most half the velocity plus 0.85 each way.
            maxY = Math.max(maxY, 0.5F * maxY + 0.85F);
            minY = Math.min(minY, 0.5F * minY - 0.85F);
            maxLength = Math.max(maxLength, 0.5F * maxLength + 0.85F);
            liftFrom = Float.MAX_VALUE;
        }
        // A bounce off a floor turns back up the fall of the tick's move, at most all of it off a bouncing block and at most the player's bounciness times it off any floor. That fall is the velocity's, plus the pull and the firework of a glide, which come before the move, plus at most 0.5 on the run's first input.
        float fall = (first ? EXEMPT_VELOCITY_MARGIN : 0) - velocity.y + (gliding ? player.getGlideGravity() : 0);
        if (gliding && player.movementEffects.glideBoostTicks > 0) {
            fall = Math.max(fall, 0.5F * fall + 0.85F);
        }
        final float bounciness = player.attributes.get(Attribute.BOUNCINESS).getValue();
        // The client moves up or down before it moves sideways, so it can bounce off a block that it leaves in the same tick.
        final Vec3 beforeSideways = new Vec3(start.x, end.y, start.z);
        final boolean freeBeforeSideways = freeOverGround(player, start.x, end.y, start.z);
        if (bounceUnder(player, end) || freeBeforeSideways && bounceUnder(player, beforeSideways)) {
            lift = Math.max(lift, fall);
        }
        if (bounciness > 0 && (groundUnder(player, end.x, end.y, end.z) || freeBeforeSideways && groundUnder(player, start.x, end.y, start.z))) {
            lift = Math.max(lift, fall * bounciness);
        }
        final StatusEffect levitation = player.getEffect(Effect.LEVITATION);
        if (levitation != null) {
            // After the move, and before the drag of the air (a glide's drag comes before the move), the levitation keeps 0.8 of the velocity, also of a jump, a climb or a bounce, and adds 0.01 for each level.
            final float levitated = Math.max(gliding ? maxY : Math.max(velocity.y, maxY), lift) * 0.8F + (levitation.getAmplifier() + 1) * 0.01F;
            lift = Math.max(lift, water || lava || gliding || collided && climber ? levitated : levitated * player.getVerticalDrag());
        }
        maxY = Math.max(maxY, lift);
        GeyserBoost.startEffect(player, startBox);
        // The geyser pushes after every other lift, and only a velocity under its limit.
        final float pushed = Math.min(maxY, GeyserBoost.maxSpeed(player, endBox)) + GeyserBoost.PUSH;
        lift = Math.max(lift, pushed);
        maxY = Math.max(maxY, pushed);
        // The client moves down by its fall before the gravity and the drag, and a landing only stops it, so it falls at most its drop in the tick plus the gravity, within the float error of both feet heights.
        minY = Math.max(minY, -(Math.max(0, start.y - end.y) + maxGravity + feetError(player, start.y) + feetError(player, end.y)));
        if (bounciness > 0 && (ceilingOver(player, end.x, end.y, end.z) || ceilingOver(player, start.x, end.y, start.z))) {
            // A ceiling turns the player's bounciness times its rise into a fall, and the gravity then adds to that fall.
            minY = Math.min(minY, -Math.max(maxY, velocity.y) * bounciness - maxGravity);
        }
        // EntityInsideSystem::tickInsideBubbleColumnBlock (105154a44, 105154ab0) moves the velocity after the move and the drag once for each bubble column in the box, unless the player flies or is a spectator.
        final Box inside = endBox.contract(1.0E-3F);
        if (!flying && player.actorGameType.gameType != GameType.SPECTATOR && anyIn(player, inside, pos -> player.compensatedWorld.getBlockState(pos, 0).is(Blocks.BUBBLE_COLUMN))) {
            // The client rises by its velocity before the gravity and the drag, and a ceiling stops it with no velocity left, so the columns push a velocity of at most the rise, within the float error of both feet heights, or a lift of the tick.
            maxY = bubbles(player, inside, first ? maxY : Math.max(Math.min(maxY, Math.max(0, end.y - start.y) + feetError(player, start.y) + feetError(player, end.y)), lift));
            minY = bubbles(player, inside, minY);
            if (lift != Float.NEGATIVE_INFINITY) {
                lift = bubbles(player, inside, lift);
            }
        }
        if (own != null) {
            maxY = Math.max(maxY, own.y);
            minY = Math.min(minY, own.y);
        }
        liftFrom = Math.max(liftFrom, lift);
        if (liftFrom != Float.MAX_VALUE) {
            maxLength = Math.max(0, maxLength - 0.28F * Math.max(0, MathUtil.clamp(player.claim.delta().y, minY, maxY) - liftFrom));
        }
        if (own != null) {
            maxLength = Math.max(maxLength, own.horizontalLength());
        }
        player.boundY = maxY;
        player.boundMinY = minY;
        player.boundLength = maxLength;
    }

    // The float error of a feet height taken from the eye height
    private static float feetError(final BoarPlayer player, final float y) {
        return 4 * Math.ulp(y + player.judged().yOffset());
    }

    // A block right under the box with its feet here, within the float error of a feet height taken from the eye height.
    private static boolean groundUnder(final BoarPlayer player, final float x, final float y, final float z) {
        final Box box = player.dimensions.getBoxAt(x, y, z).contract(GROUND_PROBE_INSET, 0, GROUND_PROBE_INSET);
        return !player.compensatedWorld.noCollision(new Box(box.minX, y - feetError(player, y), box.minZ, box.maxX, y, box.maxZ));
    }

    // No block in the box with its feet here, above the float error of the feet height
    private static boolean freeOverGround(final BoarPlayer player, final float x, final float y, final float z) {
        final Box box = player.dimensions.getBoxAt(x, y, z).contract(GROUND_PROBE_INSET, 0, GROUND_PROBE_INSET);
        return player.compensatedWorld.noCollision(new Box(box.minX, y + feetError(player, y), box.minZ, box.maxX, box.maxY, box.maxZ));
    }

    private static boolean anyIn(final BoarPlayer player, final Box box, final Predicate<Vector3i> match) {
        for (int x = GenericMath.floor(box.minX); x <= GenericMath.floor(box.maxX); x++) {
            for (int y = GenericMath.floor(box.minY); y <= GenericMath.floor(box.maxY); y++) {
                for (int z = GenericMath.floor(box.minZ); z <= GenericMath.floor(box.maxZ); z++) {
                    if (match.test(Vector3i.from(x, y, z))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean touches(final BoarPlayer player, final Box box, final Fluid fluid) {
        return anyIn(player, box, pos -> player.compensatedWorld.getFluidState(pos).fluid() == fluid);
    }

    // A block right over the box with its feet here, within the float error of the feet height, and no block in the box
    private static boolean ceilingOver(final BoarPlayer player, final float x, final float y, final float z) {
        final Box box = player.dimensions.getBoxAt(x, y, z).contract(GROUND_PROBE_INSET, 0, GROUND_PROBE_INSET);
        final float error = feetError(player, y);
        return player.compensatedWorld.noCollision(new Box(box.minX, box.minY + error, box.minZ, box.maxX, box.maxY - error, box.maxZ))
                && !player.compensatedWorld.noCollision(new Box(box.minX, box.maxY, box.minZ, box.maxX, box.maxY + error, box.maxZ));
    }

    private static boolean isScaffolding(final BoarPlayer player, final Vector3i pos) {
        return player.compensatedWorld.getBlockState(pos, 0).is(Blocks.SCAFFOLDING);
    }

    // The y after each bubble column in the box: up by 0.1 to at most 1.8 under air, or by 0.06 to 0.7, and down by 0.03 to at least -0.9 under air, or -0.3
    private static float bubbles(final BoarPlayer player, final Box box, float y) {
        for (int x = GenericMath.floor(box.minX); x <= GenericMath.floor(box.maxX); x++) {
            for (int j = GenericMath.floor(box.minY); j <= GenericMath.floor(box.maxY); j++) {
                for (int z = GenericMath.floor(box.minZ); z <= GenericMath.floor(box.maxZ); z++) {
                    final BoarBlockState state = player.compensatedWorld.getBlockState(x, j, z, 0);
                    if (!state.is(Blocks.BUBBLE_COLUMN)) {
                        continue;
                    }
                    final boolean air = player.compensatedWorld.getBlockState(x, j + 1, z, 0).isAir();
                    y = state.get(Properties.DRAG) ? Math.max(air ? -0.9F : -0.3F, y - 0.03F) : Math.min(air ? 1.8F : 0.7F, y + (air ? 0.1F : 0.06F));
                }
            }
        }
        return y;
    }

    // A block that bounces (a slime block or a bed) under the corners of the box with its feet here
    private static boolean bounceUnder(final BoarPlayer player, final Vec3 feet) {
        final float half = player.dimensions.width() / 2;
        final int y = GenericMath.floor(feet.y - 0.1F);
        for (final float dx : new float[] {-half, half}) {
            for (final float dz : new float[] {-half, half}) {
                final float bounciness = player.compensatedWorld.getBlockState(GenericMath.floor(feet.x + dx), y, GenericMath.floor(feet.z + dz), 0).getBlockBounciness();
                if (Math.abs(bounciness) > Math.ulp(1.0F) && bounciness != -1.0F) {
                    return true;
                }
            }
        }
        return false;
    }
}
