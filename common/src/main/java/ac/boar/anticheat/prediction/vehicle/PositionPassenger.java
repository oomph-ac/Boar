package ac.boar.anticheat.prediction.vehicle;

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
        final Vec3 seat = MathUtil.seatPosition(actor, yaw, player.seatOffset);
        player.getVehicleData().riderSeat = seat;
        player.setBoundingBox(feet(player));
        player.inBlockState = null;
        return seat;
    }

    // Puts player.stateVector at the seat in the form it has on foot, as the client keeps a rider: feet under the seat and the native Y at the seat.
    // For a ride whose vehicle body Boar does not simulate.
    public static void hold(final BoarPlayer player, final Vec3 seat) {
        player.getVehicleData().bodyIsVehicle = false;
        player.setPos(under(player, seat));
        player.nativeOriginY = seat.y;
    }

    // Where the player's box stands: under the seat once the ride has seated the rider, else at the position.
    public static Vec3 feet(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.riderSeat == null) {
            return player.stateVector.position;
        }
        return under(player, vehicle.riderSeat);
    }

    // As feet, one input earlier. In the first seated input, the current seat.
    public static Vec3 prevFeet(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.riderSeat == null) {
            return player.stateVector.prevPosition;
        }
        return under(player, vehicle.riderPrevSeat == null ? vehicle.riderSeat : vehicle.riderPrevSeat);
    }

    // The player's position as the client holds it, at eye level: the seat once the ride seats the rider.
    public static Vec3 eyes(final BoarPlayer player) {
        return feet(player).up(player.getPlayerYOffset());
    }

    private static Vec3 under(final BoarPlayer player, final Vec3 seat) {
        return new Vec3(seat.x, seat.y - player.getPlayerYOffset(), seat.z);
    }
}
