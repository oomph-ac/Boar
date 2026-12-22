package ac.boar.anticheat.packets.server;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.AddEntityAck;
import ac.boar.anticheat.ack.types.EntityDeathAck;
import ac.boar.anticheat.ack.types.EntityInterpolateAck;
import ac.boar.anticheat.ack.types.EntityRemoveAck;
import ac.boar.anticheat.ack.types.FollowerMotionAck;
import ac.boar.anticheat.ack.types.FollowerMoveAck;
import ac.boar.anticheat.ack.types.PassengerLinkAck;
import ac.boar.anticheat.ack.types.VehicleMotionAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.PredictedMovementComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.BoatTakeoverTransition;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.vehicle.FollowerHistory;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.EntityMovementFlags;
import ac.boar.anticheat.util.LatencyUtil;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.entity.EntityTypes;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.packet.*;

import java.util.OptionalInt;
import java.util.Set;

import static ac.boar.anticheat.packets.other.VehiclePackets.endRide;
import static ac.boar.anticheat.packets.other.VehiclePackets.leaveAtVehicle;

public class ServerEntityPackets {
    public void onEntityEvent(final BoarPlayer player, final BoarPacketContext context, final EntityEventPacket packet) {
        if (packet.getType() != EntityEventType.DEATH) {
            return;
        }
        final EntityCache entity = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
        if (entity != null) {
            player.queueAcknowledgment(new EntityDeathAck(entity));
        }
    }

    public void onRemove(final BoarPlayer player, final BoarPacketContext context, final RemoveEntityPacket packet) {
        player.staticSeatTracker.remove(player, packet.getUniqueEntityId());
        final EntityCache entity = player.compensatedWorld.getTrackedEntityByUniqueId(packet.getUniqueEntityId());
        if (entity != null) {
            entity.setRemovalSent(true);
        }
        // Removing the ridden actor ends the ride, the same as a REMOVE link in VehiclePackets.
        // A dismount teleport, if any, was sent during this ride, before the removal.
        final VehicleData vehicle = player.getVehicleData();
        final TeleportData lastTeleport = vehicle != null && vehicle.vehicleUniqueId == packet.getUniqueEntityId()
                ? player.getTeleportUtil().getLastTeleportSince(vehicle.mountTick)
                : null;
        player.sendLatencyStack(new EntityRemoveAck(packet.getUniqueEntityId(), entity, lastTeleport));
    }

    public void onAdd(final BoarPlayer player, final BoarPacketContext context, final AddEntityPacket packet) {
        player.staticSeatTracker.spawn(player, packet);
        warnIfNoDefinition(player, packet.getRuntimeEntityId(), packet.getIdentifier());
        final EntityCache entity = this.handleEntityAdd(player, packet.getRuntimeEntityId(), packet.getUniqueEntityId(), packet.getPosition(),
                packet.getMetadata(), packet.getRotation().getX(), packet.getRotation().getY(), packet.getHeadRotation());
        // Only the actor this packet made. An older actor under the same runtime ID must not get this packet's data.
        if (entity != null) {
            entity.setAttributes(packet.getAttributes());
            if (packet.getMotion() != null) {
                player.queueAcknowledgment(new VehicleMotionAck(entity, new Vec3(packet.getMotion())));
            }
            // Riders can come with the spawn of the vehicle instead of separate links.
            for (final EntityLinkData link : packet.getEntityLinks()) {
                if (link.getFrom() == packet.getUniqueEntityId() && link.getType() != EntityLinkData.Type.REMOVE) {
                    player.queueAcknowledgment(new PassengerLinkAck(entity.getRuntimeId(), link.getTo(), player.isPlayerEntity(link.getTo()), false,
                            link.getVehicleAngularVelocity()));
                }
            }

            // AddActor puts one move and its motion into the movement history.
            if (keepsMoves(entity)) {
                this.setWire(entity, packet.getPosition().getX(), packet.getPosition().getY(), packet.getPosition().getZ(), packet.getRotation().getX(),
                        packet.getRotation().getY(), packet.getHeadRotation());
                this.queueHistoryMove(player, entity, false, true, false, false);
                player.queueAcknowledgment(new FollowerMotionAck(System.nanoTime(), false, entity));
            }
        }
    }

