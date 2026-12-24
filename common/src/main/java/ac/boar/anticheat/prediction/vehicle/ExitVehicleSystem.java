package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.BlockMappings;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition;

// Where the client puts a rider at the end of its ride (ExitVehicleSystemImpl::_tickExitVehicle 10519c508).
public final class ExitVehicleSystem {
    private ExitVehicleSystem() {
    }

    // The rider's feet, and its origin's Y, which its inputs name. drawnMove: the seat's move in the vehicle's last tick when the rider stays on its seat, else zero.
    public record Exit(Vec3 feet, float originY, Vec3 drawnMove) {
        public void place(final BoarPlayer player) {
            player.setPos(this.feet);
            // The client holds both floats, and one cannot always be had from the other.
            player.nativeOriginY = this.originY;
            player.drawnMove = this.drawnMove;
        }

        // The squared distance from a named origin to the nearest place where the client can have drawn the rider of this exit
        private float squaredDistance(final Vec3 origin) {
            final Vec3 from = new Vec3(this.feet.x, this.originY, this.feet.z);
            return from.add(this.drawnMove.multiply(drawnShare(from, this.drawnMove, origin))).squaredDistanceTo(origin);
        }
    }

    // vehicle: the vehicle's place with its own Y offset, and seat: the rider's origin on it there. onSeat: the rider when no place has a floor and room.
    public record Search(Vec3 vehicle, Vec3 seat, Exit onSeat, Vec3 lastMove) {
    }

    // A ride that the server ended, with the bits of the link's removal
    public record PendingExit(EntityCache vehicle, Search search, boolean immediate, boolean riderInitiated) {
    }

    // The client runs a link's removal in its next tick, so it looks for the place with the blocks it has then. Without a bit it leaves the rider on its seat.
    public static void endPendingExit(final BoarPlayer player) {
        final PendingExit pending = player.pendingExit;
        if (pending != null) {
            place(player, pending.riderInitiated ? beside(player, pending.search) : pending.immediate ? over(player, pending.search) : null);
        }
    }

    // The rider of a vehicle that goes away is off at once, also when the link's removal came before it in the same batch (measured on a real client).
    public static void loseVehicle(final BoarPlayer player, final EntityCache vehicle) {
        final PendingExit pending = player.pendingExit;
        if (pending != null && pending.vehicle == vehicle) {
            place(player, over(player, pending.search));
        }
    }

    // The player can get off by itself in the tick that runs the link's removal, and that comes first. Its request to leave then names the place where it goes.
    // After a removal without a bit the client also sends a request when the player stays on its seat, and that one names the seat (measured on a real client).
    public static void leave(final BoarPlayer player, final Vector3f named) {
        final PendingExit pending = player.pendingExit;
        final Exit exit = pending == null || named == null ? null : beside(player, pending.search);
        if (exit != null && exit.squaredDistance(new Vec3(named)) < pending.search.onSeat.squaredDistance(new Vec3(named))) {
            place(player, exit);
        }
    }

    private static void place(final BoarPlayer player, final Exit exit) {
        player.pendingExit = null;
        if (exit != null && !player.isPassenger()) {
            exit.place(player);
            player.getMovementTrace().log("ride: the client left it, " + exit);
        }
    }

    // A rider that the client leaves on its seat stands where the last frame drew it: anywhere on the seat's last move (Actor::getInterpolatedRidingPosition).
    // Moves the player along it to the place nearest to the claim, after its first tick on foot.
    public static void takeDrawnPlace(final BoarPlayer player) {
        final Vec3 move = player.drawnMove;
        if (move.lengthSquared() > 0) {
            final float share = drawnShare(player.stateVector.position, move, player.claim.position());
            player.setPos(player.stateVector.position.add(move.multiply(share)), false);
            player.getMovementTrace().log("exit: the client drew the rider at " + share + " of the seat's last move " + move);
        }
    }

    // How far along the move from one place the point nearest to another is, from 0 to 1
    private static float drawnShare(final Vec3 from, final Vec3 move, final Vec3 to) {
        final Vec3 left = to.subtract(from);
        return move.lengthSquared() > 0 ? MathUtil.clamp((left.x * move.x + left.y * move.y + left.z * move.z) / move.lengthSquared(), 0, 1) : 0;
    }

