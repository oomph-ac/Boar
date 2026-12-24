package ac.boar.anticheat.player.data;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.EntityDimensions;
import ac.boar.anticheat.entity.EntityContext;
import ac.boar.anticheat.entity.component.AABBShapeComponent;
import ac.boar.anticheat.entity.component.ActorRotationComponent;
import ac.boar.anticheat.entity.component.BoatPaddleComponent;
import ac.boar.anticheat.entity.component.JumpPendingScaleComponent;
import ac.boar.anticheat.entity.component.MobIsJumpingFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.data.InputInteractionModel;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;


public class VehicleData {

    // The ridden vehicle as its own entity in the player's EntityRegistry, as the client keeps the vehicle as an actor.
    public final EntityContext entity;
    public final ActorRotationComponent actorRotation;
    public final JumpPendingScaleComponent jumpPendingScale;
    private final AABBShapeComponent aabbShape = new AABBShapeComponent();
    public final VehicleBody body;

    public VehicleData(final BoarPlayer player) {
        this.entity = player.entityRegistry.createEntity();
        this.body = new VehicleBody(this);
        this.actorRotation = this.entity.addComponent(ActorRotationComponent.TYPE, new ActorRotationComponent());
        this.jumpPendingScale = this.entity.addComponent(JumpPendingScaleComponent.TYPE, new JumpPendingScaleComponent());
    }

    public long vehicleRuntimeId;
    public long vehicleUniqueId;
    // The actor we got an ack for on this ride. Unlike lastKnownEntity, it does not follow a runtime ID being replaced.
    public EntityCache mountedEntity;

    // Kept on the ride, so a new ride cannot inherit an old interpolation target or old completion state.
    public HorseForcedMove horseForcedMove;
    public boolean horseForcedCompletionSeen;
    // Made only for this ride's horse (matchesForcedHorseEntity), so it does not keep the actor.
    public record HorseForcedMove(Vec3 position, float yaw, boolean onGround) {}

    public boolean matchesForcedHorseEntity(final EntityCache entity) {
        return this.type == VehicleType.HORSE && isMountedEntity(entity) && "minecraft:horse".equals(entity.getDefinition().identifier());
    }

    public boolean onlyServerDismounts() {
        return this.mountedEntity != null && this.mountedEntity.hasFlag(EntityFlag.DOES_SERVER_AUTH_ONLY_DISMOUNT);
    }

    // An actor we already got an ack for cannot be swapped for another actor that just reuses the same runtime ID.
    public boolean matchesMountedEntity(final EntityCache entity) {
        return entity != null && (this.mountedEntity == null || isMountedEntity(entity));
    }

    // The ride's own actor: the one we got an ack for, with the ride's runtime ID and unique ID.
    // An EntityCache always has a definition (the field is final, and CompensatedWorld.addToCache returns null without one).
    // So callers read it without a null check.
    public boolean isMountedEntity(final EntityCache entity) {
        return entity != null && entity == this.mountedEntity && entity.getRuntimeId() == this.vehicleRuntimeId && entity.getUniqueId() == this.vehicleUniqueId;
    }

    // The ride's own actor (isMountedEntity) that is also still the visible actor for the ride's runtime ID.
    public boolean isLiveMount(final BoarPlayer player, final EntityCache entity) {
        return isMountedEntity(entity) && player.compensatedWorld.getEntity(this.vehicleRuntimeId) == entity;
    }

    // Whether the client ignores the server's ordinary moves of this vehicle, because it drives it (SpatialActorNetworkData::handleServerData 1052a27d8): a boat with the player as its first passenger, or a horse that it drove in its last tick.
    public static boolean ignoresServerMoves(final BoarPlayer player, final VehicleData ride, final EntityCache entity) {
        if (ride == null || !ride.isMountedEntity(entity)) {
            return false;
        }
        return ride.type == VehicleType.BOAT ? entity.hasFirstPlayerPassenger(player.uniqueEntityId) : ride.type == VehicleType.HORSE && ride.clientSimulatesRide;
    }

    public VehicleType type = VehicleType.OTHER;
    // True when the player is the rider in the controlling seat (EntityCache.isControlledBy). No link type is read.
    // Set at the mount (applyVehicleSet, attachLateVehicle), then by the passenger-link and metadata acks (VehiclePackets.updateDriver).
    public boolean driver;
    public BoatTakeoverTransition boatTakeover;