    public void onAddPlayer(final BoarPlayer player, final BoarPacketContext context, final AddPlayerPacket packet) {
        player.staticSeatTracker.retire(player, packet.getRuntimeEntityId(), packet.getUniqueEntityId());
        warnIfNoDefinition(player, packet.getRuntimeEntityId(), "minecraft:player");
        this.handleEntityAdd(player, packet.getRuntimeEntityId(), packet.getUniqueEntityId(), packet.getPosition(), packet.getMetadata(),
                packet.getRotation().getX(), packet.getRotation().getY(), packet.getRotation().getZ());
    }

    public void onMotionHints(final BoarPlayer player, final BoarPacketContext context, final MotionPredictionHintsPacket packet) {
        final EntityCache entity = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
        if (entity != null && keepsMoves(entity)) {
            player.queueAcknowledgment(new FollowerMotionAck(System.nanoTime(), packet.isOnGround(), entity));
        }
    }

    public static void onSeatMovement(final BoarPlayer player, final BoarPacketContext context, final BedrockPacket packet) {
        player.staticSeatTracker.movement(player, packet);
    }

    public void onMoveDelta(final BoarPlayer player, final BoarPacketContext context, final MoveEntityDeltaPacket packet) {
        final EntityCache entity = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
        if (entity == null) {
            return;
        }

        final Set<MoveEntityDeltaPacket.Flag> flags = packet.getFlags();
        Float posX = null, posY = null, posZ = null;
        Float pitch = null, yaw = null, headYaw = null;
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_X)) {
            posX = packet.getX();
        }
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_Y)) {
            posY = packet.getY();
        }
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_Z)) {
            posZ = packet.getZ();
        }
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_PITCH)) {
            pitch = EntityMovementFlags.wireByteAngle(packet.getPitch());
        }
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_YAW)) {
            yaw = EntityMovementFlags.wireByteAngle(packet.getYaw());
        }
        if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_HEAD_YAW)) {
            headYaw = EntityMovementFlags.wireByteAngle(packet.getHeadYaw());
        }

        final int protocolVersion = player.getSession().protocolVersion();
        final boolean teleport = EntityMovementFlags.isDeltaTeleport(packet, protocolVersion);
        final boolean forceMoveLocal = EntityMovementFlags.isDeltaForceMoveLocal(packet, protocolVersion);
        final boolean onGround = EntityMovementFlags.isDeltaOnGround(packet, protocolVersion);
        final boolean ordinaryMove = !teleport && !forceMoveLocal;
        this.queuePositionUpdate(player, entity, posX, posY, posZ, pitch, yaw, headYaw, true, true, teleport, forceMoveLocal,
                EntityMovementFlags.isDeltaForceCompletion(packet, protocolVersion), onGround);

        if (keepsMoves(entity)) {
            // Remember the last values the server sent. A delta move only changes the fields it has.
            this.setWire(entity, posX != null ? posX : entity.getWireX(), posY != null ? posY : entity.getWireY(),
                    posZ != null ? posZ : entity.getWireZ(), pitch != null ? pitch : entity.getWirePitch(), yaw != null ? yaw : entity.getWireYaw(),
                    headYaw != null ? headYaw : entity.getWireHeadYaw());
            this.queueHistoryMove(player, entity, onGround, false, ordinaryMove, teleport);
        }
    }

    public void onMoveAbsolute(final BoarPlayer player, final BoarPacketContext context, final MoveEntityAbsolutePacket packet) {
        player.compensatedWorld
                .fetchTrackedEntity(packet.getRuntimeEntityId())
                .ifPresent(entity -> {
                    final Vector3f rotation = Vector3f.from(EntityMovementFlags.wireByteAngle(packet.getRotation().getX()),
                            EntityMovementFlags.wireByteAngle(packet.getRotation().getY()),
                            EntityMovementFlags.wireByteAngle(packet.getRotation().getZ()));
                    final boolean ordinaryMove = !packet.isTeleported() && !packet.isForceMove();
                    this.queuePositionUpdate(player, entity, packet.getPosition(), rotation, true, true, packet.isTeleported(),
                            packet.isForceMove(), packet.isForceCompletion(), packet.isOnGround());
                    if (keepsMoves(entity)) {
                        this.setWire(entity, packet.getPosition().getX(), packet.getPosition().getY(), packet.getPosition().getZ(), rotation.getX(),
                                rotation.getY(), rotation.getZ());
                        this.queueHistoryMove(player, entity, packet.isOnGround(), false, ordinaryMove, packet.isTeleported());
                    }
                });
    }

    public void onMotion(final BoarPlayer player, final BoarPacketContext context, final SetEntityMotionPacket packet) {
        if (packet.getRuntimeEntityId() == player.runtimeEntityId) {
            return;
        }
        final EntityCache entity = player.compensatedWorld.getTrackedEntity(packet.getRuntimeEntityId());
        if (entity != null) {
            player.queueAcknowledgment(new VehicleMotionAck(entity, new Vec3(packet.getMotion())));
            if (keepsMoves(entity)) {
                player.queueAcknowledgment(new FollowerMotionAck(System.nanoTime(), false, entity));
            }
        }
    }

    public void onMovePlayer(final BoarPlayer player, final BoarPacketContext context, final MovePlayerPacket packet) {
        if (packet.getRuntimeEntityId() == player.runtimeEntityId) {
            return;
        }
        player.compensatedWorld
                .fetchTrackedEntity(packet.getRuntimeEntityId())
                .ifPresent(entity -> this.queuePositionUpdate(player, entity, packet.getPosition(), packet.getRotation(),
                        packet.getMode() == MovePlayerPacket.Mode.NORMAL, // tryLerp
                        false, // fromMoveActorPacket
                        false, // teleport
                        false, // forceMoveLocal
                        false, // forceCompletion
                        false)); // onGround
    }

    // The client gives every actor that is not a player a movement history (VanillaEntityInitializerClient::initDefault 0x100944154). Players get a 3-step interpolation.
    // Three gates turn it on, and Boar can't see any of them, so it takes their defaults, all on: the mc-enable-predicted-movement-component toggle
    // (flighting::ConfigurationToggles::_registerToggles 0x104052f48), the enable_movement_prediction feature (_registerFeatures 0x105e847e8),
    // without which the component is not ticked (0x104bcfdd4) and moves lerp, and the component's byte at +0, which the constructor clears (0x1047ff6ac):
    // SpatialActorNetworkData::handleServerData 0x1052a27d8 adds a move to the history only while it is 0, or while the actor's byte at +0x334 is set (0x1030d5da8).
    private static boolean keepsMoves(final EntityCache entity) {
        return entity.getType() == null || !entity.getType().is(EntityTypes.PLAYER);
    }

    // The actors that can be ridden also keep a FollowerHistory.
    private static boolean keepsHistory(final EntityCache entity) {
        return entity.getVehicleType() != VehicleType.OTHER;
    }

    // The latest values the server sent, for queueHistoryMove and the fields a delta move leaves out.
    private void setWire(final EntityCache entity, final float x, final float y, final float z, final float pitch, final float yaw, final float headYaw) {
        entity.setWireX(x);
        entity.setWireY(y);
        entity.setWireZ(z);
        entity.setWirePitch(pitch);
        entity.setWireYaw(yaw);
        entity.setWireHeadYaw(headYaw);
    }

    private void queueHistoryMove(final BoarPlayer player, final EntityCache entity, final boolean onGround, final boolean addedActor,
                                  final boolean ordinaryActorMove, final boolean teleport) {
        player.queueAcknowledgment(new FollowerMoveAck(entity, System.nanoTime(), entity.getWireX(), entity.getWireY(), entity.getWireZ(),
                entity.getWirePitch(), entity.getWireYaw(), entity.getWireHeadYaw(), onGround, addedActor, ordinaryActorMove, teleport, false));
    }

    // The platform adapter gives Boar each entity's definition (type, size). Without one, Boar does not track the entity at all:
    // no collision with it, no reach check for it, and possibly no vehicle simulation if it is a vehicle.
    private static void warnIfNoDefinition(final BoarPlayer player, final long runtimeId, final String identifier) {
        if (runtimeId == player.runtimeEntityId || player.getEntityAccessor().definitionByRuntimeId(runtimeId) != null) {
            return;
        }
        if (Boar.getConfig().staticSeatIdentifiers().contains(identifier)) {
            return;
        }
        Boar.getInstance().getPlatform().logger().warn("No entity definition from the platform adapter for " + identifier + " (runtime id " + runtimeId
                + "). Boar will not track entities of this type: no collision, reach or vehicle simulation for them.");
    }

    // Callers retire static seats with these ids first: StaticSeatTracker.spawn for AddEntity, StaticSeatTracker.retire for AddPlayer.
    // A static seat is only kept when there is no definition, and then addToCache returns null.
    // Returns the new actor, or null when Boar does not track it.
    private EntityCache handleEntityAdd(final BoarPlayer player, final long runtimeId, final long uniqueId, final Vector3f rawPosition,
                                        final EntityDataMap metadata, final float pitch, final float yaw, final float headYaw) {
        final EntityCache previous = player.compensatedWorld.getTrackedEntity(runtimeId);
        final CompensatedWorld.ReplacedEntity replaced = player.compensatedWorld.replacedByAdd(runtimeId, uniqueId);
        final EntityCache entity = player.compensatedWorld.addToCache(player, runtimeId, uniqueId);
        if (entity == null) {
            return null;
        }

        final Vec3 position = new Vec3(rawPosition);
        if (!entity.getType().is(EntityTypes.PLAYER)) {
            // AddPlayer sends the feet. AddActor sends the actor origin, which is yOffset above the bottom of the box we cache.
            position.y -= entity.getYOffset();
        }
        entity.setServerPosition(position);
        entity.init();
        entity.interpolate(position, false);
        entity.applyRotation(pitch, yaw, headYaw);
        // Set the follower rotation for the new actor. It stays hidden from checks until the client acks the spawn.
        entity.setActorPitch(pitch);
        entity.setActorYaw(yaw);
        entity.setActorHeadYaw(headYaw);
        entity.setMetadata(metadata);
        if (entity.getVehicleType() == VehicleType.HORSE) {
            entity.getHorseJumpEffect().trackSpawn();
            entity.getHorseGround().spawnOnGround();
            if (previous == null || previous.getUniqueId() != uniqueId || previous.isRemovalSent()) {
                entity.getHorseImmobility().prepareFreshSpawn();
            } else {
                // AddActor came again for an entity that is still alive. Keep its old immobility state, so its pending requests and cleanups are not lost.
                entity.setHorseImmobility(previous.getHorseImmobility());
            }
        }

        // The entity stays hidden from checks and prediction until the client acknowledges the
        // spawn packet. This keeps entity adds lag compensated, the same as entity removals.
        player.sendLatencyStack(new AddEntityAck(entity, replaced));
        return entity;
    }

    private void queuePositionUpdate(final BoarPlayer player, final EntityCache entity, final Vector3f raw, final Vector3f rotation,
                                     final boolean tryLerp, final boolean fromMoveActorPacket, final boolean teleport, final boolean forceMoveLocal,
                                     final boolean forceCompletion, final boolean onGround) {
        queuePositionUpdate(player, entity, raw.getX(), raw.getY(), raw.getZ(), rotation.getX(), rotation.getY(), rotation.getZ(), tryLerp, fromMoveActorPacket,
                teleport, forceMoveLocal, forceCompletion, onGround);
    }

    private void queuePositionUpdate(
            final BoarPlayer player,
            final EntityCache entity,
            final Float posX,
            Float posY,
            final Float posZ,
            final Float pitch,
            final Float yaw,
            final Float headYaw,
            final boolean tryLerp,
            final boolean fromMoveActorPacket,
            final boolean teleport,
            final boolean forceMoveLocal,
            final boolean forceCompletion,
            final boolean onGround
    ) {
        if (posY != null) {
            posY -= entity.getYOffset();
        }

        Vec3 newPos = entity.getServerPosition().clone();
        if (posX != null) newPos.x = posX;
        if (posY != null) newPos.y = posY;
        if (posZ != null) newPos.z = posZ;

        final float distance = entity.getServerPosition().squaredDistanceTo(newPos);
        /* if (distance < 1.0E-15) {
            return;
        } */

        final boolean lerp = tryLerp && distance < 4096;
        final Vec3 previousServerPosition = entity.getServerPosition();
        entity.setServerPosition(newPos);
        final float[] previousWire = {entity.getWireX(), entity.getWireY(), entity.getWireZ(), entity.getWirePitch(), entity.getWireYaw(), entity.getWireHeadYaw()};
        player.queueAcknowledgment(new EntityInterpolateAck(entity, posX, posY, posZ, pitch, yaw, headYaw, lerp, false, fromMoveActorPacket, teleport,
                forceMoveLocal, forceCompletion, onGround, previousServerPosition, previousWire));
    }

    // A move Boar dropped: a later delta move fills the fields it leaves out from these values, so they go back to what the client has.
    public static void discardEntityInterpolate(final EntityInterpolateAck ack) {
        final EntityCache entity = ack.entity();
        entity.setServerPosition(ack.previousServerPosition());
        final float[] wire = ack.previousWire();
        entity.setWireX(wire[0]);
        entity.setWireY(wire[1]);
        entity.setWireZ(wire[2]);
        entity.setWirePitch(wire[3]);
        entity.setWireYaw(wire[4]);
        entity.setWireHeadYaw(wire[5]);
    }

    static void authorizeHorseDeath(final BoarPlayer player, final EntityCache entity, final String source) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || !vehicle.isHorseDeathExitMount(player, entity)) {
            return;
        }
        if (!vehicle.canEndHorseDeath(player, entity)) {
            vehicle.logHorseDeath(player, "decline source=" + source + " reason=ride-authority seen=" + vehicle.horseDeathInputSeen
                    + " predicted=" + vehicle.inputClaimsClientPrediction + " decided=" + vehicle.horseDeathDecided);
            return;
        }
        vehicle.horseDeathAuthorized = true;
        vehicle.logHorseDeath(player, "authorize source=" + source);
    }

    static void authorizeFollowerDeath(final BoarPlayer player, final EntityCache entity, final String source) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || !vehicle.isFollowerDeathExitMount(player, entity)) {
            return;
        }
        if (vehicle.followerDeathDecided) {
            vehicle.logFollowerDeath(player, "decline source=" + source + " reason=decided");
            return;
        }
        if (vehicle.followerDeathDeadline == Long.MIN_VALUE) {
            vehicle.followerDeathDeadline = player.tick + VehicleData.FOLLOWER_DEATH_EXIT_INPUTS;
            vehicle.followerDeathPosition = entity.getAcknowledgedPositionTarget();
            vehicle.freezeFollowerDeathClaim(player, entity, true);
        }
        vehicle.followerDeathAuthorized = true;
        vehicle.logFollowerDeath(player, "authorize source=" + source);
    }

    public static void applyEntityDeath(final BoarPlayer player, final EntityDeathAck ack) {
        authorizeHorseDeath(player, ack.entity(), "event-3");
        authorizeFollowerDeath(player, ack.entity(), "event-3");
    }

    public static void applyAddEntity(final BoarPlayer player, final AddEntityAck ack) {
        // ack.entity() is never null: ServerEntityPackets.handleEntityAdd returns before it sends this ack when addToCache gives null.
        ack.entity().getHorseImmobility().acceptSpawn();
        player.compensatedWorld.promoteEntity(ack.entity());
        attachLateVehicle(player, ack.entity());
    }

    // A ride can start before Boar has its vehicle. VehiclePackets only sends the link ack for an actor it tracks, so the actor is missing at that ack only when its removal was acked first. applyVehicleSet then makes a ride with no vehicle (type OTHER, no driver).
    // When a new actor with the same runtime and unique IDs arrives, fill in the vehicle, type and driver, seat the rider, and restart the vehicle simulation like a new mount.
    // The only caller (applyAddEntity) passes the non-null actor that promoteEntity just made visible under its own runtime ID.
    private static void attachLateVehicle(final BoarPlayer player, final EntityCache entity) {
        final VehicleData ride = player.getVehicleData();
        if (ride == null || ride.mountedEntity != null || entity.getRuntimeId() != ride.vehicleRuntimeId || entity.getUniqueId() != ride.vehicleUniqueId) {
            return;
        }
        ride.mountedEntity = entity;
        ride.lastKnownEntity = entity;
        // LocalPlayer::startRiding (1037c1f20) stops a flight in the base layer.
        player.abilities.setBase(Ability.FLYING, false);
        final boolean waterBefore = player.hasWaterFlag();
        ride.type = entity.getVehicleType();
        final Vec3 feetBefore = PositionPassenger.feet(player).clone();
        PositionPassenger.holdOnShownVehicle(player, entity);
        ride.riderPrevFeet = feetBefore;
        ride.waterFlagBeforeLink = waterBefore;
        ride.seatedAtLink = true;
        ride.driver = entity.isControlledBy(player.uniqueEntityId);
        ride.needsVehicleRestart = true;
        ride.boatTakeover = BoatTakeoverTransition.arm(player, ride, entity);
        final String line = "ride: vehicle arrived after the mount, attached type=" + ride.type + " driver=" + ride.driver
                + " runtime=" + entity.getRuntimeId();
        player.getMovementTrace().log(line);
        Boar.debug(player.getSession().name() + ": [movement-debug] " + line, Boar.DebugMessage.INFO);
    }

    public static void applyEntityRemove(final BoarPlayer player, final EntityRemoveAck ack) {
        final VehicleData vehicle = player.getVehicleData();
        if (ack.entity() != null && vehicle != null && vehicle.vehicleUniqueId == ack.uniqueEntityId()
                && player.compensatedWorld.getEntity(vehicle.vehicleRuntimeId) == ack.entity()) {
            player.horseJumpInput.invalidate();
            // Decide the exit before endRide. It reads the ride and the seat.
            final RemovedVehicleExit exit = removedVehicleExit(player, vehicle, ack.entity());
            // A removal ends the ride like a link removal, so apply the dismount teleport the same way as in applyVehicleClear.
            final boolean teleported = endRide(player, vehicle, ack.lastTeleport());
            if (exit != null && !teleported) {
                player.setPos(exit.feet());
                // Store the client's float, like AuthInputPackets.leaveRide.
                player.nativeOriginY = exit.actorY();
                player.getMovementTrace().log("ride: vehicle removed, exit at the rider's body point feet=" + exit.feet() + " actorY=" + exit.actorY());
            } else if (!teleported) {
                leaveAtVehicle(player, vehicle);
            }
        }
        player.compensatedWorld.removeEntity(ack.uniqueEntityId(), ack.entity());
    }

    // The rider's exit pose after the server removed the ridden vehicle: feet position and the actor (eye) Y the client stores.
    private record RemovedVehicleExit(Vec3 feet, float actorY) {}

    /**
     * Where the client puts the rider when the server removes the vehicle under it, or null when we cannot tell.
     * Client: ExitVehicleSystemImpl::_tickExitVehicle, for a vehicle with ActorIsBeingDestroyedFlagComponent. Without
     * ExitFromPassengerFlagComponent it uses VehicleUtils::testPosFollowingLegacyActorPattern: it tries the vehicle's cell
     * plus (0,0,0), (0,1,0), (0,2,0). A try fails when VehicleUtils::calculateBlockFloorHeight finds no floor.
     * When all tries fail, the rider goes to its Body attach point (GetAttachPositionUtility::getAttachPosition),
     * plus its height offset, plus 0.001 on Y.
     */
    private static RemovedVehicleExit removedVehicleExit(final BoarPlayer player, final VehicleData vehicle, final EntityCache entity) {
        final var current = entity.getCurrent();
        if (current == null || vehicle.ticks == 0 || VehicleTicker.clientSimulates(player, vehicle)
                || entity.hasFlag(EntityFlag.DOES_SERVER_AUTH_ONLY_DISMOUNT) || current.getPos().distanceTo(current.getPrevPos()) != 0) {
            return null;
        }
        final float y = current.getPos().y + entity.getYOffset();
        final int cellX = (int) ((float) (int) current.getPos().x + 0.5F), cellY = (int) y, cellZ = (int) ((float) (int) current.getPos().z + 0.5F);
        for (int dy = -1; dy <= 2; dy++) {
            if (!knownAir(player, cellX, cellY + dy, cellZ)) {
                return null;
            }
        }
        final float riderOffset = player.getPlayerYOffset();
        final float bodyY = player.nativeOriginY - riderOffset + player.dimensions.height() * 0.5F;
        final float actorY = riderOffset + bodyY + 0.001F;
        return new RemovedVehicleExit(new Vec3(player.stateVector.position.x, actorY - riderOffset, player.stateVector.position.z), actorY);
    }

    private static boolean knownAir(final BoarPlayer player, final int x, final int y, final int z) {
        for (int layer = 0; layer <= 1; layer++) {
            final OptionalInt raw = player.compensatedWorld.getKnownMappedRawBlockAt(x, y, z, layer);
            if (raw.isEmpty() || !BoarBlockState.create(player.fromRawBlockId(raw.getAsInt()), Vector3i.from(x, y, z), layer).isAir()) {
                return false;
            }
        }
        return true;
    }

    // An ordinary move (not a teleport or forced move) of this boat while the player is its first passenger.
    // Also true after an earlier ack in the same list ended that ride (afterRideClearedInList, set by LatencyUtil for the boat at the list start).
    private static boolean ordinaryMoveOfPlayerBoat(final BoarPlayer player, final VehicleData vehicle, final EntityCache entity,
            final boolean ordinaryActorMove, final EntityCache boat, final boolean afterRideClearedInList) {
        return ordinaryActorMove && boat == entity && (afterRideClearedInList || VehicleData.isFirstPassengerOfBoat(player, vehicle, entity));
    }

    public static void applyEntityInterpolate(final BoarPlayer player, final EntityInterpolateAck ack) {
        final EntityCache entity = player.compensatedWorld.getEntity(ack.entity().getRuntimeId());
        if (entity != null && (ack.boat() == null || ack.boat() == entity)) {
            final VehicleData vehicle = player.getVehicleData();
            if (ack.teleport() && vehicle != null && vehicle.mountedEntity == entity) {
                vehicle.boatTakeover = null;
            }
            final boolean playerBoatMove = ordinaryMoveOfPlayerBoat(player, vehicle, entity, ack.ordinaryActorMove(), ack.boat(), ack.afterRideClearedInList());
            boolean lerp = ack.lerp();
            Float posX = ack.posX(), posY = ack.posY(), posZ = ack.posZ();
            if (ack.fromMoveActorPacket()) {
                // Fill in axes the packet left out, using the last acknowledged position. Do this even if an old lerp target survived a snap.
                final Vec3 destination = entity.getAcknowledgedPositionTarget();
                if (posX != null) {
                    destination.x = posX;
                }
                if (posY != null) {
                    destination.y = posY;
                }
                if (posZ != null) {
                    destination.z = posZ;
                }
                posX = destination.x;
                posY = destination.y;
                posZ = destination.z;
                // Standard non-player actors have a predicted movement component, so they skip the client's snap fallback.
                final boolean playerActor = entity.getType() != null && entity.getType().is(EntityTypes.PLAYER);
                lerp = !playerActor || ack.lerp() && !(ack.teleport() && entity.getCurrent().getPos().squaredDistanceTo(destination) >= .25F);
                // Not handled yet: player differences that depend on chunks. For now, ack.lerp keeps the choice made when the packet was sent.
            }
            // The client keeps the last server packet to decode deltas (changes from the last position).
            // But it ignores ordinary moves while it controls the boat itself.
            entity.interpolate(posX, posY, posZ, lerp, !playerBoatMove);
            if (vehicle != null && vehicle.followerDeathAuthorized && entity == vehicle.mountedEntity && vehicle.followerDeathPosition != null
                    && vehicle.followerDeathPosition.distanceTo(entity.getAcknowledgedPositionTarget()) != 0) {
                // Keep this set, even if another position packet moves the actor back to the death position in the same batch.
                vehicle.followerDeathPositionChanged = true;
            }
            // These fields keep the server rotation the client acknowledged. The rotation of the driven actor lives in VehicleData.
            entity.applyRotation(ack.pitch(), ack.yaw(), ack.headYaw());
            if (ack.fromMoveActorPacket() && ack.horse() == entity && vehicle != null && vehicle.matchesForcedHorseEntity(entity)) {
                if (ack.forceCompletion()) {
                    vehicle.horseForcedCompletionSeen = true;
                    vehicle.horseForcedMove = null;
                    player.getMovementTrace().log("horse forced move: declined force-completion for this ride");
                } else if (ack.forceMoveLocal() && !ack.teleport()) {
                    vehicle.horseForcedMove = null;
                    player.getMovementTrace().log("horse forced move: declined non-teleport local move");
                } else if (ack.teleport()) {
                    if (vehicle.horseForcedCompletionSeen || vehicle.ticks <= 0 || !VehicleTicker.clientSimulates(player, vehicle)
                            || !entity.hasFirstPlayerPassenger(player.uniqueEntityId)) {
                        vehicle.horseForcedMove = null;
                        player.getMovementTrace().log("horse forced move: declined control, mount phase or completion");
                    } else {
                        vehicle.horseForcedMove = new VehicleData.HorseForcedMove(entity.getAcknowledgedPositionTarget().clone(), entity.getYaw(),
                                ack.onGround());
                    }
                }
            }
            if (!playerBoatMove && ack.boat() == entity && lerp && entity.isLocallySimulatedBoat()) {
                // A direct replacement sets position and rotation together.
                // This old boat path does not copy the client's force-completion queued-target branch.
                entity.setPendingServerAngles(new EntityCache.ServerAngles(entity.getPitch(), entity.getYaw(), entity.getHeadYaw()));
            }
            // The server's ground flag for the ack's own horse, still cached under its runtime ID. A teleport or force move sets it directly.
            if (ack.fromMoveActorPacket() && ack.horse() == entity) {
                entity.getHorseGround().serverMove(ack.onGround(), ack.teleport() || ack.forceMoveLocal());
            }
        }
    }

    // A server move of an actor that is not a player. Its PredictedMovementComponent takes the move, with the input the client's answer came after.
    public static void applyFollowerMove(final BoarPlayer player, final FollowerMoveAck ack) {
        final EntityCache cache = player.compensatedWorld.getEntity(ack.entity().getRuntimeId());
        if (cache == null || ack.boat() != null && ack.boat() != cache) {
            return;
        }
        if (cache == ack.entity()) {
            if (cache.getPredictedMovement() == null) {
                cache.setPredictedMovement(new PredictedMovementComponent(ack.sentNs(), ack.x(), ack.y(), ack.z(), ack.yaw()));
            }
            cache.getPredictedMovement().addMove(ack.sentNs(), player.tick, ack.x(), ack.y(), ack.z(), ack.yaw(),
                    ack.onGround(), ack.teleport());
        }
        if (keepsHistory(cache)) {
            applyVehicleMove(player, cache, ack);
        }
    }

    // A vehicle the server drives also feeds FollowerHistory (the best guess) and its FollowerEnvelope (the set limit of the vehicle checks).
    // The history stamp is estimatedHandleNs, our guess of when the client handled the packet: max(list sent, last input), moved later toward the reply in replies-alone mode.
    private static void applyVehicleMove(final BoarPlayer player, final EntityCache cache, final FollowerMoveAck ack) {
        final VehicleData vehicle = player.getVehicleData();
        if (ordinaryMoveOfPlayerBoat(player, vehicle, cache, ack.ordinaryActorMove(), ack.boat(), ack.afterRideClearedInList())) {
            return;
        }

        cache.setActorOnGround(ack.onGround());

        final LatencyUtil latency = player.getLatencyUtil();
        final long now = latency.estimatedHandleNs();
        if (cache.getFollowerHistory() == null) {
            cache.setFollowerHistory(new FollowerHistory(now, ack.x(), ack.y(), ack.z(), ack.pitch(), ack.yaw(), player.followerArrivalClock));
        }
        if (ack.addedActor()) {
            cache.setActorPitch(ack.pitch());
            cache.setActorYaw(ack.yaw());
            cache.setActorHeadYaw(ack.headYaw());
        }
        // The client's "predicted" bit stays set until its first tick without control. Moves in that gap use the ordinary lerp.
        if (cache.getVehicleType() == VehicleType.BOAT && cache.getFollowerHistory().isLocallyPredicted()) {
            cache.setPendingServerAngles(new EntityCache.ServerAngles(ack.pitch(), ack.yaw(), ack.headYaw()));
            return;
        }
        cache.getFollowerHistory().addMove(now, latency.estimatedEarlyHandleNs(), latency.acknowledgmentGroup(), ack.sentNs(), latency.acknowledgmentReplyNs(),
                ack.x(), ack.y(), ack.z(), ack.pitch(), ack.yaw(), ack.onGround(), ack.addedActor());
    }

    public static void applyFollowerMotion(final BoarPlayer player, final FollowerMotionAck ack) {
        final EntityCache cache = player.compensatedWorld.getEntity(ack.entity().getRuntimeId());
        // ack.entity() is never null (ServerEntityPackets only builds this ack for a non-null entity), so this also rejects a null cache.
        if (cache == ack.entity() && cache.getPredictedMovement() != null) {
            cache.getPredictedMovement().addMotion(ack.sentNs(), player.tick, ack.onGround());
        }
        if (cache != ack.entity() || cache.getFollowerHistory() == null || cache.getFollowerHistory().isLocallyPredicted()) {
            return;
        }

        final LatencyUtil latency = player.getLatencyUtil();
        final long now = latency.estimatedHandleNs();
        cache.getFollowerHistory().addMotion(now, latency.estimatedEarlyHandleNs(), latency.acknowledgmentGroup(), ack.sentNs(), latency.acknowledgmentReplyNs(),
                ack.onGround());
    }

    public static void applyVehicleMotion(final BoarPlayer player, final VehicleMotionAck ack) {
        if (player.compensatedWorld.getEntity(ack.entity().getRuntimeId()) == ack.entity()) {
            ack.entity().setAcknowledgedMotion(ack.motion().clone());
            ack.entity().setAcknowledgedMotionTick(player.tick);
            if (ack.entity().getVehicleType() == VehicleType.BOAT && MathUtil.finite(ack.motion())) {
                ack.entity().setBoatVelocity(ack.motion().clone());
            }
        }
    }

}
