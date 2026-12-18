package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;

// Seats the rider as the client does on every tick of a ride.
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

    // Where the player's box stands: under the seat once the ride has seated the rider, else at the position.
    public static Vec3 feet(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null || vehicle.riderSeat == null) {
            return player.stateVector.position;
        }
        final Vec3 seat = vehicle.riderSeat;
        return new Vec3(seat.x, seat.y - player.getPlayerYOffset(), seat.z);
    }
}
