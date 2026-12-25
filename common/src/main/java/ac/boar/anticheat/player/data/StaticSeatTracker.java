package ac.boar.anticheat.player.data;

import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.StaticSeatAck;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.EntityMovementFlags;
import ac.boar.anticheat.util.MathUtil;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.packet.*;

import java.util.HashMap;
import java.util.Map;

/** Tracks the static seats the server owns: actors of the static-seat-identifiers config, which Boar does not track as entities. */
public final class StaticSeatTracker {
    // Seats as the server sent them, by unique ID and runtime ID. Server packets (spawn, link, remove, movement) look up their IDs here.
    private final Map<Long, Actor> sentUnique = new HashMap<>(), sentRuntime = new HashMap<>();
    // Seats the client has acknowledged (SPAWN ack). The ack handler (acknowledge) checks against these.
    private final Map<Long, Actor> visibleUnique = new HashMap<>(), visibleRuntime = new HashMap<>();
    // sentEpoch goes up on each resetSent (dimension change or respawn). Each StaticSeatAck carries its actor's epoch (RESET carries the new one).
    // visibleEpoch is the newest epoch acknowledged: older acks are dropped, and a newer one clears the visible maps and the seat.
    // serial goes up for each new seat, so a SPAWN ack for an older seat never replaces a newer seat with the same ID.
    private long sentEpoch, visibleEpoch, serial;

    public static final class Actor {
        public final long uniqueId, runtimeId, epoch;
        public final Vector3f origin;
        public final float yaw;
        public boolean rotationChanged;
        private final long serial;
        private boolean moved;

        private Actor(long uniqueId, long runtimeId, Vector3f origin, float yaw, long epoch, long serial) {
            this.uniqueId = uniqueId;
            this.runtimeId = runtimeId;
            this.origin = origin;
            this.yaw = yaw;
            this.epoch = epoch;
            this.serial = serial;
        }
    }

    public void spawn(BoarPlayer player, AddEntityPacket packet) {
        this.retire(player, packet.getRuntimeEntityId(), packet.getUniqueEntityId());
        if (packet.getRuntimeEntityId() == player.runtimeEntityId
                || !Boar.getConfig().staticSeatIdentifiers().contains(packet.getIdentifier())
                || !MathUtil.finite(packet.getPosition())
                || !zero(packet.getMotion())
                || packet.getRotation() == null
                || !Float.isFinite(packet.getRotation().getY())) {
            return;
        }
        final Actor actor = new Actor(packet.getUniqueEntityId(), packet.getRuntimeEntityId(), packet.getPosition(), packet.getRotation().getY(),
                this.sentEpoch, ++this.serial);
        this.sentUnique.put(actor.uniqueId, actor);
        this.sentRuntime.put(actor.runtimeId, actor);
        player.sendLatencyStack(new StaticSeatAck(actor, StaticSeatAck.Kind.SPAWN));
    }

    /**
     * Queues a LINK or UNLINK ack if this link is from a sent seat to this player. Returns true if it did.
     * Input prediction never uses the sent maps.
     */
    public boolean link(BoarPlayer player, EntityLinkData link) {
        final Actor actor = this.sentUnique.get(link.getFrom());
        if (actor == null || link.getTo() != player.uniqueEntityId) {
            return false;
        }
        final StaticSeatAck.Kind kind = link.getType() == EntityLinkData.Type.REMOVE ? StaticSeatAck.Kind.UNLINK : StaticSeatAck.Kind.LINK;
        player.queueAcknowledgment(new StaticSeatAck(actor, kind, actor.epoch, link.isImmediate(), link.isRiderInitiated()));
        return true;
    }

    public void remove(BoarPlayer player, long uniqueId) {
        retireSent(player, this.sentUnique.get(uniqueId));
    }

    public void retire(BoarPlayer player, long runtimeId, long uniqueId) {
        retireSent(player, this.sentRuntime.get(runtimeId));
        retireSent(player, this.sentUnique.get(uniqueId));
    }

    private void retireSent(BoarPlayer player, Actor actor) {
        if (actor == null) {
            return;
        }
        this.sentUnique.remove(actor.uniqueId, actor);
        this.sentRuntime.remove(actor.runtimeId, actor);
        player.queueAcknowledgment(new StaticSeatAck(actor, StaticSeatAck.Kind.REMOVE));
    }

    public void movement(BoarPlayer player, BedrockPacket packet) {
        final long runtimeId;
        switch (packet) {
            case MoveEntityDeltaPacket move -> runtimeId = move.getRuntimeEntityId();
            case MoveEntityAbsolutePacket move -> runtimeId = move.getRuntimeEntityId();
            case SetEntityMotionPacket motion -> runtimeId = motion.getRuntimeEntityId();
            case MovePlayerPacket move -> runtimeId = move.getRuntimeEntityId();
            default -> {
                return;
            }
        }
        final Actor actor = this.sentRuntime.get(runtimeId);
        if (actor == null) {
            return;
        }
        boolean changed;
        Float yaw = null;
        switch (packet) {
            case MoveEntityDeltaPacket move -> {
                if (move.getFlags().contains(MoveEntityDeltaPacket.Flag.HAS_YAW)) {
                    yaw = EntityMovementFlags.wireByteAngle(move.getYaw());
                }
                changed = move.getFlags().contains(MoveEntityDeltaPacket.Flag.HAS_X) && move.getX() != actor.origin.getX()
                        || move.getFlags().contains(MoveEntityDeltaPacket.Flag.HAS_Y) && move.getY() != actor.origin.getY()
                        || move.getFlags().contains(MoveEntityDeltaPacket.Flag.HAS_Z) && move.getZ() != actor.origin.getZ();
            }
            case MoveEntityAbsolutePacket move -> {
                yaw = EntityMovementFlags.wireByteAngle(move.getRotation().getY());
                changed = !actor.origin.equals(move.getPosition());
            }
            case SetEntityMotionPacket motion -> changed = !zero(motion.getMotion());
            case MovePlayerPacket move -> {
                if (move.getMode() != MovePlayerPacket.Mode.HEAD_ROTATION) {
                    yaw = move.getRotation().getY();
                }
                changed = move.getMode() != MovePlayerPacket.Mode.HEAD_ROTATION && !actor.origin.equals(move.getPosition());
            }
            default -> {
                return;
            }
        }
        if (changed) {
            player.queueAcknowledgment(new StaticSeatAck(actor, StaticSeatAck.Kind.MOVE));
        } else if (yaw != null && yaw != actor.yaw) {
            player.queueAcknowledgment(new StaticSeatAck(actor, StaticSeatAck.Kind.ROTATE));
        }
    }

