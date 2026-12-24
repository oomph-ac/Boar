package ac.boar.anticheat.data;

import ac.boar.anticheat.collision.Collider;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.DepenetrationComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Direction;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.block.Properties;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

// The player's sleep in a bed. The client lies down and gets up by itself, and moves itself to the bed and to a place beside it.
@RequiredArgsConstructor
public class PlayerSleep {
    private static final EntityDimensions STANDING = EntityDimensions.fixed(0.6F, 1.8F);

    private final BoarPlayer player;

    // What the server's data says: the player sleeps, and its bed
    private boolean wanted;
    private Vector3i serverBed;

    // The bed the player lies in, as the block the server named and the bed's other half, or null while the player is up
    private Vector3i bed;
    private Vector3i otherHalf;

    public boolean isAsleep() {
        return this.bed != null;
    }

    // Data items 26 (player flags) and 28 (bed position) once the client has them, null for one the server did not send
    public void onServerData(final Byte playerFlags, final Vector3i bedPosition) {
        if (playerFlags != null) {
            this.wanted = (playerFlags & 2) != 0;
        }
        if (bedPosition != null) {
            this.serverBed = bedPosition;
        }
    }

    // Player::normalTick (1094454cc). The client also stays up by day, and gets up at the wake-up AnimatePacket and at its own button, so the position it claims tells when it lies down, and when it gets up before the server's data says so.
    public void tick(final PlayerAuthInputPacket packet) {
        if (this.bed == null) {
            if (this.wanted && this.serverBed != null && this.player.getVehicleData() == null) {
                // Player::startSleepInBed (109442940)
                final Vec3 lying = new Vec3(this.serverBed.getX() + 0.5F, this.serverBed.getY() + 0.90625F, this.serverBed.getZ() + 0.5F);
                if (new Vec3(packet.getPosition()).distanceTo(lying) <= this.player.getPosAcceptanceLimit()) {
                    this.lieDown(lying);
                }
            }
            return;
        }

        final Vec3 claimed = new Vec3(packet.getPosition());
        // The server may have moved the sleeper beside its bed, which does not get it up.
        if (this.wanted && (this.player.getTeleportUtil().getInterpolationTicks() > 0 || claimed.distanceTo(this.player.nativePosition()) <= this.player.getPosAcceptanceLimit())) {
            return;
        }

        Vector3i place = this.placeNear(claimed.down(this.player.getPlayerYOffset()));
        if (place == null) {
            if (this.wanted) {
                return;
            }
            // With the claim at no free place, Boar takes the bed's top, where the client gets up when it finds none.
            place = this.isBed(this.bed) ? this.bed.up() : this.bed;
        }
        this.stop();
        this.player.getTeleportUtil().setPacketPosition(new Vec3(place.getX() + 0.5F, this.player.getPlayerYOffset() + place.getY() + 0.1F, place.getZ() + 0.5F));
        this.player.getMovementTrace().log("sleep: got up at " + this.player.nativePosition());
    }

    // Player::die (10944c660) gets the player up. Its client sends no input until a RespawnPacket has placed it, so Boar leaves the position alone.
    public void stopIfDead() {
        if (this.player.isDead()) {
            this.stop();
        }
    }

    // Player::stopSleepInBed (109443584), without the move to a place beside the bed
    public void stop() {
        if (this.bed == null) {
            return;
        }
        this.wanted = false;
        this.player.synchedWidth = STANDING.width();
        this.player.synchedHeight = STANDING.height();
        this.player.updateBox(1.62F);
        this.bed = null;
    }

    private void lieDown(final Vec3 lying) {
        this.bed = this.serverBed;
        this.otherHalf = this.bed;
        if (this.isBed(this.bed)) {
            final Direction toHead = this.state(this.bed).get(Properties.HORIZONTAL_FACING);
            final Vector3i foot = this.bed.sub(toHead.getUnitVector());
            this.otherHalf = this.isBed(foot) ? foot : this.bed.add(toHead.getUnitVector());
        }
        this.player.staticSeat = null;
        this.player.getTeleportUtil().setPacketPosition(lying);
        this.player.clearMovementForImmobileInput();
        this.player.fallDistance.fallDistance = 0;
        this.player.getMovementTrace().log("sleep: lies down in " + this.bed);
    }

    // The place from which the player's first move ends nearest to the claim, or null if there is none around it. The client picks one of ten blocks around the bed and two over it (BedBlock::findWakeupPosition 109e14328) by where the player came from, and Boar takes any of them.
    private Vector3i placeNear(final Vec3 claimed) {
        final Vec3 velocity = this.player.certainVelocity != null ? this.player.certainVelocity.getVelocity() : this.player.stateVector.velocity;
        Vector3i nearest = null;
        float nearestDistance = Float.MAX_VALUE;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                final Vector3i place = claimed.toVector3i().add(x, 0, z);
                if (!this.canGetUpIn(place)) {
                    continue;
                }
                final Vec3 feet = new Vec3(place.getX() + 0.5F, place.getY() + 0.1F, place.getZ() + 0.5F);
                // The first move from the place: a knockback, and without PUSH_TOWARDS_CLOSEST_SPACE the push out of a chest or another block with a shape.
                final Box box = STANDING.getBoxAt(feet);
                final DepenetrationComponent depenetration = this.player.depenetration.copy();
                depenetration.removeSeparatedOneWayBoxes(box);
                final Vec3 move = Collider.collideActorBox(this.player, box, velocity, depenetration, false).clippedMovement();
                final float distance = feet.add(move).distanceTo(claimed);
                if (distance < nearestDistance) {
                    nearest = place;
                    nearestDistance = distance;
                }
            }
        }
        return nearest;
    }

    private boolean canGetUpIn(final Vector3i place) {
        if (place.equals(this.bed)) {
            return !this.isBed(place);
        }
        return !place.equals(this.otherHalf) && (this.isAtTheBed(place, this.bed) || this.isAtTheBed(place, this.otherHalf))
                && !this.state(place.down()).getCollisionBoxes().isEmpty() && this.state(place.up()).isAir() && !this.state(place).isSolidBlocking();
    }

    private boolean isAtTheBed(final Vector3i place, final Vector3i half) {
        return place.equals(half.up()) || place.getY() == half.getY() && Math.abs(place.getX() - half.getX()) <= 1 && Math.abs(place.getZ() - half.getZ()) <= 1;
    }

    private boolean isBed(final Vector3i block) {
        return BlockMappings.get().getBedBlocks().contains(this.state(block).block());
    }

    private BoarBlockState state(final Vector3i block) {
        return this.player.compensatedWorld.getBlockState(block, 0);
    }
}