    // The client sent InteractPacket LEAVE_VEHICLE and gets off with its next input without the vehicle flag.
    // A link to the same vehicle sent after the request (pendingLeaveNs, System.nanoTime() at receive) means the server refused it.
    // That clears pendingLeave.
    public boolean pendingLeave;
    public long pendingLeaveNs;

    // After a leave request (pendingLeave), horseJumpInput already holds the client's reset (VehiclePackets), so keep it.
    public void invalidateJumpInputUnlessLeaving(final BoarPlayer player) {
        if (!this.pendingLeave) {
            player.horseJumpInput.invalidate();
        }
    }

    // The input's IN_CLIENT_PREDICTED_IN_VEHICLE flag: the client says it predicts the vehicle itself. Not the same as clientSimulatesRide, which Boar decides from server state.
    public boolean inputClaimsClientPrediction;
    public long predictedVehicleUniqueId;
    public boolean vehicleRotationPresent;

    public boolean awaitingBoatFormatInput;
    public boolean invalidVehicleInput;
    // Set only on the first controlled tick, before its interpolation and movement.
    public BoatRenderPose firstControlRenderPose;
    // True while Boar simulates the vehicle's body, for a vehicle the client drives. It stays true on ticks that only hold the body still.
    public boolean boarSimulatesRide;
    // The rider's last seat, null until the ride first seats the rider.
    public Vec3 riderSeat;
    // The rider's feet when the last ride input began, and before the ride's first input the player's feet before the mount.
    public Vec3 riderPrevFeet;
    // Boar seated the rider at the link or the late attach, and no ride input has run since.
    public boolean seatedAtLink;
    // The client's WasInWaterFlag at the link or the late attach, on foot or at the seat of the ride before.
    public boolean waterFlagBeforeLink;
    private boolean driverSwitchTickAvailable;
    private long driverSwitchDecisionTick = Long.MIN_VALUE, driverSwitchTick = Long.MIN_VALUE;

    // Only a server seat change can arm this driver switch tick. Input fields cannot arm it again.
    public void armDriverSwitchTick(final boolean available) {
        this.driverSwitchTickAvailable = available;
        this.driverSwitchDecisionTick = this.driverSwitchTick = Long.MIN_VALUE;
    }

    public boolean useDriverSwitchTick(final long inputTick) {
        if (this.driverSwitchDecisionTick == inputTick) {
            return this.driverSwitchTick == inputTick;
        }
        this.driverSwitchDecisionTick = inputTick;
        this.driverSwitchTick = Long.MIN_VALUE;
        if (!this.driverSwitchTickAvailable) {
            return false;
        }
        this.driverSwitchTickAvailable = false;
        if (this.driver && this.awaitingBoatFormatInput && this.ticks == 0 && !this.inputClaimsClientPrediction) {
            this.driverSwitchTick = inputTick;
            return true;
        }
        return false;
    }

    public boolean isDriverSwitchRiderTick(final long inputTick) {
        return this.driverSwitchTick == inputTick && this.ticks == 0;
    }

    // The Y offset of the vehicle's body: the boat's, else 0.
    public float bodyYOffset() {
        return this.type == VehicleType.BOAT ? VehicleType.BOAT_OFFSET : 0;
    }

    public record BoatRenderPose(Vec3 position, float yaw) {}

    public Vector2f vehicleRotation = Vector2f.ZERO;

    public Vec3 position = Vec3.ZERO, prevPosition = Vec3.ZERO;
    private EntityDimensions boxDimensions;

    public InputInteractionModel interactionModel = InputInteractionModel.TOUCH;
    public Vector2f motion = Vector2f.ZERO;
    public boolean up, paddleLeft, paddleRight, jumping, prevJumping;

    // The last teleport accepted while riding. It is applied on the dismount if it was the last one sent before it.
    public TeleportData parkedTeleport;
    // An input we held while waiting for the dismount teleport ack (AuthInputPackets, WAITING_FOR_TELEPORT) had HANDLE_TELEPORT.
    // The client handled the teleport on that input, so the later LEFT input must not skip its own travel.
    public boolean heldTeleportHandled;
    // An older teleport from a passenger must not mean a dismount when control changes.
    // Keep the object for an explicit REMOVE ack, which has its own matching rule.
    public TeleportData preDriverSwitchTeleport;

    public long mountTick;
    public boolean horseJumpKnown;

