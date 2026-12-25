package ac.boar.anticheat.packets.other;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.PassengerLinkAck;
import ac.boar.anticheat.ack.types.VehicleClearAck;
import ac.boar.anticheat.ack.types.VehicleSetAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.BoatTakeoverTransition;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.vehicle.ExitVehicleSystem;
import ac.boar.anticheat.prediction.vehicle.FollowerHistory;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.packet.InteractPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerListPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;

public class VehiclePackets {
    public static void onInteract(final BoarPlayer player, final BoarPacketContext context, final InteractPacket packet) {
        if (packet.getAction() == InteractPacket.Action.LEAVE_VEHICLE) {
            if (player.staticSeat != null) {
                player.staticSeat.leaveRequested = true;
            }
            final VehicleData vehicle = player.getVehicleData();
            ExitVehicleSystem.leave(player, packet.getMousePosition());
            // From a vehicle that only the server dismounts the client does not get off: it sends this request and rides on (ClientInteractStopRidingServerAuthSystem 105114f14).
            if (vehicle != null && !vehicle.onlyServerDismounts()) {
                vehicle.pendingLeave = true;
                vehicle.pendingLeaveNs = System.nanoTime();
                player.horseJumpInput.localDismount();
                EntityCache horse = player.compensatedWorld.getEntity(vehicle.vehicleRuntimeId);
                if (horse != null && horse.getVehicleType() == VehicleType.HORSE) {
                    horse.getHorseGround().localLeave();
                }
            }
        }
    }

    // A link can name a player whose entity is not spawned yet. The player list tells us it is a player.
    public static void onPlayerList(final BoarPlayer player, final BoarPacketContext context, final PlayerListPacket packet) {
        for (final PlayerListPacket.Entry entry : packet.getEntries()) {
            // From protocol 2168 each entry has its own action, and the packet has none.
            final PlayerListPacket.Action action = entry.getAction() != null ? entry.getAction() : packet.getAction();
            if (action == PlayerListPacket.Action.ADD) {
                player.listedPlayers.put(entry.getUuid(), entry.getEntityId());
            } else {
                player.listedPlayers.remove(entry.getUuid());
            }
        }
    }

    public static void onLink(final BoarPlayer player, final BoarPacketContext context, final SetEntityLinkPacket packet) {
        if (packet.getEntityLink() != null) {
            link(player, packet.getEntityLink());
        }
    }

    public static void link(final BoarPlayer player, final EntityLinkData link) {
        followServerRide(player, link);
        if (player.staticSeatTracker.link(player, link)) {
            return;
        }

        // Both ids in the link are unique ids.
        long vehicleUniqueId = link.getFrom();
        long riderUniqueId = link.getTo();

        final EntityCache cache = player.compensatedWorld.getTrackedEntityByUniqueId(vehicleUniqueId);
        // Every link, ours or not, changes the passenger order, which decides who steers. Other players also ride vehicles that Boar does not track, such as a static seat.
        player.queueAcknowledgment(new PassengerLinkAck(vehicleUniqueId, cache, riderUniqueId, link.getType() == EntityLinkData.Type.REMOVE, link.getVehicleAngularVelocity()));

        if (riderUniqueId != player.uniqueEntityId || cache == null) {
            return;
        }

        if (link.getType() == EntityLinkData.Type.REMOVE) {
            // A dismount teleport, if any, was sent during this ride, before the link was removed.
            final VehicleData vehicle = player.getVehicleData();
            player.queueAcknowledgment(new VehicleClearAck(vehicleUniqueId, vehicle == null ? null : player.getTeleportUtil().getLastTeleportSince(vehicle.mountTick), link.isImmediate(), link.isRiderInitiated()));
            return;
        }

        player.queueAcknowledgment(new VehicleSetAck(cache.getRuntimeId(), vehicleUniqueId, player.tick, System.nanoTime()));
    }

