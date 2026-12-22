package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.vehicle.impl.BoatTicker;
import ac.boar.anticheat.prediction.vehicle.impl.HorseTicker;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@RequiredArgsConstructor
public class VehiclePredictionRunner {
    private final BoarPlayer player;

    public void run() {
        final VehicleData vehicle = this.player.getVehicleData();
        vehicle.seatedAtLink = false;
        vehicle.riderPrevFeet = vehicle.riderSeat == null ? null : PositionPassenger.feet(this.player);
        // A sliding clear is proposed for one input only (VehicleData.pendingSlidingClear). Start this input without one.
        vehicle.pendingSlidingClear = false;
        final boolean awaitingBoatInput = vehicle.awaitingBoatFormatInput && vehicle.driver && vehicle.type == VehicleType.BOAT;
        if (awaitingBoatInput && vehicle.riderCoordinates && vehicle.boatActorState != null) {
            this.restoreActor(vehicle.boatActorState);
        }
        final boolean invalidInput = awaitingBoatInput && this.hasInvalidBoatInput(vehicle);
        vehicle.invalidVehicleInput = invalidInput;
        // Without IN_CLIENT_PREDICTED_IN_VEHICLE the client does not steer the vehicle, so its keys do not move it.
        if (invalidInput || !this.player.claim.vehicle()) {
            vehicle.motion = Vector2f.ZERO;
            vehicle.up = vehicle.paddleLeft = vehicle.paddleRight = false;
        }
        if (invalidInput) {
            this.player.getMovementTrace().log("boat: invalid predicted vehicle identity or payload, kept server actor prediction");
        }
        final EntityCache lookedUp = this.player.compensatedWorld.getEntity(vehicle.vehicleRuntimeId);
        final EntityCache cache = vehicle.type == VehicleType.BOAT && !vehicle.matchesMountedEntity(lookedUp) ? null : lookedUp;
        if (cache != null) {
            vehicle.lastKnownEntity = cache;
            if (vehicle.needsVehicleRestart) {
                vehicle.needsVehicleRestart = false;
                vehicle.ticks = 0;
                vehicle.stillTicks = 0;
                vehicle.setBox(null);
                vehicle.yawVelocity = 0;
                vehicle.setOnGround(false);
                vehicle.setMobJumping(false);
                vehicle.horseGroundFromTravel = false;
                vehicle.invalidateHorseJump();
                vehicle.invalidateHorseStand();
                cache.getHorseGround().markUnknown();
                vehicle.serverMotionActive = false;
                vehicle.boatActorState = null;
            }
            final Vec3 motion = cache.getAcknowledgedMotion();
            cache.setAcknowledgedMotion(null);
            if (motion != null && this.player.tick - cache.getAcknowledgedMotionTick() <= 1 && VehicleTicker.clientSimulates(this.player, vehicle)
                    && MathUtil.finite(motion)) {
                vehicle.motionOverride = motion.clone();
                vehicle.serverMotionActive = true;
                vehicle.body.setVelocity(motion.clone());
            }
        }
        final EntityCache switchCache = cache != null ? cache : vehicle.matchesMountedEntity(vehicle.lastKnownEntity) ? vehicle.lastKnownEntity : null;
        if (awaitingBoatInput && vehicle.useDriverSwitchTick(this.player.tick) && switchCache != null && switchCache.getCurrent() != null) {
            this.runDriverSwitchTick(switchCache);
            return;
        }
        // A horse saddled during the ride becomes the client's to steer: start it like a mount, from the horse, since Boar is not simulating its body.
        if (vehicle.type == VehicleType.HORSE && !vehicle.clientSimulatesRide && vehicle.ticks > 0 && VehicleTicker.clientSimulates(this.player, vehicle)) {
            vehicle.ticks = 0;
            vehicle.stillTicks = 0;
            vehicle.setMobJumping(false);
        }
        // The vehicle's position before this tick, if the body holds it: after an earlier tick of the ride, or in a boat's kept actor state while the driver's input is rider format.
        final Vec3 actorStart = (awaitingBoatInput ? vehicle.boatActorState != null : vehicle.ticks > 0) ? this.player.mover().position().clone() : null;
        final float actorStartYaw = vehicle.actorRotation.yaw;
        final VehicleTicker ticker = VehicleTicker.forVehicle(this.player, vehicle);

        if (vehicle.type == VehicleType.HORSE && !(ticker instanceof HorseTicker)) {
            VehicleTicker.stopHorseTravel(this.player, vehicle, "without horse travel", cache);
        }

        this.player.getMovementTrace().log("vehicle: type=" + vehicle.type + " ticker=" + ticker.name()
                + " inputClaimsClientPrediction=" + vehicle.inputClaimsClientPrediction + " pendingLeave=" + vehicle.pendingLeave
                + " vehicleRotation=" + vehicle.vehicleRotation + " motion=" + vehicle.motion
                + " paddle=(" + vehicle.paddleLeft + "," + vehicle.paddleRight + ") jumping=" + vehicle.jumping);

        vehicle.firstControlRenderPose = null;
        try {
            ticker.tick();
        } finally {
            vehicle.motionOverride = null;
        }
        vehicle.clientSimulatesRide = VehicleTicker.clientSimulates(this.player, vehicle);

        vehicle.moveTo(this.player.mover().position().clone());
        vehicle.ticks++;

        if (vehicle.type == VehicleType.BOAT && vehicle.driver && cache != null) {
            cache.setBoatVelocity(this.player.mover().velocity().clone());
        }
        // The rider sits on the vehicle as it was at the start of the tick.
        if ((ticker instanceof BoatTicker || ticker instanceof HorseTicker) && !ticker.held() && switchCache != null) {
            final VehicleData.BoatRenderPose start = this.startPose(actorStart, actorStartYaw);
            PositionPassenger.seat(this.player, start.position().up(switchCache.getYOffset()), start.yaw());
        }
        // After the travel, which can land the horse and end its STANDING, and after the seat, which uses the stand amount from before this tick (FollowVehicleTicker seats in its tick).
        if (vehicle.type == VehicleType.HORSE) {
            vehicle.stepHorseStand(switchCache != null && switchCache.hasFlag(EntityFlag.STANDING), ticker instanceof HorseTicker);
        }
        if (awaitingBoatInput) {
            final MovingBody body = this.player.mover();
            vehicle.boatActorState = new VehicleData.BoatActorState(body.position().clone(), body.velocity().clone(), vehicle.box(),
                    vehicle.actorRotation.pitch, vehicle.actorRotation.yaw, vehicle.yawVelocity, vehicle.isOnGround());
            vehicle.riderCoordinates = !vehicle.inputClaimsClientPrediction;
            if (vehicle.riderCoordinates) {
                final VehicleData.BoatRenderPose start = this.startPose(actorStart, actorStartYaw);
                this.projectRider(start.position(), start.yaw());
            }
            if (invalidInput) {
                this.player.getTeleportUtil().correct();
            }
        }

        final MovingBody body = this.player.mover();
        this.player.getMovementTrace().log("vehicle prediction done: predictedPos=" + body.position() + " clientPos=" + body.claim().position()
                + " predictedVel=" + body.velocity() + " clientVel=" + body.claim().delta());
    }

