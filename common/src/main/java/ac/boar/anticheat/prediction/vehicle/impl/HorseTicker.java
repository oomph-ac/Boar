package ac.boar.anticheat.prediction.vehicle.impl;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.collision.Collider;
import ac.boar.anticheat.collision.MovementCollision;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.HorseGround;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.prediction.ticker.base.EntityTicker;
import ac.boar.anticheat.prediction.ticker.impl.LivingTicker;
import ac.boar.anticheat.prediction.vehicle.FollowerEnvelope;
import ac.boar.anticheat.prediction.vehicle.FollowerHistory;
import ac.boar.anticheat.prediction.vehicle.HorseJumpBlocks;
import ac.boar.anticheat.prediction.vehicle.HorseJumpPhysics;
import ac.boar.anticheat.prediction.vehicle.PositionSet;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// A tamed, saddled horse that the client steers.
// Client step order: liquid push, DesiredMoveDirectionSystem, GroundTravelTypeSystemImpl (or WaterTravelSystem in water),
// DefaultMoveSystems::horizontalMovement, the move (with a block slowdown and the auto step), water drag or gravity and drag, friction,
// climb out of liquid, then the blocks the horse is inside.
// If we cannot tell how strong a charged jump was, we try each possible launch and keep the closest. The normal collision and offset checks still run.
// Not simulated: a horse whose minecraft:movement attribute is missing (see notSimulated).
// Only VehicleTicker.forVehicle builds this ticker, and only when clientSimulates is true. So for the whole tick(): the rider is the driver,
// the horse entity is cached (never null), and it is TAMED and SADDLED. VehiclePredictionRunner.run also sets needsVehicleRestart to false
// before tick() when the entity is cached. Nothing in tick() changes these.
public class HorseTicker extends VehicleTicker {

    private static final float STRAFE_SCALE = 0.5F;
    private static final float BACKWARD_SCALE = 0.25F;
    private static final float GROUND_DRAG = 0.54600006F;
    private static final float FRICTION_SCALE = 0.91F;
    private static final float AIR_SPEED_SCALE = 0.1F;
    private static final float MIN_INPUT_SQR = 1.0E-4F;
    private static final float GRAVITY = 0.08F;
    private static final float VERTICAL_DRAG = 0.98F;
    // VariableMaxAutoStepSystemImpl::tickEntity (0x105acee04), values from the Horse constructor (0x108afe95c):
    // a horse steered by its rider (WASD_CONTROLLED) steps up 1.0625. Without that, or on a jump-preventing block (honey, same probe as the jump), 0.5625.
    private static final float STEP_HEIGHT_CONTROLLED = 1.0625F;
    private static final float STEP_HEIGHT_BASE = 0.5625F;
    // GroundTravelTypeSystemImpl::_calcGroundFrictionV2 (0x1051d4d54): soul sand (block name test) without Soul Speed raises only the friction used for
    // acceleration. The friction that slows the horse after the move does not change. A horse has no boots, so it never has Soul Speed.
    private static final float SOUL_SAND_FRICTION_SCALE = 1.225F;
    // MobMovementDrag::tickApplyWaterDrag (0x105b65d64): horizontal 0.8 (0.9 with the SPRINTING flag), vertical 0.8, no epsilon.
    // Then gravity -0.02 (0x105b3fef8).
    private static final float WATER_DRAG = 0.8F;
    private static final float WATER_SPRINT_DRAG = 0.9F;
    private static final float WATER_GRAVITY = 0.02F;
    private static final float WATER_SPEED_DEFAULT = 0.02F;
    // ClimbOutOfLiquid (0x105b3cd8c). The rule is at its use in applySimulation.
    private static final float CLIMB_OUT_VELOCITY = 0.3F;
    private static final float CLIMB_OUT_LIFT = 0.6F;
    private static final float GROUND_PROBE = 1.0E-3F;

    // State for one tick() call. VehiclePredictionRunner.run builds a new ticker each tick and calls tick() once, so no field needs a reset.
    // The client drives the horse for the first time in this ride, or again after the saddle or the driver's seat was lost.
    private boolean firstTick;
    // The horse took a step towards a server move in this tick.
    private boolean serverStepApplied;
    // For a grounded horse with the NO_AI flag (see noAiMode): which client outcomes we try. NORMAL: travel only. IMMOBILE: the horse stays still.
    // INPUT_AND_IMMOBILE: travel with the rider input, or still. ALL_AND_IMMOBILE: travel with or without the input, or still.
    private enum NoAiMode { NORMAL, IMMOBILE, INPUT_AND_IMMOBILE, ALL_AND_IMMOBILE }
    private NoAiMode noAiMode = NoAiMode.NORMAL;
    private Immobile immobileTrial;
    private float travelYaw, travelPitch;
    private boolean invalidateJumpOnTravel;
    // The client's WasInWaterFlag for this tick: the box at the start of the tick touches water (EntityTicker.touchesWater). Water travel then runs.
    private boolean inWater;
    // HorseJumpBlocks.preventsJump at this tick's start box. Every trial starts from that box. null when a block is unknown.
    private Boolean jumpPrevented;

    public HorseTicker(BoarPlayer player, VehicleData vehicle) {
        super(player, vehicle);
    }