    // The rider on its last seat. Null when the ride never seated it, or when Boar does not know the vehicle.
    public static Exit onSeat(final BoarPlayer player, final VehicleData vehicle) {
        final Vec3 seat = vehicle.riderSeat;
        final EntityCache cache = vehicle.mountedEntity;
        if (seat == null || cache == null) {
            return null;
        }
        final FollowerHistory history = cache.getFollowerHistory();
        final Vec3 move;
        if (vehicle.boarSimulatesRide) {
            move = MathUtil.seatPosition(vehicle.body.position().up(cache.getYOffset()), vehicle.actorRotation.yaw, player.seatOffset).subtract(seat);
        } else if (history != null) {
            move = MathUtil.seatPosition(new Vec3(history.x(), history.y(), history.z()), history.yaw(), player.seatOffset)
                    .subtract(MathUtil.seatPosition(new Vec3(history.renderX(), history.renderY(), history.renderZ()), history.renderYaw(), player.seatOffset));
        } else {
            move = Vec3.ZERO;
        }
        return new Exit(PositionPassenger.feet(player), seat.y, move);
    }

    // For a rider that leaves: the 8 places around the vehicle, then the same ones a block higher, then a block lower (VehicleUtils::testPosFollowingEjectPattern 1089fc160). The first is to the right of the vehicle's last move, or north of a vehicle that stood still.
    // Null when Boar does not know a block that the client looks at.
    public static Exit beside(final BoarPlayer player, final Search search) {
        final Vec3 lastMove = search.lastMove;
        final boolean still = lastMove.x * lastMove.x + lastMove.z * lastMove.z <= 9.801E-5F, alongX = Math.abs(lastMove.x) > Math.abs(lastMove.z);
        final int x = still ? -1 : alongX ? (int) Math.signum(lastMove.x) : 0, z = still || alongX ? 0 : (int) Math.signum(lastMove.z);
        return find(player, search, new int[]{0, 1, -1}, new int[][]{{-z, x}, {z, -x}, {-z - x, x - z}, {z - x, -x - z}, {x - z, x + z}, {x + z, z - x}, {-x, -z}, {x, z}});
    }

    // For a rider whose vehicle goes away: the vehicle's place, then one and two blocks higher (VehicleUtils::testPosFollowingLegacyActorPattern 1089fc7ac).
    public static Exit over(final BoarPlayer player, final Search search) {
        return find(player, search, new int[]{0, 1, 2}, new int[][]{{0, 0}});
    }

    private static Exit find(final BoarPlayer player, final Search search, final int[] heights, final int[][] directions) {
        final Vec3 vehicle = search.vehicle, seat = search.seat;
        final Exit onSeat = search.onSeat;
        final Box box = player.dimensions.getBoxAt(seat.up(-player.getPlayerYOffset()));
        final float width = Math.min(box.maxX - box.minX, 1F), height = box.maxY - box.minY;
        if (!MathUtil.finite(vehicle) || !MathUtil.finite(seat) || !Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0 || height > 8) {
            return null;
        }
        final int vehicleX = (int) Math.floor(vehicle.x), vehicleY = (int) Math.floor(vehicle.y), vehicleZ = (int) Math.floor(vehicle.z);
        if (Math.abs((double) vehicleX) > 30000000 || Math.abs((double) vehicleZ) > 30000000) {
            return null;
        }
        if (vehicleY < player.compensatedWorld.getMinY() + 2 || vehicleY + height + 3 >= player.compensatedWorld.getHeightY()) {
            return null;
        }
        final float centerX = (float) vehicleX + .5F, centerZ = (float) vehicleZ + .5F;
        try (final var reads = player.compensatedWorld.trackBlockReads()) {
            for (int up : heights) {
                for (int[] direction : directions) {
                    final int x = vehicleX + direction[0], y = vehicleY + up, z = vehicleZ + direction[1];
                    final Float floor = floorHeight(player, x, y, z);
                    if (floor == null) {
                        return null;
                    }
                    if (Float.isNaN(floor)) {
                        continue;
                    }
                    final float cx = centerX + direction[0], cz = centerZ + direction[1];
                    final float bottom = (float) y + floor;
                    final Box probe = new Box(cx - width / 2F, bottom, cz - width / 2F, cx + width / 2F, bottom + height, cz + width / 2F);
                    final Boolean clear = clear(player, probe);
                    if (clear == null) {
                        return null;
                    }
                    if (!clear) {
                        continue;
                    }
                    if (!reads.known()) {
                        return null;
                    }
                    // Add in the client's order. It looks at the middle of the block but keeps the seat's own X and Z.
                    float originY = seat.y + ((float) vehicleY - box.minY);
                    originY = originY + floor;
                    originY = originY + up;
                    return exit(player, seat.x + direction[0], originY + .001F, seat.z + direction[1], Vec3.ZERO);
                }
            }
            if (!reads.known()) {
                return null;
            }
        }
        // No place has a floor and room: the rider's origin goes to the middle of its box plus its own offset.
        final Box own = player.dimensions.getBoxAt(onSeat.feet);
        return exit(player, own.minX + (own.maxX - own.minX) * .5F, (player.getPlayerYOffset() + (own.minY + height * .5F)) + .001F, own.minZ + (own.maxZ - own.minZ) * .5F, onSeat.drawnMove);
    }