    private static void followServerRide(final BoarPlayer player, final EntityLinkData link) {
        if (link.getTo() != player.uniqueEntityId) {
            return;
        }
        if (link.getType() != EntityLinkData.Type.REMOVE) {
            player.serverVehicleId = link.getFrom();
        } else if (player.serverVehicleId != null && player.serverVehicleId == link.getFrom()) {
            player.serverVehicleId = null;
        }
    }

    // Ends the ride and applies its dismount teleport, if there is one. Without it, the rider stays on its seat until the client looks for its exit.
    // immediate, riderInitiated: the bits of the link's removal. A rider that loses its vehicle in another way is off as by the immediate bit.
    // Callers reset the jump input first. Each caller has its own rule for that.
    public static void endRide(final BoarPlayer player, final VehicleData vehicle, final TeleportData lastTeleport, final boolean immediate, final boolean riderInitiated) {
        final ExitVehicleSystem.Exit onSeat = ExitVehicleSystem.onSeat(player, vehicle);
        final ExitVehicleSystem.Search search = exitSearch(player, vehicle);
        player.setVehicleData(null);
        player.pendingExit = null;
        player.boxFromPosition = true;
        // Behind a link in the same batch the client stands on the seat for one more input, so its speed from before the ride does not move it in that one (measured on a real client).
        if (vehicle.seatedAtLink) {
            player.clearMovementForImmobileInput();
        }

        // A teleport accepted while riding only counts if it is the one the server sent right before the dismount.
        final TeleportData accepted = player.getTeleportUtil().takeAcceptedTeleport();
        final TeleportData candidate = accepted != null ? accepted : vehicle.parkedTeleport;
        if (candidate != null && candidate == lastTeleport) {
            player.getTeleportUtil().apply(candidate);
        } else if (onSeat != null) {
            player.drawnMove = onSeat.drawnMove();
            player.pendingExit = search == null ? null : new ExitVehicleSystem.PendingExit(vehicle.mountedEntity, search, immediate, riderInitiated);
            player.getMovementTrace().log("ride: the server ended it with the rider on its seat, " + onSeat);
        }
    }

    // What the client searches the rider's place from at the end of this ride. Null when it looks for none, or when Boar does not know the place.
    public static ExitVehicleSystem.Search exitSearch(final BoarPlayer player, final VehicleData vehicle) {
        final EntityCache mount = vehicle.mountedEntity;
        // The client looks for no place for a rider of a vehicle that only the server dismounts (DoesServerAuthOnlyDismountFlagComponent).
        if (vehicle.riderSeat == null || mount == null || vehicle.onlyServerDismounts()) {
            return null;
        }
        // The place that the client searches from, and the vehicle's move in its last tick
        final Vec3 actor, move;
        final float yaw;
        final FollowerHistory history = mount.getFollowerHistory();
        if (vehicle.boarSimulatesRide) {
            final Vec3 position = vehicle.body.position();
            actor = position.up(mount.getYOffset());
            move = position.subtract(vehicle.ticks == 0 ? vehicle.position : vehicle.prevPosition);
            yaw = vehicle.actorRotation.yaw;
        } else if (history != null && (history.tickedAt(player.tick) || history.tickedLast(player.tick))) {
            // A rider that gets off by itself is placed before this input ticks the histories.
            // The client shows the vehicle on its way to this place, but searches from the place itself. As the vehicle's last move it takes the way from the drawn place to here.
            actor = history.target();
            move = actor.subtract(new Vec3(history.renderX(), history.renderY(), history.renderZ()));
            yaw = history.targetYaw();
        } else if (mount.getCurrent() != null) {
            actor = mount.getCurrent().getPos().up(mount.getYOffset());
            move = mount.getCurrent().getPos().subtract(mount.getCurrent().getPrevPos());
            yaw = mount.getYaw();
        } else {
            return null;
        }
        return new ExitVehicleSystem.Search(actor, MathUtil.seatPosition(actor, yaw, player.seatOffset), ExitVehicleSystem.onSeat(player, vehicle), move);
    }

