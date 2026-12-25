package ac.boar.anticheat.player.data;

import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.vehicle.ExitVehicleSystem;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

/** One acknowledged mount on a static seat: the seat actor, the ground state at mount, and the hold state. */
public final class StaticSeatData {
    public final StaticSeatTracker.Actor actor;
    private final boolean mountGround;
    public boolean leaveRequested;
    private long heldTick = Long.MIN_VALUE;
    private boolean heldMismatch;
    private boolean renderedPoseObserved;
    private boolean holdUnrotated;

    public StaticSeatData(StaticSeatTracker.Actor actor, boolean mountGround) {
        this.actor = actor;
        this.mountGround = mountGround;
    }

    /**
     * Returns true if the player stays seated for this input. Returns false if the seat is dropped. Normal movement then starts from the current position.
     */
    public boolean prepare(BoarPlayer player, PlayerAuthInputPacket packet) {
        if (this.actor.rotationChanged && StaticSeatTracker.hasHorizontalSeatOffset(player)) {
            player.staticSeat = null;
            player.getMovementTrace().log("path: static seat, retired angular interpolation");
            return false;
        }
        final var flags = packet.getInputData();
        this.leaveRequested |= flags.contains(PlayerAuthInputData.JUMPING) || flags.contains(PlayerAuthInputData.START_JUMPING)
                || flags.contains(PlayerAuthInputData.SNEAKING) || flags.contains(PlayerAuthInputData.START_SNEAKING);
        final boolean atSeatPosition = atSeatPosition(player, packet.getPosition());
        if (this.leaveRequested && !atSeatPosition) {
            final ExitVehicleSystem.Search search = this.exitSearch(player);
            this.leave(player, search, ExitVehicleSystem.beside(player, search));
            return false;
        }
        hold(player);
        this.heldTick = player.tick;
        this.heldMismatch = !atSeatPosition;
        player.getMovementTrace().log("path: static seat, held mismatch=" + this.heldMismatch);
        return true;
    }

    // The server took the player off. immediate, riderInitiated: the bits of the link's removal
    public void end(BoarPlayer player, boolean immediate, boolean riderInitiated) {
        final ExitVehicleSystem.Search search = this.exitSearch(player);
        this.leave(player, search, ExitVehicleSystem.exit(player, search, immediate, riderInitiated));
        player.useUpLeaveRequest(this.actor.runtimeId);
    }

    // exit: null for a player that stays where the seat had it
    private void leave(BoarPlayer player, ExitVehicleSystem.Search search, ExitVehicleSystem.Exit exit) {
        final ExitVehicleSystem.Exit place = exit != null ? exit : search.onSeat();
        player.staticSeat = null;
        player.boxFromPosition = true;
        place.place(player);
        player.getMovementTrace().log("static seat: the player left it, " + place);
    }

    private ExitVehicleSystem.Search exitSearch(BoarPlayer player) {
        final Vec3 held = new Vec3(this.seatOrigin(player));
        return new ExitVehicleSystem.Search(new Vec3(this.actor.origin), new Vec3(this.rotatedSeat(player)), ExitVehicleSystem.exit(player, held.x, held.y, held.z, Vec3.ZERO), Vec3.ZERO);
    }

    // Callers call this on player.staticSeat, so this is always the current seat.
    public boolean heldThisTick(BoarPlayer player) {
        return this.heldTick == player.tick;
    }

    public boolean mismatchedThisTick(BoarPlayer player) {
        return heldThisTick(player) && this.heldMismatch;
    }

    public void hold(BoarPlayer player) {
        final Vector3f origin = seatOrigin(player);
        player.setPos(new Vec3(origin.getX(), origin.getY() - player.getPlayerYOffset(), origin.getZ()));
        player.nativeOriginY = origin.getY();
        player.boxFromPosition = true;
        player.useUpRiderVelocity();
        player.lastTickFinalVelocity = player.stateVector.velocity.clone();
        player.entityContext.addOrRemoveComponent(OnGroundFlagComponent.TYPE, this.mountGround);
    }

    private Vector3f seatOrigin(BoarPlayer player) {
        // player.seatOffset is the SEAT_OFFSET value (actor data key 56) on the player's own actor. It stays after an unlink,
        // and a static seat link does not reset the last acknowledged offset.
        return this.holdUnrotated ? this.actor.origin.add(player.seatOffset) : this.rotatedSeat(player);
    }

    private Vector3f rotatedSeat(BoarPlayer player) {
        return MathUtil.seatPosition(new Vec3(this.actor.origin), this.actor.yaw, player.seatOffset).toVector3f();
    }

    private boolean atSeatPosition(BoarPlayer player, Vector3f origin) {
        // The client holds the player in the seat using RenderRotation. It is zero until the actor is drawn, then it is the actor's fixed yaw.
        // We cannot see client frames on the wire. So we accept only these two exact positions (unrotated and rotated).
        // Once we see the rotated position and not the unrotated one, we stop accepting the unrotated one.
        final boolean unrotated = samePosition(origin, this.actor.origin.add(player.seatOffset));
        final boolean rotated = samePosition(origin, this.rotatedSeat(player));
        if (rotated && !unrotated) {
            this.renderedPoseObserved = true;
        }
        this.holdUnrotated = !rotated && !this.renderedPoseObserved && unrotated;
        return rotated || this.holdUnrotated;
    }

    private static boolean samePosition(Vector3f origin, Vector3f seat) {
        return origin != null && origin.getX() == seat.getX() && origin.getY() == seat.getY() && origin.getZ() == seat.getZ();
    }
}