    @Override
    public void tick() {
        final EntityCache cache = this.player.compensatedWorld.getEntity(this.vehicle.vehicleRuntimeId);
        this.firstTick = this.vehicle.ticks == 0 || !this.vehicle.clientSimulatesRide;
        if (this.firstTick) {
            this.start(cache);
        }
        final Vec3 start = this.vehicle.body.position().clone();
        if (cache.getHorseGround().state() == HorseGround.State.UNKNOWN) {
            this.vehicle.invalidateHorseJump();
        }
        if (cache.getAttributes().get("minecraft:movement") == null) {
            VehicleTicker.stopHorseTravel(this.player, this.vehicle, "not simulated", cache);
            this.vehicle.slowdown = null;
            this.vehicle.invalidateHorseJump();
            this.notSimulated(cache);
        } else {
            travelTick(cache);
        }

        this.vehicle.boxAt(this.vehicle.body.position(), cache.getDimensions());
        publishActor(cache, start);
        // In each tick that the client drives an actor it forgets the server's moves of it, and it takes the actor's own place as the first one of them in its first tick without control (PredictedMovementSystem::_tickPredictedMovement 104bad8c4).
        cache.resetToLocalControl(cache.getFollowerHistory());
    }

    // In its first tick under the rider the horse starts at rest from the place where the client drew it last, and the rest of the server's move is dropped. It has the ground flag of the server's last move (measured on a real client), or is on the ground when Boar finds a floor, if Boar does not know that flag.
    private void start(final EntityCache cache) {
        final FollowerHistory history = cache.getFollowerHistory();
        final boolean drawn = history != null && history.tickedAt(this.player.tick);
        this.serverStepApplied = drawn && history.stepped();
        this.vehicle.body.start(drawn ? new Vec3(history.renderX(), history.renderY() - cache.getYOffset(), history.renderZ()) : cache.getServerPosition().clone(), Vec3.ZERO.clone());
        this.vehicle.actorRotation.yaw = drawn ? history.renderYaw() : cache.getYaw();
        this.vehicle.actorRotation.pitch = cache.getPitch();
        this.vehicle.firstControlRenderPose = new VehicleData.BoatRenderPose(this.vehicle.body.position().clone(), this.vehicle.actorRotation.yaw);
        final HorseGround.State ground = cache.getHorseGround().state();
        this.vehicle.setOnGround(ground == HorseGround.State.UNKNOWN ? this.isOnGround(cache) : ground == HorseGround.State.TRUE);
        this.vehicle.setMobJumping(false);
        this.vehicle.slowdown = null;
        this.vehicle.invalidateHorseJump();
        VehicleTicker.stopHorseTravel(this.player, this.vehicle, "first tick", null);
        this.vehicle.ticks = 0;
        this.player.getMovementTrace().log("horse: first tick, drawn=" + drawn + " start=" + this.vehicle.body.position() + " yaw=" + this.vehicle.actorRotation.yaw + " ground=" + ground);
    }

    // Boar does not know when the client got the server's moves, so it can have drawn the horse at another yaw and place.
    // Takes the claimed yaw, and moves the start so that the tick ends at the claim, each only if the client can have drawn it.
    private boolean startWhereTheClientDrewIt(final EntityCache cache, final Box box, final Vec3 velocity) {
        final FollowerHistory history = cache.getFollowerHistory();
        if (history == null || !history.tickedAt(this.player.tick) || !history.envelope().trusted()) {
            return false;
        }
        final FollowerEnvelope.YawRange yaws = history.envelope().renderYaw();
        final float claimedYaw = this.vehicle.vehicleRotation.getY();
        if (!yaws.full()) {
            final float low = HorseJumpPhysics.turn(yaws.lo(), this.player.actorRotation.yaw), width = MathUtil.wrapYaw(HorseJumpPhysics.turn(yaws.hi(), this.player.actorRotation.yaw) - low);
            final float turned = MathUtil.wrapYaw(claimedYaw - low);
            if (turned >= 0 && turned <= width) {
                this.travelYaw = claimedYaw;
            }
        }
        // The start is not known yet, so the place cannot tell whether the keys moved the horse. The claimed velocity can.
        final Vec3 delta = this.player.claim.delta();
        final Vec3 missed = this.player.claim.position().subtract(VehicleData.boxPosition(this.predictSimulation(cache, velocity, box, delta.x == 0 && delta.z == 0).collision().finalBox()));
        final Vec3 start = this.vehicle.body.position().add(missed);
        final float y = start.y + cache.getYOffset();
        if (!(missed.length() >= this.player.getPosAcceptanceLimit()) || !(history.envelope().renderSet().excess(start.x, y, start.z, PositionSet.slack(start.x, y, start.z)) <= 0)) {
            return false;
        }
        this.vehicle.body.setPosition(start);
        this.vehicle.firstControlRenderPose = new VehicleData.BoatRenderPose(start, this.vehicle.actorRotation.yaw);
        this.player.getMovementTrace().log("horse: the client drew it " + missed + " away, at " + start);
        return true;
    }

    private Box readBlocks(final EntityCache cache, final EntityTicker fluids) {
        final Box box = this.vehicle.boxAt(this.vehicle.body.position(), cache.getDimensions());
        this.jumpPrevented = HorseJumpBlocks.preventsJump(this.player, this.vehicle.body.position(), box);
        // Lava travel is not modeled: a horse in lava only gets the land path and the lava push.
        this.inWater = fluids.touchesWater(box);
        return box;
    }