    public static void applyPassengerLink(final BoarPlayer player, final PassengerLinkAck ack) {
        // The client runs a link in its next tick (ActorLinkSystem 10506da90), when it also has a rider that spawns later in the same batch.
        final EntityCache rider = player.compensatedWorld.getTrackedEntityByUniqueId(ack.riderUniqueId());
        if (rider != null) {
            if (ack.remove()) {
                rider.leaveVehicle(ack.vehicleUniqueId());
            } else {
                rider.setVehicleUniqueId(ack.vehicleUniqueId());
            }
        }

        final EntityCache cache = ack.vehicle();
        if (cache == null || player.compensatedWorld.getEntity(cache.getRuntimeId()) != cache) {
            return;
        }

        if (ack.remove()) {
            cache.removePassenger(ack.riderUniqueId());
        } else {
            final boolean newRider = cache.addPassenger(ack.riderUniqueId(), player.isPlayerEntity(ack.riderUniqueId()));
            if (newRider && cache.getVehicleType() == VehicleType.BOAT && Float.isFinite(ack.angularVelocity())) {
                cache.setBoatAngularVelocity(ack.angularVelocity());
                // The client also gives the boat it drives this angular velocity when another rider gets on.
                // In-game testing showed the driver's next turn step was this tick's torque on a zero angular velocity, not the old turn speed.
                // Only tested for a rider getting on.
                final VehicleData ride = player.getVehicleData();
                if (ride != null && ride.vehicleRuntimeId == cache.getRuntimeId() && ride.driver && ride.type == VehicleType.BOAT
                        && ack.riderUniqueId() != player.uniqueEntityId) {
                    ride.yawVelocity = ack.angularVelocity();
                }
            }
        }

        cache.getHorseGround().controlTransition();
        // A back seat rider moves to the front when the rider in front leaves, without a new link. Not for the player's own removal: a driver change restarts the tick count, and the exit needs the vehicle's last move.
        if (!ack.remove() || ack.riderUniqueId() != player.uniqueEntityId) {
            updateDriver(player, cache);
        }
    }

