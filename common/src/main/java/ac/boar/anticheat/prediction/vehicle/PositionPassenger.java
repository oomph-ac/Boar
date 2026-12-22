package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;

// Seats the rider as the client does on every tick of a ride, and gives the rider's own feet and eyes.
public final class PositionPassenger {
    private PositionPassenger() {
    }

    // The seat is the vehicle's render position plus SEAT_OFFSET turned by its render yaw (VehicleClientPositionPassenger::setPositionRequestSystem, 0x105ab51a4), and the
    // rider's box has its feet the player's Y offset under the seat (ActorSetPosSystemImpl::_tickActorUpdatePositionAndAABBSystem2, 0x10505c6f4).
    // actor: the vehicle's position with its own Y offset, as at the start of the tick. Returns the seat.
    public static Vec3 seat(final BoarPlayer player, final Vec3 actor, final float yaw) {
        final VehicleData vehicle = player.getVehicleData();
        final Vec3 seat = rear(vehicle, actor, yaw, MathUtil.seatPosition(actor, yaw, player.seatOffset));
        vehicle.riderSeat = seat;
        player.setBoundingBox(feet(player));
        player.inBlockState = null;
        return seat;
    }

    // A rearing horse puts its rider at its own X and Z moved back along its yaw, and lifts the seat, by its stand amount (StandingVehiclePostPositionPassengerSystem::_impl, 0x104c79e50).
    private static Vec3 rear(final VehicleData vehicle, final Vec3 actor, final float yaw, final Vec3 seat) {
        final float stand = vehicle.horseStand;
        if (stand <= 0) {
            return seat;
        }
        final float index = yaw * MathUtil.DEGREE_TO_RAD * 10430.378F;
        final float lean = stand * 0.7F;
        return new Vec3(actor.x + MathUtil.sin(index) * lean, seat.y + stand * 0.15F, actor.z - lean * MathUtil.sin(index + 16384.0F));
    }

    // Puts player.stateVector at the seat in the form it has on foot, as the client keeps a rider: feet under the seat and the native Y at the seat.
    // For a ride whose vehicle body Boar does not simulate.
    public static void hold(final BoarPlayer player, final Vec3 seat) {
        player.getVehicleData().setBodyIsVehicle(false);
        player.setPos(under(player, seat));
        player.nativeOriginY = seat.y;
    }

    // Holds the rider on the vehicle as the client shows it: its render pose if its follower history ticked in this input (a history that stopped ticking far away
    // holds an old pose), else its tracked pose before its last move. Returns the yaw used.
    public static float holdOnShownVehicle(final BoarPlayer player, final EntityCache cache) {
        final FollowerHistory history = cache.getFollowerHistory();
        final boolean rendered = history != null && history.tickedAt(player.tick);
        final Vec3 actor = rendered
                ? new Vec3(history.renderX(), history.renderY(), history.renderZ())
                : cache.getCurrent().getPrevPos().add(0, cache.getYOffset(), 0);
        final float yaw = rendered ? history.renderYaw() : cache.getYaw();
        hold(player, seat(player, actor, yaw));
        return yaw;
    }

    // Where the player's box stands: under the seat once the ride has seated the rider, else at the position.
    public static Vec3 feet(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.riderSeat == null) {
            return player.stateVector.position;
        }
        return under(player, vehicle.riderSeat);
    }

    // As feet, one input earlier.
    public static Vec3 prevFeet(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.riderSeat == null) {
            return player.stateVector.prevPosition;
        }
        return vehicle.riderPrevFeet == null ? under(player, vehicle.riderSeat) : vehicle.riderPrevFeet;
    }

    // The player's position as the client holds it, at eye level: the seat once the ride seats the rider.
    public static Vec3 eyes(final BoarPlayer player) {
        return feet(player).up(player.getPlayerYOffset());
    }

    private static Vec3 under(final BoarPlayer player, final Vec3 seat) {
        return new Vec3(seat.x, seat.y - player.getPlayerYOffset(), seat.z);
    }
}