    // LiquidPhysicsSystem::_liquidBlockFetch (0x104aa22d8) pushes the horse along flowing water or lava before the travel systems, like a player or a driven boat.
    // A step towards a server move comes after the push and stops the horse (measured on a real client).
    private Vec3 liquidPush(final EntityTicker fluids, final Box box) {
        return this.serverStepApplied ? Vec3.ZERO : fluids.fluidPushFor(box);
    }

    // One tick of horse travel. The class comment says how an unknown jump is handled.
    private void travelTick(final EntityCache cache) {
        if (!this.player.compensatedWorld.isLoadedAt(this.vehicle.body.nativePosition())) {
            VehicleTicker.stopHorseTravel(this.player, this.vehicle, "unloaded chunk", cache);
            this.vehicle.slowdown = null;
            this.player.getMovementTrace().log("horse: unloaded chunk, held still");
            this.vehicle.body.setVelocity(Vec3.ZERO.clone());
            if (this.vehicle.jumpPendingScale.scale > 0) {
                this.vehicle.invalidateHorseJump();
            }
            return;
        }
        consumeForcedMove(cache);
        // The rider turns and launches the horse only while the client steers it (DesiredMoveDirectionSystem::doPassengerTick 0x1051683fc).
        final boolean steered = this.player.claim.vehicle();
        this.travelYaw = steered ? HorseJumpPhysics.turn(this.vehicle.actorRotation.yaw, this.player.actorRotation.yaw) : this.vehicle.actorRotation.yaw;
        this.travelPitch = steered ? MathUtil.wrapYaw(this.player.actorRotation.pitch * 0.5F) : this.vehicle.actorRotation.pitch;
        final EntityTicker fluids = new EntityTicker(this.player);
        Box box = this.readBlocks(cache, fluids);
        Vec3 push = this.liquidPush(fluids, box);
        if (this.firstTick && steered && this.startWhereTheClientDrewIt(cache, box, this.vehicle.body.velocity().add(push))) {
            box = this.readBlocks(cache, fluids);
            push = this.liquidPush(fluids, box);
        }
        if (push.lengthSquared() > 0) {
            this.vehicle.body.setVelocity(this.vehicle.body.velocity().add(push));
            this.player.getMovementTrace().log("horse: liquid push " + push);
        }
        final boolean inputKnown = this.player.horseJumpInput.known();
        final boolean unknownJump = !this.vehicle.horseJumpKnown || !inputKnown;
        final boolean release = this.vehicle.prevJumping && !this.vehicle.jumping;
        if (release && !inputKnown) {
            this.vehicle.invalidateHorseStand();
        }
        this.noAiMode = noAiMode(cache);
        if (this.noAiMode != NoAiMode.NORMAL) {
            this.immobileTrial = new Immobile();
        }
        final boolean controls = steered && !this.vehicle.pendingLeave && this.vehicle.matchesMountedEntity(cache) && cache.isControlledBy(this.player.uniqueEntityId)
                && HorseJumpPhysics.hasControlFlag(cache) && cache.hasFlag(EntityFlag.CAN_POWER_JUMP)
                && cache.getAttributes().containsKey("minecraft:horse.jump_strength");
        final boolean unknownRelease = unknownJump && release && this.vehicle.isOnGround() && !cache.hasFlag(EntityFlag.HAS_DASH_COOLDOWN);
        final boolean knownLaunch = !unknownJump && this.vehicle.jumpPendingScale.scale > 0 && cache.getHorseGround().state() == HorseGround.State.TRUE
                && !this.vehicle.isMobJumping();
        if (controls && (unknownRelease || knownLaunch && this.noAiMode != NoAiMode.IMMOBILE)) {
            final float factor = HorseJumpBlocks.factor(this.jumpPrevented);
            final float strength = cache.getAttribute("minecraft:horse.jump_strength", Float.NaN);
            final var effect = cache.getHorseJumpEffect();
            final boolean effectKnown = effect.known();
            final float boost = effectKnown ? effect.boost() : effect.uncertainActiveBoost();
            final boolean uncertainMaterial = Float.isNaN(factor);
            // factor is 1.0, 0.6 or NaN (unknown block, uncertainMaterial), so it needs no finite test (HorseJumpBlocks.factor).
            if (Float.isFinite(strength) && Float.isFinite(boost) && Float.isFinite(cache.getAttribute("minecraft:movement", Float.NaN))) {
                if (knownLaunch && effectKnown) {
                    final float pending = this.vehicle.jumpPendingScale.scale;
                    final float launchFactor = uncertainMaterial ? 1.0F : factor;
                    final Vec3 launch = HorseJumpPhysics.launch(this.vehicle.body.velocity(), strength, pending, boost, launchFactor, this.travelYaw,
                            this.vehicle.motion.getY());
                    // The client's ResetMoveDirection runs before ApplyJump uses up the pending jump power, so it still sees the power above 0.
                    // So the probe keeps the rider input, the same as predictTravelWithoutLaunch while jump power is pending.
                    Simulation probe = predictSimulation(cache, launch, box);
                    if (uncertainMaterial) {
                        final Vec3 reducedLaunch = HorseJumpPhysics.launch(this.vehicle.body.velocity(), strength, pending, boost, 0.6F, this.travelYaw,
                                this.vehicle.motion.getY());
                        final Simulation reducedProbe = predictSimulation(cache, reducedLaunch, box);
                        // On an exact tie the normal factor wins. Both probes start from the same state.
                        if (distanceSquared(reducedProbe) < distanceSquared(probe)) {
                            probe = reducedProbe;
                        }
                    }
                    final boolean immobileCloser = this.immobileTrial != null && distanceSquared(this.immobileTrial) < distanceSquared(probe);
                    final Outcome winner = immobileCloser ? this.immobileTrial : probe;
                    // No velocity write here: applySimulation sets it from the probe's move, which starts from the launch.
                    if (winner == probe) {
                        this.vehicle.jumpPendingScale.scale = 0;
                        this.vehicle.setMobJumping(true);
                    }
                    commitOutcome(cache, winner);
                } else {
                    selectJump(cache, box, strength, factor, uncertainMaterial, boost, !effectKnown, inputKnown);
                }
                return;
            }
            this.invalidateJumpOnTravel = true;
            this.player.getMovementTrace().log("horse: jump strength, jump boost or speed is not finite, simulated without launch");
        }
        simulate(cache, box);
    }