    public static void updateDriver(BoarPlayer player, EntityCache cache) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.vehicleRuntimeId != cache.getRuntimeId()) {
            return;
        }

        final boolean driver = cache.isControlledBy(player.uniqueEntityId);
        if (driver != vehicle.driver) {
            // If the player left on their own, the client already reset the rider state, and the link removal only confirms it.
            // Only a seat change we did not expect clears the saved jump input.
            if (!vehicle.pendingLeave || driver) {
                player.horseJumpInput.invalidate();
            }
            vehicle.invalidateHorseJump();
            vehicle.driver = driver;
            vehicle.boatTakeover = BoatTakeoverTransition.arm(player, vehicle, cache);
            vehicle.invalidateHorseStand();
            final boolean boatDriver = driver && vehicle.type == VehicleType.BOAT;
            vehicle.awaitingBoatFormatInput = boatDriver;
            if (boatDriver) {
                // Use ACK order, not input ticks, to tell the old passenger teleport from one accepted after the player became driver.
                // An input may not have parked it yet.
                final TeleportData accepted = player.getTeleportUtil().takeAcceptedTeleport();
                if (accepted != null) {
                    vehicle.parkedTeleport = accepted;
                }
                vehicle.preDriverSwitchTeleport = vehicle.parkedTeleport;
            }
            vehicle.armDriverSwitchTick(vehicle.awaitingBoatFormatInput);
            // The client switches between steering the vehicle and following it: start the other way like a mount.
            vehicle.ticks = 0;
            // The tick counter starts again, so state that is kept across ticks of the old way must go too.
            vehicle.setMobJumping(false);
            vehicle.serverMotionActive = false;
        }
    }

    public static void applyVehicleClear(final BoarPlayer player, final VehicleClearAck ack) {
        final VehicleData vehicle = player.getVehicleData();
        // We already ended this ride when the client left with the dismount teleport. ActorLinkSystem (10506da90) ends a ride only for the vehicle the rider is on.
        if (vehicle == null || vehicle.vehicleUniqueId != ack.vehicleUniqueId()) {
            return;
        }
        vehicle.invalidateJumpInputUnlessLeaving(player);
        // Without the rider-initiated or the immediate bit, Actor::stopRiding (0x108cd32c4) gives the rider no exit flag, as with Geyser's link removal, and the rider stays where its last tick seated it, also when it drove the vehicle.
        endRide(player, vehicle, ack.lastTeleport(), ack.immediate(), ack.riderInitiated());
    }

    public static void applyVehicleSet(final BoarPlayer player, final VehicleSetAck ack) {
        final EntityCache cache = player.compensatedWorld.getEntity(ack.vehicleRuntimeId());
        // This acknowledged link replaces the older static seat (staticSeat). Clear it even if the vehicle is not in the cache.
        // Otherwise the static seat stays active while this link starts a ride for a player who was not seated.
        player.staticSeat = null;
        final VehicleData current = player.getVehicleData();
        // A repeat link to the same actor does not restart the ride. A change in passenger order updates control elsewhere.
        if (current != null && current.vehicleRuntimeId == ack.vehicleRuntimeId() && current.vehicleUniqueId == ack.vehicleUniqueId() && cache != null
                && current.mountedEntity == cache) {
            // The server sent this link after it got our leave request, so it refused the leave.
            // A link sent before the request says nothing about the leave.
            if (current.pendingLeave && ack.sentNs() - current.pendingLeaveNs > 0) {
                current.pendingLeave = false;
                cache.getHorseGround().remount();
                Boar.debug(player.getSession().name() + ": [movement-debug] ride: leave refused, the server linked the same vehicle again runtime="
                        + ack.vehicleRuntimeId(), Boar.DebugMessage.INFO);
            }
            return;
        }

        if (current != null) {
            player.horseJumpInput.invalidate();
        }
        if (cache != null) {
            // A link after the client got off by itself starts a new ride here, like the client's own new mount.
            cache.getHorseGround().remount();
        }
        final VehicleData data = new VehicleData(player);
        data.vehicleRuntimeId = ack.vehicleRuntimeId();
        data.vehicleUniqueId = ack.vehicleUniqueId();
        data.mountedEntity = cache;
        data.mountTick = ack.sentTick();
        // The client does not forget a held jump key at the link, so letting it go on a horse is a jump.
        data.jumping = player.input.has(PlayerAuthInputData.JUMPING);

        if (cache != null) {
            data.type = cache.getVehicleType();
            data.driver = cache.isControlledBy(player.uniqueEntityId);
            data.lastKnownEntity = cache;
        } else {
            // The vehicle's removal was acked before this link. Filled in if an actor with the same IDs arrives (attachLateVehicle).
            Boar.debug(player.getSession().name() + ": [movement-debug] ride: mounted after the vehicle's removal was acked, runtime="
                    + ack.vehicleRuntimeId(), Boar.DebugMessage.INFO);
        }

        final Vec3 feetBefore = PositionPassenger.feet(player).clone();
        final boolean waterBefore = player.hasWaterFlag();
        player.setVehicleData(data);
        // LocalPlayer::startRiding (1037c1f20) stops a flight in the base layer. Without the actor the client rides nothing and flies on.
        if (cache != null) {
            player.abilities.setBase(Ability.FLYING, false);
            // The client runs the link in its next tick (ActorLinkSystem, 0x10506da90), where Actor::addPassenger (0x108cd0a34) seats the rider through positionPassenger (0x108ccf82c), as on every tick of the ride.
            PositionPassenger.holdOnShownVehicle(player, cache);
            data.riderPrevFeet = feetBefore;
            data.waterFlagBeforeLink = waterBefore;
            data.seatedAtLink = true;
        }
        data.boatTakeover = BoatTakeoverTransition.arm(player, data, cache);
    }
}