    // The boat-format input is invalid when its position, tick end or motion is not finite. When it claims client prediction,
    // it is also invalid for another vehicle or without a finite vehicle rotation.
    private boolean hasInvalidBoatInput(final VehicleData vehicle) {
        final boolean finitePayload = MathUtil.finite(this.player.claim.position()) && MathUtil.finite(this.player.claim.delta())
                && Float.isFinite(vehicle.motion.getX()) && Float.isFinite(vehicle.motion.getY());
        if (!finitePayload) {
            return true;
        }
        if (!vehicle.inputClaimsClientPrediction) {
            return false;
        }
        final boolean claimsThisVehicle = vehicle.predictedVehicleUniqueId == vehicle.vehicleUniqueId;
        return !claimsThisVehicle
                || !vehicle.vehicleRotationPresent
                || !Float.isFinite(vehicle.vehicleRotation.getX())
                || !Float.isFinite(vehicle.vehicleRotation.getY());
    }

    private void runDriverSwitchTick(final EntityCache cache) {
        final VehicleData vehicle = this.player.getVehicleData();
        var switchState = cache.getDriverSwitchState();
        if (switchState == null || switchState.inputTick() != this.player.tick) {
            this.player.tickDriverSwitch(cache);
            switchState = cache.getDriverSwitchState();
        }
        final var actor = switchState.after();
        final Vec3 position = new Vec3(actor.x(), actor.y() - cache.getYOffset(), actor.z());
        final var current = cache.getCurrent();
        final var box = current.getPos().distanceTo(position) == 0 ? current.getBoundingBox() : cache.getDimensions().getBoxAt(position);
        vehicle.setActorBox(box, cache.getDimensions());
        vehicle.actorRotation.pitch = actor.pitch();
        vehicle.actorRotation.yaw = actor.yaw();
        vehicle.yawVelocity = cache.getBoatAngularVelocity();
        vehicle.setOnGround(actor.onGround());
        vehicle.moveTo(position.clone());
        vehicle.boatActorState = new VehicleData.BoatActorState(position, switchState.velocity().clone(), box, actor.pitch(), actor.yaw(), vehicle.yawVelocity,
                actor.onGround());
        vehicle.riderCoordinates = true;
        vehicle.clientSimulatesRide = VehicleTicker.clientSimulates(this.player, vehicle);
        vehicle.motionOverride = null;
        final var before = switchState.before();
        this.projectRider(new Vec3(before.x(), before.y() - cache.getYOffset(), before.z()), before.yaw());
        this.player.getMovementTrace().log("boat: driver switch remote tick, controlledTicks=" + vehicle.ticks + " actor=" + position
                + " keptVelocity=" + switchState.velocity());
        if (vehicle.invalidVehicleInput) {
            this.player.getTeleportUtil().correct();
        }
    }

