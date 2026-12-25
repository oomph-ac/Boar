package ac.boar.anticheat.packets.other;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.ActorLinkAck;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.BoatTakeoverTransition;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.vehicle.ExitVehicleSystem;
import ac.boar.anticheat.prediction.vehicle.FollowerHistory;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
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
            player.leaveRequest = new ExitVehicleSystem.LeaveRequest(packet.getRuntimeEntityId(), packet.getMousePosition());
            if (player.getVehicleData() != null) {
                requestLeave(player, player.getVehicleData());
            }
        }
    }

    private static void requestLeave(final BoarPlayer player, final VehicleData vehicle) {
        // From a vehicle that only the server dismounts the client does not get off: it sends this request and rides on (ClientInteractStopRidingServerAuthSystem 105114f14).
        if (vehicle.onlyServerDismounts()) {
            return;
        }
        vehicle.pendingLeave = true;
        vehicle.pendingLeaveNs = System.nanoTime();
        player.horseJumpInput.localDismount();
        if (vehicle.type == VehicleType.HORSE) {
            vehicle.mountedEntity.getHorseGround().localLeave();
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

        player.queueAcknowledgment(new ActorLinkAck(link.getFrom(), link.getTo(), link.getType() == EntityLinkData.Type.REMOVE, link.isImmediate(), link.isRiderInitiated(), link.getVehicleAngularVelocity(), System.nanoTime()));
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

    // Ends the ride and puts the rider where the client does.
    // immediate, riderInitiated: the bits of the link's removal. Without one the client leaves the rider on its seat. A rider that loses its vehicle in another way is off as by the immediate bit.
    // Callers reset the jump input first. Each caller has its own rule for that.
    public static void endRide(final BoarPlayer player, final VehicleData vehicle, final boolean immediate, final boolean riderInitiated) {
        final ExitVehicleSystem.Search search = exitSearch(player, vehicle);
        final ExitVehicleSystem.Exit onSeat = ExitVehicleSystem.onSeat(player, vehicle);
        final ExitVehicleSystem.Exit exit = search == null ? null : ExitVehicleSystem.exit(player, search, immediate, riderInitiated);
        player.setVehicleData(null);
        player.boxFromPosition = true;
        player.drawnMove = onSeat.drawnMove();
        if (exit != null) {
            exit.place(player);
        }
        player.getMovementTrace().log("ride: the server ended it, " + (exit == null ? onSeat : exit));
    }

    // What the client searches the rider's place from at the end of this ride. Null when it looks for none, or when Boar does not know the place.
    public static ExitVehicleSystem.Search exitSearch(final BoarPlayer player, final VehicleData vehicle) {
        final EntityCache mount = vehicle.mountedEntity;
        // The client looks for no place for a rider of a vehicle that only the server dismounts (DoesServerAuthOnlyDismountFlagComponent).
        if (vehicle.onlyServerDismounts()) {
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

    // The client runs a link at the start of its next tick (ActorLinkSystem 10506da90), when it also has an actor that spawns later in the same batch. While it is dead, no input tells Boar of its ticks, so the link runs at once.
    public static void queueLink(final BoarPlayer player, final Runnable link) {
        player.actorLinks.add(link);
        if (player.isDead()) {
            runLinks(player);
        }
    }

    public static void runLinks(final BoarPlayer player) {
        Runnable link;
        while ((link = player.actorLinks.poll()) != null) {
            try {
                link.run();
            } catch (Throwable t) {
                player.fault("actor link", null, t, Fault.Action.STATE_LOST, true);
            }
        }
        player.leaveRequest = null;
    }

    // The client drops a link whose vehicle it does not have.
    public static void applyLink(final BoarPlayer player, final ActorLinkAck ack) {
        final EntityCache rider = player.compensatedWorld.getTrackedEntityByUniqueId(ack.riderUniqueId());
        if (rider != null) {
            if (ack.remove()) {
                rider.leaveVehicle(ack.vehicleUniqueId());
            } else {
                rider.setVehicleUniqueId(ack.vehicleUniqueId());
            }
        }

        final EntityCache cache = player.compensatedWorld.getEntityByUniqueId(ack.vehicleUniqueId());
        if (cache == null) {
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

        if (ack.riderUniqueId() == player.uniqueEntityId) {
            if (ack.remove()) {
                getOff(player, cache, ack);
            } else {
                getOn(player, cache, ack.sentNs());
            }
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
            vehicle.awaitingBoatFormatInput = driver && vehicle.type == VehicleType.BOAT;
            vehicle.armDriverSwitchTick(vehicle.awaitingBoatFormatInput);
            // The client switches between steering the vehicle and following it: start the other way like a mount.
            vehicle.ticks = 0;
            // The tick counter starts again, so state that is kept across ticks of the old way must go too.
            vehicle.setMobJumping(false);
            vehicle.serverMotionActive = false;
        }
    }

    private static void getOff(final BoarPlayer player, final EntityCache vehicle, final ActorLinkAck link) {
        final VehicleData ride = player.getVehicleData();
        // The ride can be over already, by a teleport or because the client got off by itself. The client ends a ride only for the vehicle the rider is on.
        if (ride == null || ride.mountedEntity != vehicle) {
            return;
        }
        ride.invalidateJumpInputUnlessLeaving(player);
        // Without the rider-initiated or the immediate bit, Actor::stopRiding (0x108cd32c4) gives the rider no exit flag, as with Geyser's link removal, and the rider stays where its last tick seated it, also when it drove the vehicle.
        endRide(player, ride, link.immediate(), link.riderInitiated());
    }

    private static void getOn(final BoarPlayer player, final EntityCache vehicle, final long sentNs) {
        player.staticSeat = null;
        final VehicleData current = player.getVehicleData();
        // A repeat link to the same actor does not restart the ride. A change in passenger order updates control elsewhere.
        if (current != null && current.mountedEntity == vehicle) {
            // The server sent this link after it got our leave request, so it refused the leave.
            // A link sent before the request says nothing about the leave.
            if (current.pendingLeave && sentNs - current.pendingLeaveNs > 0) {
                current.pendingLeave = false;
                vehicle.getHorseGround().remount();
                Boar.debug(player.getSession().name() + ": [movement-debug] ride: leave refused, the server linked the same vehicle again runtime="
                        + vehicle.getRuntimeId(), Boar.DebugMessage.INFO);
            }
            return;
        }

        if (current != null) {
            player.horseJumpInput.invalidate();
        }
        // A link after the client got off by itself starts a new ride here, like the client's own new mount.
        vehicle.getHorseGround().remount();
        final VehicleData ride = new VehicleData(player, vehicle);
        // The client does not forget a held jump key at the link, so letting it go on a horse is a jump.
        ride.jumping = player.input.has(PlayerAuthInputData.JUMPING);
        ride.driver = vehicle.isControlledBy(player.uniqueEntityId);

        player.setVehicleData(ride);
        player.linkTick = player.tick;
        // LocalPlayer::startRiding (1037c1f20) stops a flight in the base layer.
        player.abilities.setBase(Ability.FLYING, false);
        // Actor::addPassenger (0x108cd0a34) seats the rider through positionPassenger (0x108ccf82c), as on every tick of the ride. The vehicle has not moved yet in this tick.
        PositionPassenger.holdOnShownVehicle(player, vehicle, player.tick - 1);
        ride.boatTakeover = BoatTakeoverTransition.arm(player, ride, vehicle);
        // The client runs its links at the start of the tick, so it can already have asked to leave this ride.
        if (player.leaveRequest != null && player.leaveRequest.vehicleRuntimeId() == vehicle.getRuntimeId()) {
            requestLeave(player, ride);
        }
    }
}
