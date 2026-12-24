package ac.boar.anticheat.prediction.vehicle;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.BlockMappings;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition;

import java.util.List;

// Where the client puts a rider at the end of its ride (ExitVehicleSystemImpl::_tickExitVehicle 10519c508). The place that the client claims is never used.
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
    }

    // A rider that the client leaves on its seat stands where the last frame drew it: anywhere on the seat's last move (Actor::getInterpolatedRidingPosition).
    // Moves the player along it to the place nearest to the claim, after its first tick on foot.
    public static void takeDrawnPlace(final BoarPlayer player) {
        final Vec3 move = player.drawnMove;
        final float squaredLength = move.lengthSquared();
        if (squaredLength > 0) {
            final Vec3 left = player.claim.position().subtract(player.stateVector.position);
            final float share = MathUtil.clamp((left.x * move.x + left.y * move.y + left.z * move.z) / squaredLength, 0, 1);
            player.setPos(player.stateVector.position.add(move.multiply(share)), false);
            player.getMovementTrace().log("exit: the client drew the rider at " + share + " of the seat's last move " + move);
        }
    }

    // The rider on its last seat. Null when the ride never seated it.
    public static Exit onSeat(final BoarPlayer player, final VehicleData vehicle) {
        final Vec3 seat = vehicle.riderSeat;
        if (seat == null) {
            return null;
        }
        final EntityCache cache = vehicle.mountedEntity;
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
    // vehicle: the vehicle's place with its own Y offset, and seat: the rider's origin on it there. onSeat: the rider when no place has a floor and room. Null when Boar does not know a block that the client looks at.
    public static Exit beside(final BoarPlayer player, final Vec3 vehicle, final Vec3 seat, final Exit onSeat, final Vec3 lastMove) {
        final boolean still = lastMove.x * lastMove.x + lastMove.z * lastMove.z <= 9.801E-5F, alongX = Math.abs(lastMove.x) > Math.abs(lastMove.z);
        final int x = still ? -1 : alongX ? (int) Math.signum(lastMove.x) : 0, z = still || alongX ? 0 : (int) Math.signum(lastMove.z);
        return find(player, vehicle, seat, onSeat, new int[]{0, 1, -1}, new int[][]{{-z, x}, {z, -x}, {-z - x, x - z}, {z - x, -x - z}, {x - z, x + z}, {x + z, z - x}, {-x, -z}, {x, z}});
    }

    // For a rider whose vehicle goes away: the vehicle's place, then one and two blocks higher (VehicleUtils::testPosFollowingLegacyActorPattern 1089fc7ac). The parameters are those of beside.
    public static Exit over(final BoarPlayer player, final Vec3 vehicle, final Vec3 seat, final Exit onSeat) {
        return find(player, vehicle, seat, onSeat, new int[]{0, 1, 2}, new int[][]{{0, 0}});
    }

    private static Exit find(final BoarPlayer player, final Vec3 vehicle, final Vec3 seat, final Exit onSeat, final int[] heights, final int[][] directions) {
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
        final var shapes = coarseShapes(current, player, x, y, z);
        if (shapes.size() > 1) {
            return null;
        }
        if (!shapes.isEmpty() && volume(shapes.getFirst())) {
            final float top = shapes.getFirst().maxY - (float) y;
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
        final var supports = coarseShapes(below, player, x, y - 1, z);
        if (supports.size() > 1) {
            return null;
        }
        if (supports.isEmpty() || !volume(supports.getFirst())) {
            return Float.NaN;
        }
        final float top = supports.getFirst().maxY - (float) y;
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
                    final var shapes = coarseShapes(state, player, x, y, z);
                    // The client asks for one AABB (box). Do not guess how a multipart mapping fills the gaps.
                    if (shapes.size() > 1) {
                        Box bounds = shapes.getFirst();
                        for (int i = 1; i < shapes.size(); i++) {
                            bounds = bounds.union(shapes.get(i));
                        }
                        if (bounds.intersects(box)) {
                            return null;
                        }
                        continue;
                    }
                    for (Box shape : shapes) {
                        // In the client check, passability matters only if the shapes really overlap.
                        if (shape.intersects(box)) {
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
        }
        return true;
    }

    // The shapes are not filtered by any box (findCollision with checkAAB false).
    private static List<Box> coarseShapes(BoarBlockState state, BoarPlayer player, int x, int y, int z) {
        if (state.definition(player) instanceof SimpleBlockDefinition definition && definition.getIdentifier().startsWith("minecraft:")
                && state.block() != null && BlockMappings.get().getStairsBlocks().contains(state.block())) {
            // StairBlock inherits BlockType::getCollisionShape -> getVisualShape. Its constructor keeps AABB::BLOCK_SHAPE [0,0,0 -> 1,1,1].
            // This rough exit query does not use the separate stair pieces or the neighbor corner state that normal movement uses.
            return List.of(new Box(x, y, z, x + 1F, y + 1F, z + 1F));
        }
        return state.findCollisionWithoutEntity(player, Vector3i.from(x, y, z));
    }

    private static BoarBlockState knownState(BoarPlayer player, int x, int y, int z) {
        return player.compensatedWorld.getKnownMappedRawBlockAt(x, y, z, 0).isEmpty() ? null : player.compensatedWorld.getBlockState(x, y, z, 0);
    }

    /** A block is passable if it is climbable, if it is open (open_bit), or if it is scaffolding or powder snow (the two block ids the client lists). */
    private static Boolean passable(BoarBlockState state, BoarPlayer player) {
        if (!(state.definition(player) instanceof SimpleBlockDefinition definition)) {
            return null;
        }
        final String identifier = definition.getIdentifier();
        // The server's custom block definitions have no block_archetype or traits.
        // The client registers them as plain BlockType (flags 0x200000, climbable bit 47 clear).
        // Other custom definition formats stay unknown until we know their client flags.
        if (!identifier.startsWith("minecraft:") && !identifier.startsWith("cubecraft:")) {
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
        return identifier.equals("minecraft:scaffolding") || identifier.equals("minecraft:powder_snow");
    }

    private static boolean volume(Box box) {
        return box.minX < box.maxX && box.minY < box.maxY && box.minZ < box.maxZ;
    }
}