    public static Exit exit(final BoarPlayer player, final float x, final float originY, final float z, final Vec3 drawnMove) {
        return new Exit(new Vec3(x, originY - player.getPlayerYOffset(), z), originY, drawnMove);
    }

    private static Float floorHeight(BoarPlayer player, int x, int y, int z) {
        final BoarBlockState current = knownState(player, x, y, z);
        if (current == null) {
            return null;
        }
        final Box shape = current.collisionShape(player, Vector3i.from(x, y, z));
        if (shape != null) {
            final float top = shape.maxY - (float) y;
            // The client takes a partial floor in the current block before it checks if the block is passable.
            if (top < 1F) {
                return top;
            }
            final Boolean passable = passable(current, player);
            if (passable == null) {
                return null;
            }
            if (!passable) {
                return Float.NaN;
            }
        }
        final BoarBlockState below = knownState(player, x, y - 1, z);
        if (below == null) {
            return null;
        }
        final Box support = below.collisionShape(player, Vector3i.from(x, y - 1, z));
        if (support == null) {
            return Float.NaN;
        }
        final float top = support.maxY - (float) y;
        if (top < 0F) {
            return Float.NaN;
        }
        final Boolean passable = passable(below, player);
        return passable == null ? null : passable ? Float.NaN : top;
    }

    private static Boolean clear(BoarPlayer player, Box box) {
        // The client checks only the cells from floor(min) to floor(max). Overlap must be strict (touching does not count).
        for (int x = (int) Math.floor(box.minX); x <= (int) Math.floor(box.maxX); x++) {
            for (int y = (int) Math.floor(box.minY); y <= (int) Math.floor(box.maxY); y++) {
                for (int z = (int) Math.floor(box.minZ); z <= (int) Math.floor(box.maxZ); z++) {
                    final BoarBlockState state = knownState(player, x, y, z);
                    if (state == null) {
                        return null;
                    }
                    final Box shape = state.collisionShape(player, Vector3i.from(x, y, z));
                    // In the client check, passability matters only if the shapes really overlap.
                    if (shape != null && shape.intersects(box)) {
                        final Boolean passable = passable(state, player);
                        if (passable == null) {
                            return null;
                        }
                        if (!passable) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static BoarBlockState knownState(BoarPlayer player, int x, int y, int z) {
        return player.compensatedWorld.getKnownMappedRawBlockAt(x, y, z, 0).isEmpty() ? null : player.compensatedWorld.getBlockState(x, y, z, 0);
    }

    // A block is passable if it is climbable or open (open_bit).
    private static Boolean passable(BoarBlockState state, BoarPlayer player) {
        if (!(state.definition(player) instanceof SimpleBlockDefinition definition)) {
            return null;
        }
        final var block = state.block();
        if (block == null) {
            return null;
        }
        if (BlockMappings.get().getClimbableBlocks().contains(block)) {
            return true;
        }
        if (definition.getState() == null || !(definition.getState().get("states") instanceof NbtMap properties)) {
            return null;
        }
        final Object open = properties.get("open_bit");
        if (open != null) {
            if (!(open instanceof Byte value) || value < 0 || value > 1) {
                return null;
            }
            if (value == 1) {
                return true;
            }
        }
        return false;
    }
}