    private void consumeForcedMove(final EntityCache cache) {
        final var move = this.vehicle.horseForcedMove;
        if (move == null) {
            return;
        }
        // clientSimulates is true for the whole tick (see the class comment).
        if (!this.vehicle.matchesForcedHorseEntity(cache) || this.vehicle.horseForcedCompletionSeen
                || !cache.hasFirstPlayerPassenger(this.player.uniqueEntityId)) {
            VehicleTicker.dropHorseForcedMove(this.player, this.vehicle, "ride or control changed");
            return;
        }
        this.vehicle.horseForcedMove = null;
        // Same math order as PositionInterpolator: reciprocal, multiply, add. This moves one third of the way to the target.
        // Local prediction clears the other two steps.
        final float reciprocal = 1.0F / 3;
        final Vec3 start = this.vehicle.body.position(), target = move.position();
        this.vehicle.body.setPosition(new Vec3(start.x + (target.x - start.x) * reciprocal, start.y + (target.y - start.y) * reciprocal,
                start.z + (target.z - start.z) * reciprocal));
        this.vehicle.body.setVelocity(Vec3.ZERO.clone());
        this.vehicle.actorRotation.yaw = MathUtil.wrapYaw(this.vehicle.actorRotation.yaw + MathUtil.wrapYaw(move.yaw() - this.vehicle.actorRotation.yaw) * reciprocal);
        this.vehicle.setOnGround(move.onGround());
        this.vehicle.horseGroundFromTravel = false;
        this.serverStepApplied = true;
        this.player.getMovementTrace().log("horse forced move: consumed target=" + target + " position=" + this.vehicle.body.position()
                + " yaw=" + this.vehicle.actorRotation.yaw + " onGround=" + this.vehicle.isOnGround());
    }

    private void selectJump(final EntityCache cache, final Box box, final float strength, final float factor, final boolean uncertainMaterial,
                            final float activeBoost, final boolean uncertainBoost, final boolean inputKnown) {
        final Vec3 initialVelocity = this.vehicle.body.velocity();
        // Always pick a real prediction. This includes the case where a finite end point gives a score too big for a float.
        Outcome winner = predictWithoutLaunch(cache, initialVelocity, box);
        float bestDistanceSquared = distanceSquared(winner);
        int bestRequest = -1;
        float bestScale = 0;
        float bestBoost = 0;
        float bestFactor = 0;
        final int charges = inputKnown ? (this.vehicle.jumpPendingScale.scale > 0 ? 1 : 0) : 91;
        final int boosts = uncertainBoost && activeBoost != 0 ? 2 : 1;
        final int factors = uncertainMaterial ? 2 : 1;
        for (int index = 0; index < charges * boosts * factors; index++) {
            final int request = index / (boosts * factors);
            final float scale = inputKnown ? this.vehicle.jumpPendingScale.scale : HorseJumpPhysics.scale(request);
            final float boost = index / factors % boosts == 0 ? activeBoost : 0;
            final float candidateFactor = uncertainMaterial ? (index % factors == 0 ? 1.0F : 0.6F) : factor;
            final Vec3 velocity = HorseJumpPhysics.launch(initialVelocity, strength, scale, boost, candidateFactor, this.travelYaw, this.vehicle.motion.getY());
            final Simulation candidate = predictSimulation(cache, velocity, box);
            final float distanceSquared = distanceSquared(candidate);
            final boolean wins = distanceSquared < bestDistanceSquared || Float.isFinite(distanceSquared) && distanceSquared == bestDistanceSquared
                    && (bestRequest < 0 || request < bestRequest
                    || request == bestRequest && (boost < bestBoost || boost == bestBoost && candidateFactor > bestFactor));
            if (wins) {
                winner = candidate;
                bestDistanceSquared = distanceSquared;
                bestRequest = request;
                bestScale = scale;
                bestBoost = boost;
                bestFactor = candidateFactor;
            }
        }
        if (!(winner instanceof Immobile)) {
            this.vehicle.horseJumpKnown = true;
        }
        if (bestRequest >= 0) {
            this.vehicle.jumpPendingScale.scale = 0;
            this.vehicle.setMobJumping(true);
        }
        // If no launch was chosen, the pending jump power and MobIsJumping stay set until the normal landing code clears them.
        commitOutcome(cache, winner);
        this.player.getMovementTrace().log("horse jump search: selected request=" + bestRequest + " jumpScale=" + bestScale + " inputKnown=" + inputKnown
                + " boost=" + bestBoost + " distanceSquared=" + bestDistanceSquared + " horseKnownAfterCommit=" + this.vehicle.horseJumpKnown
                + (uncertainMaterial ? " factor=" + bestFactor : ""));
    }