    // Client-local standing and stand sliding. Null means we have seen no state for this ride.
    public Boolean horseStanding, horseStandSliding;
    // The client's stand amount of the ridden horse after its last tick
    public float horseStand;
    // The client's STANDING of the ridden horse at its last tick or as the server set it since, or null before either
    public Boolean horseStandFlag;
    // The client's stand counter of the horse, or -1 once it ran out, until a jump, a landing or a STANDING from the server.
    public int horseStandCounter;

    // Horse::postNormalTick (0x108b009f8) steps the stand amount once a tick after the horse's travel: up toward 1 while it is STANDING, else down toward 0.
    // The client ends STANDING at the landing of a horse it steers, and 20 ticks after a jump of any horse (HorsePostTravelSystem::_doPostTravelSystem, 0x104a4fcb0).
    // serverStanding: the horse's STANDING as the server last set it.
    public void stepHorseStand(final boolean serverStanding, final boolean steered) {
        final boolean standing;
        if (!steered) {
            standing = serverStanding;
        } else if (this.horseStanding != null) {
            standing = this.horseStanding;
        } else {
            // Without the client's own flag, a release this input sets it, else it stays as last known: the server's cached flag can still be set after the client cleared its own at the landing.
            standing = this.horseStandCounter == 1 || (this.horseStandFlag != null ? this.horseStandFlag : serverStanding);
        }
        if (this.horseStandCounter > 0 && this.horseStandCounter++ > 19) {
            this.horseStandCounter = -1;
        }
        this.horseStandFlag = standing && this.horseStandCounter >= 0;
        final float stand = this.horseStand;
        this.horseStand = this.horseStandFlag ? Math.min(1.0F, stand + ((1.0F - stand) * 0.4F + 0.05F)) : Math.max(0.0F, stand + ((stand * (stand * (stand * 0.8F)) - stand) * 0.6F - 0.05F));
    }

    // The mount window ends at the first simulated travel. A rider release rules out both starts.
    public enum HorseMountWindow { NONE, PENDING, RELEASED }
    public HorseMountWindow horseMountWindow = HorseMountWindow.NONE;
    public Vec3 horseMountStart;
    // The support probe alone does not mean the horse travelled on the ground.
    public boolean horseGroundFromTravel;
    // A proposal for this input only. The client's Sliding is cleared after the position is accepted.
    public boolean pendingSlidingClear;

    // accepted already includes the mounted actor check (LegacyAuthInputPackets.doPostPrediction, the only caller).
    public void finishSlidingClear(boolean accepted) {
        if (accepted && this.pendingSlidingClear && this.mountedEntity != null) {
            this.mountedEntity.getHorseImmobility().clearSlidingAfterTravel();
        }
        this.pendingSlidingClear = false;
    }

    public boolean isMobJumping() {
        return this.entity.hasComponent(MobIsJumpingFlagComponent.TYPE);
    }

    public void setMobJumping(final boolean jumping) {
        this.entity.addOrRemoveComponent(MobIsJumpingFlagComponent.TYPE, jumping);
    }

    public void invalidateHorseStand() {
        this.horseStanding = this.horseStandSliding = null;
    }

    public void invalidateHorseJump() {
        this.horseJumpKnown = false;
    }

    // Resets the jump as the client's HorsePostTravelSystem::_doJumpResetSystem (104a4fdd0) does when the horse lands.
    // Call only after the simulation proves the native ground flag went from FALSE to TRUE.
    public void horseLanded() {
        this.jumpPendingScale.scale = 0;
        this.setMobJumping(false);
        this.horseJumpKnown = true;
    }

    // The last actor we got an ack for. Kept for a short gap in the cache. Never replaced with a spawn we have no ack for.
    public EntityCache lastKnownEntity;
    public boolean needsVehicleRestart;
    // A server motion accepted for this tick only. The runner clears it after prediction.
    public Vec3 motionOverride;
    // An acked server push (SetActorMotion) may still be moving the vehicle.
    // VehiclePredictionRunner sets it on every client-simulated ride that gets an acked motion.
    // Cleared only by a reseed or a seat-change ack. While set, UncertainRunner declines a boat takeover.
    public boolean serverMotionActive;
    // Boar's own decision from server state: does the client simulate this vehicle (VehicleTicker.clientSimulates)? Not the input flag
    // (inputClaimsClientPrediction). Set by VehiclePredictionRunner after each vehicle tick.
    public boolean clientSimulatesRide;