    public void resetSent(BoarPlayer player) {
        this.sentUnique.clear();
        this.sentRuntime.clear();
        player.queueAcknowledgment(new StaticSeatAck(null, StaticSeatAck.Kind.RESET, ++this.sentEpoch, false, false));
    }

    // Takes back what a spawn or a removal of a dropped packet did to the sent seats. A seat sent since keeps its IDs.
    public void discard(StaticSeatAck ack) {
        switch (ack.kind()) {
            case SPAWN -> {
                this.sentUnique.remove(ack.actor().uniqueId, ack.actor());
                this.sentRuntime.remove(ack.actor().runtimeId, ack.actor());
            }
            case REMOVE -> {
                this.sentUnique.putIfAbsent(ack.actor().uniqueId, ack.actor());
                this.sentRuntime.putIfAbsent(ack.actor().runtimeId, ack.actor());
            }
            default -> {
            }
        }
    }

    public void acknowledge(BoarPlayer player, StaticSeatAck ack) {
        if (ack.epoch() < this.visibleEpoch) {
            return;
        }
        if (ack.epoch() > this.visibleEpoch) {
            this.visibleEpoch = ack.epoch();
            this.visibleUnique.clear();
            this.visibleRuntime.clear();
            player.staticSeat = null;
        }
        if (ack.kind() == StaticSeatAck.Kind.RESET) {
            return;
        }
        final Actor actor = ack.actor();
        if (ack.kind() == StaticSeatAck.Kind.SPAWN) {
            final Actor byUnique = this.visibleUnique.get(actor.uniqueId), byRuntime = this.visibleRuntime.get(actor.runtimeId);
            if (byUnique != null && byUnique.serial > actor.serial || byRuntime != null && byRuntime.serial > actor.serial) {
                return;
            }
            retireVisible(player, byUnique);
            retireVisible(player, byRuntime);
            this.visibleUnique.put(actor.uniqueId, actor);
            this.visibleRuntime.put(actor.runtimeId, actor);
            return;
        }
        if (this.visibleUnique.get(actor.uniqueId) != actor || this.visibleRuntime.get(actor.runtimeId) != actor) {
            return;
        }
        switch (ack.kind()) {
            case LINK -> {
                if (player.staticSeat != null && player.staticSeat.actor == actor || actor.moved || actor.rotationChanged && hasHorizontalSeatOffset(player)) {
                    return;
                }
                if (player.getVehicleData() != null) {
                    player.horseJumpInput.invalidate();
                }
                player.setVehicleData(null);
                player.linkTick = player.tick;
                player.staticSeat = new StaticSeatData(actor, player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));
                player.staticSeat.leaveRequested = player.leaveRequest != null && player.leaveRequest.vehicleRuntimeId() == actor.runtimeId;
                // LocalPlayer::startRiding (1037c1f20) stops a flight in the base layer.
                player.abilities.setBase(Ability.FLYING, false);
            }
            case UNLINK -> {
                if (player.staticSeat != null && player.staticSeat.actor == actor) {
                    player.staticSeat.end(player, ack.immediate(), ack.riderInitiated());
                }
            }
            case REMOVE -> retireVisible(player, actor);
            case MOVE -> {
                actor.moved = true;
                if (player.staticSeat != null && player.staticSeat.actor == actor) {
                    player.staticSeat = null;
                }
            }
            case ROTATE -> {
                // Smooth turning (angular interpolation) is not part of the static-seat model. A vertical-only offset looks the same at any rotation.
                actor.rotationChanged = true;
                if (player.staticSeat != null && player.staticSeat.actor == actor && hasHorizontalSeatOffset(player)) {
                    player.staticSeat = null;
                }
            }
            default -> {}
        }
    }

    // Whether the client has a static seat with this runtime ID
    public boolean isVisible(long runtimeId) {
        return this.visibleRuntime.containsKey(runtimeId);
    }

    private void retireVisible(BoarPlayer player, Actor actor) {
        if (actor == null) {
            return;
        }
        this.visibleUnique.remove(actor.uniqueId, actor);
        this.visibleRuntime.remove(actor.runtimeId, actor);
        if (player.staticSeat != null && player.staticSeat.actor == actor) {
            // A rider that loses its vehicle is off as by the immediate bit.
            player.staticSeat.end(player, true, false);
        }
    }

    private static boolean zero(Vector3f vector) {
        return vector == null || vector.getX() == 0 && vector.getY() == 0 && vector.getZ() == 0;
    }

    static boolean hasHorizontalSeatOffset(BoarPlayer player) {
        return player.seatOffset.getX() != 0 || player.seatOffset.getZ() != 0;
    }
}