    // Without the horse's speed (minecraft:movement), we cannot simulate it. We hold it still and the offset check corrects the client.
    // The yaw, pitch and ground state are copied so the next simulated tick starts right.
    // In-game testing never hit this: the speed always came before the mount. Not checked: Geyser or other servers.
    private void notSimulated(final EntityCache cache) {
        this.player.getMovementTrace().log("horse: not simulated, no minecraft:movement, held still");
        this.vehicle.body.setVelocity(Vec3.ZERO.clone());
        if (this.player.claim.vehicle()) {
            this.vehicle.actorRotation.yaw = this.vehicle.vehicleRotation.getY();
            this.vehicle.actorRotation.pitch = this.vehicle.vehicleRotation.getX();
        }
        this.vehicle.setOnGround(this.isOnGround(cache));
    }

    private void simulate(final EntityCache cache, final Box box) {
        commitOutcome(cache, predictWithoutLaunch(cache, this.vehicle.body.velocity(), box));
    }

    private NoAiMode noAiMode(final EntityCache cache) {
        final boolean provenGround = this.vehicle.isOnGround()
                && (this.vehicle.horseGroundFromTravel || cache.getHorseGround().state() == HorseGround.State.TRUE);
        if (!cache.hasFlag(EntityFlag.NO_AI) || !provenGround) {
            return NoAiMode.NORMAL;
        }
        final var history = cache.getHorseImmobility();
        if (!history.slidingPossible() && !history.mobJumpingPossible()) {
            return NoAiMode.IMMOBILE;
        }
        if (Boolean.TRUE.equals(this.vehicle.horseStandSliding)) {
            return NoAiMode.NORMAL;
        }
        return history.mobJumpingPossible() ? NoAiMode.ALL_AND_IMMOBILE : NoAiMode.INPUT_AND_IMMOBILE;
    }

    private float distanceSquared(final Outcome prediction) {
        if (prediction instanceof Immobile) {
            return this.distanceSquared(this.vehicle.body.position());
        }
        return distanceSquared(((Simulation) prediction).collision().finalBox());
    }

    private float distanceSquared(final Box box) {
        return this.distanceSquared(VehicleData.boxPosition(box));
    }

    // Squared distance from the client's claimed position, or from the horse's start when the input does not describe the horse, so the trial that moves it least wins.
    private float distanceSquared(final Vec3 position) {
        return position.squaredDistanceTo(this.player.claim.vehicle() ? this.player.claim.position() : this.vehicle.body.position());
    }

    private Outcome predictWithoutLaunch(final EntityCache cache, final Vec3 velocity, final Box box) {
        if (this.noAiMode == NoAiMode.IMMOBILE) {
            return this.immobileTrial;
        }
        final Simulation travel = this.noAiMode == NoAiMode.INPUT_AND_IMMOBILE
                ? predictSimulation(cache, velocity, box)
                : predictTravelWithoutLaunch(cache, velocity, box);
        if (this.noAiMode == NoAiMode.NORMAL) {
            return travel;
        }
        return distanceSquared(this.immobileTrial) <= distanceSquared(travel) ? this.immobileTrial : travel;
    }

    private Simulation predictTravelWithoutLaunch(final EntityCache cache, final Vec3 velocity, final Box box) {
        final boolean jumpKnown = this.vehicle.horseJumpKnown && !this.invalidateJumpOnTravel;
        if (!this.vehicle.isOnGround() || !cache.hasFlag(EntityFlag.WASD_CONTROLLED)
                || Boolean.FALSE.equals(this.vehicle.horseStanding) || Boolean.TRUE.equals(this.vehicle.horseStandSliding)
                || jumpKnown && this.vehicle.jumpPendingScale.scale != 0) {
            return predictSimulation(cache, velocity, box);
        }
        if (jumpKnown && Boolean.TRUE.equals(this.vehicle.horseStanding) && Boolean.FALSE.equals(this.vehicle.horseStandSliding)) {
            return predictSimulation(cache, velocity, box, true);
        }
        // If the local state is unknown or jump power is pending, both client outcomes are possible: input used, or input zeroed.
        // Try both from the same start state.
        final Simulation input = predictSimulation(cache, velocity, box);
        final Simulation zero = predictSimulation(cache, velocity, box, true);
        final float inputDistanceSquared = distanceSquared(input);
        final float zeroDistanceSquared = distanceSquared(zero);
        return zeroDistanceSquared < inputDistanceSquared ? zero : input;
    }

    // Only computes. Changes no state. All trials start from the same state, so none may save ground, motion or contact history.
    private Simulation predictSimulation(final EntityCache cache, final Vec3 initialVelocity, final Box box) {
        return predictSimulation(cache, initialVelocity, box, false);
    }

    private Simulation predictSimulation(final EntityCache cache, final Vec3 initialVelocity, final Box box, final boolean zeroInput) {
        return predictSimulation(cache, initialVelocity, box, zeroInput, this.vehicle.isOnGround());
    }

