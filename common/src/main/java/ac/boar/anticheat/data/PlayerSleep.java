package ac.boar.anticheat.data;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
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

    // The client took data item 26 (player flags) or 28 (bed position) from the server, or null for an item the server did not send.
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

        // Servers wake the player that they teleport, and the data that says so can come later.
        final boolean teleported = this.player.getTeleportUtil().hasAcceptedTeleport();
        // The first tick can already move the player away from the middle of the block, for example with a knockback.
        final Vector3i claimed = new Vec3(packet.getPosition()).down(this.player.getPlayerYOffset()).toVector3i();
        final boolean beside = this.canGetUpIn(claimed);
        if (this.wanted && !teleported && !beside) {
            return;
        }

        // Player::stopSleepInBed (109443584)
        this.player.synchedWidth = 0.6F;
        this.player.synchedHeight = 1.8F;
        this.player.updateBox(1.62F);
        if (!teleported) {
            // With the claim at no free place, Boar takes the bed's top, where the client gets up when it finds none.
            final Vector3i place = beside ? claimed : this.isBed(this.bed) ? this.bed.up() : this.bed;
            this.player.getTeleportUtil().setPacketPosition(new Vec3(place.getX() + 0.5F, this.player.getPlayerYOffset() + place.getY() + 0.1F, place.getZ() + 0.5F));
        }
        this.wanted = false;
        this.bed = null;
        this.player.getMovementTrace().log("sleep: got up at " + this.player.nativePosition());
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

    // Boar takes any of the blocks the client may pick, ten around the bed and two over it (BedBlock::findWakeupPosition 109e14328), as the pick depends on where the player came from.
    private boolean canGetUpIn(final Vector3i place) {
        if (place.equals(this.bed)) {
            return !this.isBed(place);
        }
        return !place.equals(this.otherHalf) && (this.isAtTheBed(place, this.bed) || this.isAtTheBed(place, this.otherHalf))
                && !this.state(place.down()).getCollisionBoxes().isEmpty() && !this.state(place).isFullBlock() && this.state(place.up()).isAir();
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