    // Vehicle ticks since the mount was acknowledged. A restart (needsVehicleRestart) or a seat-change ack sets it back to 0.
    public int ticks;

    public void moveTo(final Vec3 position) {
        this.prevPosition = this.position;
        this.position = position;
    }

    // Boat state, see BoatPaddleInputSystem and BoatMoveControlSystem on the client.
    public float yawVelocity;
    // Block slowdown for the vehicle's next move (client BlockMovementSlowdownMultiplierComponent). null = none. Only BoatTicker and HorseTicker
    // use it. They never share it: a ride's type does not change once it is BOAT or HORSE (attachLateVehicle only fills a ride with no mountedEntity).
    // - Boat: set by a cobweb or powder snow the boat was inside after its last move, used up by the next move (BoatTicker.simulate).
    // - Steered horse: set by a cobweb, powder snow or sweet berry bush the horse was inside after its last move, scales the next move
    //   (HorseTicker.predictSimulation) and is cleared after it (HorseTicker.applySimulation).
    public Vec3 slowdown;

    // The client gives only a boat a BoatPaddleComponent, and its constructor sets it to zero. The ride gets one the first time Boar steers it as a boat.
    public BoatPaddleComponent boatPaddle() {
        final BoatPaddleComponent paddle = this.entity.tryGetComponent(BoatPaddleComponent.TYPE);
        return paddle != null ? paddle : this.entity.addComponent(BoatPaddleComponent.TYPE, new BoatPaddleComponent());
    }

    // The client keeps the box edges as the vehicle state and gets the position back from them, so we do the same.
    // Null while Boar has no box for the vehicle, when the vehicle has no AABBShapeComponent.
    public Box box() {
        return this.entity.hasComponent(AABBShapeComponent.TYPE) ? this.aabbShape.boundingBox : null;
    }

    public void setBox(final Box box) {
        if (box == null) {
            this.entity.removeComponent(AABBShapeComponent.TYPE);
            return;
        }
        if (!this.entity.hasComponent(AABBShapeComponent.TYPE)) {
            this.entity.addComponent(AABBShapeComponent.TYPE, this.aabbShape);
        }
        this.aabbShape.boundingBox = box;
    }

    public boolean isOnGround() {
        return this.entity.hasComponent(OnGroundFlagComponent.TYPE);
    }

    public void setOnGround(final boolean onGround) {
        this.entity.addOrRemoveComponent(OnGroundFlagComponent.TYPE, onGround);
    }

    public void setActorBox(final Box box, final EntityDimensions dimensions) {
        this.setBox(box);
        this.boxDimensions = dimensions;
    }

    // The box at the given position. It stays the same box while the position is the one we got from it and the size did not change.
    public Box boxAt(final Vec3 position, final EntityDimensions dimensions) {
        final Box box = this.box();
        if (box == null || !dimensions.equals(this.boxDimensions) || boxPosition(box).distanceTo(position) != 0) {
            this.setActorBox(dimensions.getBoxAt(position.x, position.y, position.z), dimensions);
        }
        return this.box();
    }

    public EntityDimensions boxDimensions() {
        return this.boxDimensions;
    }

    public static Vec3 boxPosition(final Box box) {
        return new Vec3((box.minX + box.maxX) * 0.5F, box.minY, (box.minZ + box.maxZ) * 0.5F);
    }

    public void updateFromInput(final PlayerAuthInputPacket packet) {
        this.inputClaimsClientPrediction = packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE);
        this.predictedVehicleUniqueId = packet.getPredictedVehicle();

        // Null when the client just got in or out of the vehicle.
        this.vehicleRotationPresent = packet.getVehicleRotation() != null;
        if (this.vehicleRotationPresent) {
            this.vehicleRotation = packet.getVehicleRotation();
        }

        if (packet.getInputInteractionModel() != null) {
            this.interactionModel = packet.getInputInteractionModel();
        }
        this.motion = packet.getMotion();
        this.up = packet.getInputData().contains(PlayerAuthInputData.UP);
        this.paddleLeft = packet.getInputData().contains(PlayerAuthInputData.PADDLE_LEFT);
        this.paddleRight = packet.getInputData().contains(PlayerAuthInputData.PADDLE_RIGHT);
        this.prevJumping = this.jumping;
        this.jumping = packet.getInputData().contains(PlayerAuthInputData.JUMPING);
    }
}