    // The horse turns to travelYaw this tick (set in travelTick before any trial).
    private Simulation predictSimulation(final EntityCache cache, final Vec3 initialVelocity, final Box box, final boolean zeroInput, final boolean onGround) {
        final float speed = cache.getAttribute("minecraft:movement", 0);

        // In the tick of its link the rider still counts as on foot.
        final float input = this.vehicle.seatedAtLink ? LivingTicker.WALKING_INPUT : 1;
        float x = zeroInput ? 0 : this.vehicle.motion.getX() * STRAFE_SCALE * input;
        float z = zeroInput ? 0 : (this.vehicle.motion.getY() <= 0 ? this.vehicle.motion.getY() * BACKWARD_SCALE : this.vehicle.motion.getY()) * input;

        // GroundTravelTypeSystemImpl: the block under the horse at the start of the tick.
        final BoarBlockState below = onGround ? this.player.compensatedWorld.getBlockState(this.vehicle.body.position().down(0.1F).toVector3i(), 0) : null;
        final float blockFriction = below != null ? below.getFriction() : 1.0F;
        // The friction that slows the horse after the move. Water: see WATER_DRAG. A horse has no boots, so no Depth Strider.
        // Off the ground, blockFriction is 1.0, so the land friction is FRICTION_SCALE.
        final float friction = this.inWater ? (cache.hasFlag(EntityFlag.SPRINTING) ? WATER_SPRINT_DRAG : WATER_DRAG) : blockFriction * FRICTION_SCALE;
        final float acceleration;
        if (this.inWater) {
            // WaterTravelSystem (0x105abc918) uses the underwater speed attribute. Mob::_initialize (0x1090ffafc) registers it for every mob at 0.02.
            // Geyser does not send it, and in-game testing never saw it sent, so a horse has 0.02 (WATER_SPEED_DEFAULT). A sent attribute wins.
            // In-game testing in still water (W held) showed the speed from rest grows as v = 0.8 * (v + 0.02) per tick.
            acceleration = cache.getAttribute("minecraft:underwater_movement", WATER_SPEED_DEFAULT);
        } else if (onGround) {
            // Soul sand: see SOUL_SAND_FRICTION_SCALE. A friction of zero uses the default drag instead, the same as the player.
            final float accelerationFriction = (below.is(Blocks.SOUL_SAND) ? blockFriction * SOUL_SAND_FRICTION_SCALE : blockFriction) * FRICTION_SCALE;
            final float ratio = GROUND_DRAG / (accelerationFriction == 0 ? GROUND_DRAG : accelerationFriction);
            acceleration = speed * (ratio * (ratio * ratio));
        } else {
            // Measured: the keys do not move a horse in the air in its first tick.
            acceleration = this.firstTick ? 0 : speed * AIR_SPEED_SCALE;
        }

        // DefaultMoveSystems::horizontalMovement
        float vx = initialVelocity.x, vy = initialVelocity.y, vz = initialVelocity.z;
        final float inputLengthSquared = x * x + z * z;
        if (inputLengthSquared >= MIN_INPUT_SQR) {
            final float scale = acceleration / Math.max(1.0F, (float) Math.sqrt(inputLengthSquared));
            x *= scale;
            z *= scale;
            final float angle = this.travelYaw * MathUtil.DEGREE_TO_RAD;
            final float sin = (float) Math.sin(angle), cos = (float) Math.cos(angle);
            vx += cos * x - sin * z;
            vz += cos * z + sin * x;
        }

        // BlockMovementSlowdownMultiplierSystem::applySlowdownOnMove (0x1050a710c): a slowdown from a block the horse was inside after its last move
        // scales this move per axis. The velocity is zero after the move (applySimulation). The trials only read it; applySimulation clears it.
        final Vec3 slowdown = this.vehicle.slowdown;
        Vec3 movement = new Vec3(vx, vy, vz);
        if (slowdown != null) {
            movement = movement.multiply(slowdown);
        }

        // Move and collide. An unknown block under the horse leaves the step height open: try both and keep the closer end box.
        final Boolean stepJumpPrevented = onGround ? this.jumpPrevented : Boolean.FALSE;
        final float[] stepHeights = !cache.hasFlag(EntityFlag.WASD_CONTROLLED) || Boolean.TRUE.equals(stepJumpPrevented) ? new float[] {STEP_HEIGHT_BASE}
                : stepJumpPrevented == null ? new float[] {STEP_HEIGHT_CONTROLLED, STEP_HEIGHT_BASE} : new float[] {STEP_HEIGHT_CONTROLLED};
        // Developer debug only: the jump search can run this hundreds of times in one tick.
        if (stepHeights.length > 1 && Boar.getInstance().getPlatform().developerDebug()) {
            this.player.getMovementTrace().log("horse: unknown block under the horse, trying both step heights (client-fitted pick)");
        }
        Collider.MoveResult result = null;
        float stepHeight = stepHeights[0];
        boolean collisionKnown;
        boolean clamped = movement.lengthSquared() > MovementCollision.MAX_MOVE_LENGTH_SQUARED;
        try (var reads = this.player.compensatedWorld.trackBlockReads()) {
            float distanceSquared = Float.POSITIVE_INFINITY;
            for (final float candidateStep : stepHeights) {
                final Collider.MoveResult candidateResult = Collider.collideBox(this.player, box, movement, candidateStep, onGround);
                final float candidateDistanceSquared = distanceSquared(candidateResult.finalBox());
                if (result == null || candidateDistanceSquared < distanceSquared) {
                    distanceSquared = candidateDistanceSquared;
                    result = candidateResult;
                    stepHeight = candidateStep;
                }
            }
            collisionKnown = reads.known() && !clamped;
        }
        return new Simulation(movement, result, friction, speed, acceleration, collisionKnown, zeroInput, onGround, stepHeight, slowdown != null);
    }