    // The vehicle's pose at the start of the tick, which the client shows: the render pose on a first control tick (it differs from the physics pose after interpolation),
    // else the pose before the tick, else the pose after it. The start yaw stands in for the client's frame-interpolated RenderRotation.
    private VehicleData.BoatRenderPose startPose(final Vec3 actorStart, final float actorStartYaw) {
        final VehicleData vehicle = this.player.getVehicleData();
        if (vehicle.firstControlRenderPose != null) {
            return vehicle.firstControlRenderPose;
        }
        return actorStart == null ? new VehicleData.BoatRenderPose(this.player.mover().position(), vehicle.actorRotation.yaw) : new VehicleData.BoatRenderPose(actorStart, actorStartYaw);
    }

    private void restoreActor(final VehicleData.BoatActorState actor) {
        final VehicleData vehicle = this.player.getVehicleData();
        vehicle.bodyIsVehicle = true;
        vehicle.body.setPosition(actor.position().clone());
        vehicle.body.setVelocity(actor.velocity().clone());
        vehicle.setBox(actor.box());
        vehicle.actorRotation.pitch = actor.pitch();
        vehicle.actorRotation.yaw = actor.yaw();
        vehicle.yawVelocity = actor.angularVelocity();
        vehicle.setOnGround(actor.onGround());
    }

    private void projectRider(final Vec3 actorPosition, final float actorYaw) {
        final Vec3 actor = new Vec3(actorPosition.x, actorPosition.y + VehicleType.BOAT_OFFSET, actorPosition.z);
        this.player.getVehicleData().bodyIsVehicle = false;
        PositionPassenger.seat(this.player, actor, actorYaw);
        this.player.getMovementTrace().log("boat: rider-format validation seat=" + this.player.getVehicleData().riderSeat
                + ", retained actor=" + this.player.getVehicleData().boatActorState.position());
    }
}