    // collisionKnown: every block read of the move was known, and the move was not clamped (longer than 16, MovementCollision.clampMovement).
    private sealed interface Outcome permits Simulation, Immobile {
        boolean collisionKnown();
    }

    private record Immobile() implements Outcome {
        public boolean collisionKnown() {
            return true;
        }
    }

    // stepHeight: the auto step used. slowed: a block slowdown scaled this move, so the velocity after the move is zero.
    private record Simulation(Vec3 movement, Collider.MoveResult collision, float friction, float speed, float acceleration, boolean collisionKnown,
                              boolean zeroInput, boolean onGround, float stepHeight, boolean slowed) implements Outcome {}

    private void commitOutcome(final EntityCache cache, final Outcome outcome) {
        if (outcome instanceof Immobile) {
            this.vehicle.body.setVelocity(Vec3.ZERO.clone());
            this.vehicle.horseGroundFromTravel = true;
            endStandSliding();
            this.player.getMovementTrace().log("horse noai: immobile=true slidingPossible=" + cache.getHorseImmobility().slidingPossible()
                    + " mobJumpingPossible=" + cache.getHorseImmobility().mobJumpingPossible());
            return;
        }
        if (this.invalidateJumpOnTravel) {
            this.vehicle.invalidateHorseJump();
        }
        applySimulation(cache, (Simulation) outcome);
    }

    // Only when the horse is not standing (horseStanding is FALSE).
    // The actor's sliding flag is cleared later, once the input is accepted (VehicleData.finishSlidingClear).
    private void endStandSliding() {
        if (Boolean.FALSE.equals(this.vehicle.horseStanding)) {
            this.vehicle.horseStandSliding = false;
            this.vehicle.pendingSlidingClear = true;
        }
    }

    private void applySimulation(final EntityCache cache, final Simulation simulation) {
        this.vehicle.actorRotation.yaw = this.travelYaw;
        this.vehicle.actorRotation.pitch = this.travelPitch;
        this.vehicle.horseGroundFromTravel = true;
        final Vec3 movement = simulation.movement();
        final Collider.MoveResult result = simulation.collision();
        final float friction = simulation.friction();
        float vx = movement.x, vy = movement.y, vz = movement.z;
        final Vec3 moved = result.clippedMovement();
        final float startY = this.vehicle.body.position().y;

        final Vec3 stopped = VehicleTicker.stopOnCollision(movement, result, vx, vy, vz);
        vx = stopped.x;
        vy = stopped.y;
        vz = stopped.z;
        if (simulation.slowed()) {
            // applySlowdownOnMove: the move was scaled, the velocity is zero and the slowdown is used up.
            vx = vy = vz = 0;
            this.player.getMovementTrace().log("horse: block slowdown " + this.vehicle.slowdown + " applied, velocity zeroed");
            this.vehicle.slowdown = null;
        }
        final boolean wasOnGround = simulation.onGround();
        final float differenceY = Math.abs(moved.y - movement.y);
        this.vehicle.setOnGround(moved.y != movement.y && movement.y < 0 || wasOnGround && differenceY <= GenericMath.FLT_EPSILON && movement.y == 0);
        if (!wasOnGround && this.vehicle.isOnGround()) {
            this.vehicle.horseStanding = false;
            this.vehicle.horseStandCounter = 0;
        }
        final boolean landed = cache.getHorseGround().travel(result.requestedMovement().y, moved.y, simulation.collisionKnown());
        endStandSliding();
        // driver, TAMED and SADDLED hold for the whole tick (see the class comment).
        if (landed && this.vehicle.matchesMountedEntity(cache) && cache.hasFirstPlayerPassenger(this.player.uniqueEntityId)) {
            this.vehicle.horseLanded();
        }

        // Travel system order after the move (registerActorTravelSystems 0x1015ef09c): water drag, gravity, normal drag, friction, climb out of liquid.
        // In water: see WATER_DRAG. On land: gravity first, then vertical drag; horizontal friction with the epsilon (tickNormalFriction 0x105b713bc).
        if (this.inWater) {
            vx *= friction;
            vy *= WATER_DRAG;
            vz *= friction;
            vy -= WATER_GRAVITY;
        } else {
            vy = (vy - GRAVITY) * VERTICAL_DRAG;
            vx = Math.abs(vx) <= GenericMath.FLT_EPSILON ? 0 : vx * friction;
            vz = Math.abs(vz) <= GenericMath.FLT_EPSILON ? 0 : vz * friction;
        }
        this.vehicle.setBox(result.finalBox());
        if (this.inWater && (moved.x != movement.x || moved.z != movement.z)) {
            // ClimbOutOfLiquid (0x105b3cd8c): after drag and gravity, a horizontal collision in water sets vy = 0.3 (CLIMB_OUT_VELOCITY) if the horse can hop out into the box moved by (vx, start y - end y + 0.6 + vy, vz). Lava is not modeled.
            final float lift = (startY - VehicleData.boxPosition(this.vehicle.box()).y) + CLIMB_OUT_LIFT + vy;
            final Box climb = this.vehicle.box().offset(vx, lift, vz);
            if (this.player.canHopOutInto(climb)) {
                vy = CLIMB_OUT_VELOCITY;
                this.player.getMovementTrace().log("horse: climb out of liquid, y velocity set to " + CLIMB_OUT_VELOCITY);
            }
        }
        final Vec3 inside = this.insideBlocks(vx, vy, vz);
        vx = inside.x;
        vy = inside.y;
        vz = inside.z;

        this.vehicle.body.setVelocity(new Vec3(vx, vy, vz));
        this.vehicle.body.setPosition(VehicleData.boxPosition(this.vehicle.box()));

        this.player.getMovementTrace().log("horse: speed=" + simulation.speed() + " acceleration=" + simulation.acceleration() + " friction=" + friction
                + " inWater=" + this.inWater + " stepHeight=" + simulation.stepHeight() + " yaw=" + this.vehicle.actorRotation.yaw
                + " clientYaw=" + this.vehicle.vehicleRotation.getY() + " pitch=" + this.vehicle.actorRotation.pitch + " movement=" + movement + " moved=" + moved);
        this.player.getMovementTrace().log("horse stand: standing=" + this.vehicle.horseStanding + " sliding=" + this.vehicle.horseStandSliding
                + " zeroInput=" + simulation.zeroInput());
    }

    /**
     * The blocks the horse is inside after its move. Client: EntityInsideSystemImpl, callback 0x10514b458. The callback has no actor type filter,
     * so it runs for a horse too. A horse has no box grow (only boats, minecarts and projectiles set one), so the range is floor(min + 0.001) to
     * floor(max - 0.001) of the box after the move.
     * - Honey (tickInsideHoneyBlock 0x10514b7fc), not while the horse is in water: per honey block, x and z velocity times 0.4, y velocity at least -0.12.
     * - Cobweb (0.25, 0.05, 0.25), powder snow (0.9, 1.5, 0.9) and sweet berry bush (0.8, 0.75, 0.8, InsideSlowingSweetBerryBush 0x104a96ae0) set the
     *   slowdown for the next move (vehicle.slowdown). A second block keeps the smaller value per axis.
     *   In-game testing showed a horse in a cobweb moves the fresh ground acceleration times 0.25 each tick, with the velocity zeroed each move.
     * - Bubble column: we use the player rule (AbstractBoarBlockState.entityInside). The client's bubble column code was not read for a horse.
     * We run this after friction and gravity, the same order as the player. Not checked: that the client uses this order for a horse.
     * Not done: the Weaving effect on the horse, lily pads (boats only), the sweet berry gate.
     */
    private Vec3 insideBlocks(float vx, float vy, float vz) {
        final Box box = this.vehicle.box();
        final int minX = GenericMath.floor(box.minX + 0.001F), minY = GenericMath.floor(box.minY + 0.001F), minZ = GenericMath.floor(box.minZ + 0.001F);
        final int maxX = GenericMath.floor(box.maxX - 0.001F), maxY = GenericMath.floor(box.maxY - 0.001F), maxZ = GenericMath.floor(box.maxZ - 0.001F);
        int honey = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    final BoarBlockState block = this.player.compensatedWorld.getBlockState(x, y, z, 0);
                    switch (block.insideBlock()) {
                        case HONEY -> honey++;
                        case WEB -> VehicleTicker.slowDownInCobweb(this.vehicle);
                        case POWDER_SNOW -> VehicleTicker.slowDownInPowderSnow(this.vehicle);
                        case SWEET_BERRY_BUSH -> VehicleTicker.slowDown(this.vehicle, 0.8F, 0.75F, 0.8F);
                        case BUBBLE_COLUMN -> {
                            final boolean drag = block.get(Properties.DRAG);
                            final boolean top = this.player.compensatedWorld.getBlockState(x, y + 1, z, 0).isAir();
                            final float before = vy;
                            if (top) {
                                vy = drag ? Math.max(-0.9F, vy - 0.03F) : Math.min(1.8F, vy + 0.1F);
                            } else {
                                vy = drag ? Math.max(-0.3F, vy - 0.03F) : Math.min(0.7F, vy + 0.06F);
                            }
                            this.player.getMovementTrace().log("horse: bubble column at " + x + "," + y + "," + z + " top=" + top
                                    + " y velocity " + before + " -> " + vy);
                        }
                        default -> {
                        }
                    }
                }
            }
        }
        if (!this.inWater) {
            final Vec3 honeyed = VehicleTicker.slowDownOnHoney(honey, vx, vy, vz);
            vx = honeyed.x;
            vy = honeyed.y;
            vz = honeyed.z;
        }
        if (honey > 0 || this.vehicle.slowdown != null) {
            this.player.getMovementTrace().log("horse: inside honey=" + honey + " (in water " + this.inWater + ") next slowdown=" + this.vehicle.slowdown);
        }
        return new Vec3(vx, vy, vz);
    }

    private boolean isOnGround(final EntityCache cache) {
        final Box box = this.vehicle.boxAt(this.vehicle.body.position(), cache.getDimensions());
        final Vec3 probe = new Vec3(0, -GROUND_PROBE, 0);
        return Collider.collideBox(this.player, box, probe, 0.0F, false).clippedMovement().y != probe.y;
    }

    @Override
    public String name() {
        return "horse";
    }
}
