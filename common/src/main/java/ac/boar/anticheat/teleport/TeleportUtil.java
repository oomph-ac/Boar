package ac.boar.anticheat.teleport;

import ac.boar.anticheat.entity.component.ActorDataFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.MovementCorrectionAck;
import ac.boar.anticheat.ack.types.PlayerMetadataAck;
import ac.boar.anticheat.ack.types.TeleportAcceptAck;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.geyser.BoarChunk;
import ac.boar.anticheat.util.math.Vec3;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.PredictionType;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataType;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@RequiredArgsConstructor
public class TeleportUtil {

    private static final int MIN_CHUNK_AGE_FOR_BLOCK_SYNC = 200;
    private static final Set<EntityFlag> POSES = EnumSet.of(EntityFlag.SWIMMING, EntityFlag.GLIDING, EntityFlag.CRAWLING, EntityFlag.DAMAGE_NEARBY_MOBS);
    private static final Set<EntityFlag> INPUT_FLAGS = EnumSet.of(EntityFlag.SPRINTING, EntityFlag.SNEAKING, EntityFlag.USING_ITEM, EntityFlag.SWIMMING, EntityFlag.GLIDING, EntityFlag.CRAWLING, EntityFlag.DAMAGE_NEARBY_MOBS);

    private final BoarPlayer player;

    @Getter
    private Vec3 lastKnownValid = Vec3.ZERO;
    private int pendingCorrections;
    @Getter
    private boolean correctionCooldown;

    @Getter
    private long lastCorrectionTick = -1;

    private TeleportData acceptedTeleport;
    private boolean skipTravel;
    private boolean applyTeleportInput;
    // The client took a teleport in an input that came before its answer.
    private boolean handledBeforeAnswer;
    @Getter
    private Vec3 pendingTeleportPosition;
    @Getter
    private int pendingTeleports;
    private long generation;
    @Getter
    private TeleportData lastQueuedTeleport;
    @Getter
    private Vec3 interpolationTarget;
    @Getter
    private int interpolationTicks;

    public void teleport(final Vec3 vec3) {
        if (this.isTeleporting()) {
            Boar.debug(player.getSession().name() + ": [movement-debug] skipped teleport reason=already-teleporting pending=" + this.pendingTeleports, Boar.DebugMessage.WARNING);
            return;
        }

        final MovePlayerPacket packet = new MovePlayerPacket();
        packet.setRuntimeEntityId(player.runtimeEntityId);
        packet.setPosition(vec3.toVector3f());
        packet.setRotation(player.input.rotation());
        packet.setOnGround(false);
        packet.setMode(MovePlayerPacket.Mode.TELEPORT);
        packet.setTeleportationCause(MovePlayerPacket.TeleportationCause.BEHAVIOR);

        this.player.getConnection().sendPacket(packet);
        Boar.debug(player.getSession().name() + ": [movement-debug] sent teleport pos=" + vec3 + " lastKnown=" + this.lastKnownValid, Boar.DebugMessage.WARNING);
    }

    public void queue(TeleportData data) {
        final TeleportAcceptAck ack = new TeleportAcceptAck(data, this.generation, this.lastQueuedTeleport, this.pendingTeleportPosition);
        this.lastQueuedTeleport = data;
        this.pendingTeleports++;
        this.pendingTeleportPosition = data.getPosition().clone();
        player.sendLatencyStack(ack);
    }

    // Takes back the queue of a teleport whose packet Boar dropped. A teleport queued after it stays the last one.
    public void discard(TeleportAcceptAck ack) {
        if (ack.generation() != this.generation) {
            return;
        }
        if (this.pendingTeleports > 0) {
            this.pendingTeleports--;
        }
        if (this.lastQueuedTeleport == ack.data()) {
            this.lastQueuedTeleport = ack.previous();
            this.pendingTeleportPosition = ack.previousPosition();
        }
    }

    public void accept(TeleportData data, long generation) {
        if (generation != this.generation) {
            return;
        }
        if (this.pendingTeleports > 0) {
            this.pendingTeleports--;
        }

        // For a mount that the packet names and the client has, the client only seats that mount's riders again.
        if (this.player.compensatedWorld.getEntity(data.getRidingRuntimeEntityId()) != null || this.player.staticSeatTracker.isVisible(data.getRidingRuntimeEntityId())) {
            return;
        }

        // A RespawnPacket and a ChangeDimensionPacket do not say whether the player is on the ground, and the client leaves it as it was.
        if (data.getSource() != TeleportData.Source.RESPAWN && data.getSource() != TeleportData.Source.CHANGE_DIMENSION) {
            this.player.entityContext.addOrRemoveComponent(OnGroundFlagComponent.TYPE, data.isOnGround());
        }

        final VehicleData ride = this.player.getVehicleData();
        if (this.player.isPassenger() && data.getSource() != TeleportData.Source.MOVE_PLAYER_NORMAL) {
            // The client takes a link in its next tick, which seats the player wherever a teleport put it. A move of mode RESPAWN does not end a ride either. Of both, only the lost speed stays (measured on a real client).
            if (data.getSource() == TeleportData.Source.MOVE_PLAYER_RESPAWN || data.getSource() == TeleportData.Source.MOVE_PLAYER_TELEPORT && ride != null && ride.seatedAtLink) {
                this.player.clearMovementForImmobileInput();
                return;
            }
            // Any other teleport takes the rider off its vehicle at once: Player::teleportTo (109440fc4)
            if (ride != null) {
                ride.invalidateJumpInputUnlessLeaving(this.player);
                this.player.setVehicleData(null);
            }
            this.player.staticSeat = null;
            this.player.getMovementTrace().log("ride: a teleport ended it");
        }
        this.apply(data);
    }

    private void apply(TeleportData data) {
        this.acceptedTeleport = data;
        if (data.getSource() == TeleportData.Source.MOVE_PLAYER_NORMAL) {
            final Vec3 origin = player.nativePosition();
            player.stateVector.velocity = data.getPosition().subtract(origin);
            player.certainVelocity = null;
            // Player::onMovePlayerPacketNormal only does interpolation if the destination is loaded
            if (player.compensatedWorld.isChunkLoadedAt(data.getPosition().x, data.getPosition().z)) {
                this.startInterpolation(data.getPosition());
            } else {
                this.setPacketPosition(data.getPosition());
            }
        } else {
            // Actor::teleportTo and Player::resetUserPos clear velocity and interpolation.
            this.clearInterpolation();
            // Player::teleportTo (109440fc4) gets a sleeping player up. After any other move it sleeps on.
            if (data.getSource() == TeleportData.Source.MOVE_PLAYER_TELEPORT) {
                player.sleep.stop();
            }
            this.setPacketPosition(data.getPosition());
            player.stateVector.velocity = Vec3.ZERO.clone();
            player.certainVelocity = null;
            if (data.getSource() != TeleportData.Source.MOVE_PLAYER_RESPAWN && data.getSource() != TeleportData.Source.RESPAWN) {
                // A later NORMAL or RESPAWN packet does not remove HasTeleportedFlagComponent.
                this.skipTravel = true;
                this.applyTeleportInput |= data.getSource() == TeleportData.Source.MOVE_PLAYER_TELEPORT;
            }
        }
    }

    public TeleportData takeAcceptedTeleport() {
        final TeleportData data = this.acceptedTeleport;
        this.acceptedTeleport = null;
        return data;
    }

    public boolean takeSkipTravel() {
        final boolean skip = this.skipTravel;
        this.skipTravel = false;
        return skip;
    }

    public boolean takeApplyTeleportInput() {
        final boolean apply = this.applyTeleportInput;
        this.applyTeleportInput = false;
        return apply;
    }

    // A tick of a ride uses up the teleport, since the ride seats the rider again.
    public void tickRide() {
        this.acceptedTeleport = null;
        this.tickInterpolation();
        // The client has no movement tick in a column it lacks, so the tick of the teleport is still to come there.
        if (!this.player.insideUnloadedChunk) {
            this.dropTeleportTick();
        }
    }

    private void dropTeleportTick() {
        this.skipTravel = false;
        this.applyTeleportInput = false;
    }

    // Whether the client of a rider has taken a teleport that it has not answered yet. It says so in the input that takes it, and a driver claims its vehicle no more from there on.
    public boolean takenBeforeAnswer(final boolean handles, final boolean leftVehicle) {
        this.handledBeforeAnswer = this.pendingTeleports > 0 && (this.handledBeforeAnswer || handles);
        return this.handledBeforeAnswer || this.pendingTeleports > 0 && leftVehicle;
    }

    // Whether the client spent the tick of the accepted teleport in an earlier input than this one.
    public boolean takeTickBeforeAnswer(final boolean handles) {
        if (this.acceptedTeleport == null || !this.handledBeforeAnswer) {
            return false;
        }
        this.handledBeforeAnswer = false;
        return !handles;
    }

    public void setPacketPosition(Vec3 position) {
        this.player.setPos(position.down(this.player.getPlayerYOffset()));
        player.nativeOriginY = position.y;
        player.boxFromPosition = true;
        // A place from the server wins over the search for the rider's place.
        player.pendingExit = null;
        player.drawnMove = Vec3.ZERO;
        player.insideUnloadedChunk = !player.compensatedWorld.isLoadedAt(player.nativePosition());
    }

    public void startInterpolation(Vec3 target) {
        this.interpolationTarget = target.clone();
        this.interpolationTicks = 3;
    }

    public void tickInterpolation() {
        if (this.interpolationTicks > 0) {
            this.interpolationTicks--;
        }
    }

    public void clearInterpolation() {
        this.interpolationTarget = null;
        this.interpolationTicks = 0;
    }

    private void clearTeleports() {
        // Ignore acknowledgments that arrive after a reset.
        this.generation++;
        this.acceptedTeleport = null;
        this.handledBeforeAnswer = false;
        this.dropTeleportTick();
        this.pendingTeleports = 0;
        this.pendingTeleportPosition = null;
        this.clearInterpolation();
    }

    /**
     * Resets all teleport state to a position that the server already established.
     */
    public void reset(Vec3 position) {
        this.clearTeleports();
        this.lastKnownValid = position.clone();
        this.pendingCorrections = 0;
        this.correctionCooldown = false;
        this.lastCorrectionTick = -1;
    }

    public void markCorrected() {
        this.lastCorrectionTick = player.tick;
    }

    public boolean correctedWithin(int ticks) {
        return this.lastCorrectionTick >= 0 && (player.tick - this.lastCorrectionTick) <= ticks;
    }

    public boolean isTeleporting() {
        return this.pendingTeleports > 0 || this.acceptedTeleport != null || this.interpolationTicks > 0;
    }

    public boolean hasPendingCorrection() {
        return this.pendingCorrections > 0;
    }

    public void addPendingCorrection() {
        this.pendingCorrections++;
    }

    public void removePendingCorrection() {
        if (this.pendingCorrections > 0) {
            this.pendingCorrections--;
        }
    }

    public void updateLastKnownValid(Vec3 position) {
        this.lastKnownValid = position.clone();
    }

    public void setCorrectionCooldown(boolean correctionCooldown) {
        this.correctionCooldown = correctionCooldown;
    }

    public void correct() {
        if (player.disableMitigations()) {
            return;
        }

        if (this.isTeleporting()) {
            Boar.debug(player.getSession().name() + ": [movement-debug] skipped correction reason=already-teleporting pending=" + this.pendingTeleports + " tick=" + player.tick, Boar.DebugMessage.WARNING);
            return;
        }

        if (this.hasPendingCorrection()) {
            Boar.debug(player.getSession().name() + ": [movement-debug] skipped correction reason=already-correcting pending=" + this.pendingCorrections + " tick=" + player.tick, Boar.DebugMessage.WARNING);
            return;
        }

        if (player.isMovementExempted()) {
            Boar.debug(player.getSession().name() + ": [movement-debug] skipped correction reason=movement-exempt tick=" + player.tick, Boar.DebugMessage.WARNING);
            return;
        }

        final CorrectPlayerMovePredictionPacket correction = new CorrectPlayerMovePredictionPacket();
        final boolean vehicleCorrection = this.player.getVehicleData() != null && this.player.getVehicleData().clientSimulatesRide && this.player.getVehicleData().boarSimulatesRide;
        final MovingBody body = vehicleCorrection ? this.player.getVehicleData().body : this.player.getOwnBody();
        correction.setPosition(body.nativePosition().add(0, vehicleCorrection ? 0 : 0.001f, 0).toVector3f());
        correction.setOnGround(vehicleCorrection ? this.player.getVehicleData().isOnGround() : this.player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));
        correction.setTick(player.simulationFrame);
        correction.setDelta(body.velocity().toVector3f());
        // A vehicle correction only works for a vehicle the client simulates. Other riders get a player correction: the client ignores a vehicle one.
        // The client puts the vehicle at this rotation, so ZERO would turn the boat.
        // The angular velocity is the boat's yaw velocity. Without it, the client keeps its own.
        if (!vehicleCorrection) {
            correction.setVehicleRotation(Vector2f.ZERO);
        } else {
            correction.setVehicleRotation(Vector2f.from(this.player.getVehicleData().actorRotation.pitch, this.player.getVehicleData().actorRotation.yaw));
            correction.setVehicleAngularVelocity(this.player.getVehicleData().yawVelocity);
        }
        correction.setPredictionType(vehicleCorrection ? PredictionType.VEHICLE : PredictionType.PLAYER);

        this.addPendingCorrection();
        if (this.player.getVehicleData() != null) {
            this.player.getVehicleData().boatTakeover = null;
        }
        this.correctionCooldown = true;
        this.player.sendLatencyStack(new MovementCorrectionAck());
        this.syncBlocks();
        this.syncMetadata();
        this.syncMovementSpeed();
        if (this.player.getVehicleData() != null && this.player.getVehicleData().type == VehicleType.HORSE) {
            this.player.getVehicleData().invalidateHorseJump();
            this.player.getVehicleData().invalidateHorseStand();
            var horse = this.player.compensatedWorld.getEntity(this.player.getVehicleData().vehicleRuntimeId);
            if (horse != null) {
                horse.getHorseGround().markUnknown();
            }
            if (!vehicleCorrection) {
                this.player.horseJumpInput.invalidate();
            }
        }
        this.player.getConnection().sendPacket(correction);
        if (Boar.getInstance().getPlatform().developerDebug()) {
            this.player.getSession().sendMessage("correction sent at sim tick " + correction.getTick());
        }
        Boar.debug(this.player.getSession().name() + ": [movement-debug] sent correction tick=" + this.player.tick + " simFrame=" + this.player.simulationFrame
                + " pos=" + correction.getPosition() + " delta=" + correction.getDelta()
                + " onGround=" + correction.isOnGround()
                + " boarSprinting=" + player.actorDataFlag.has(org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag.SPRINTING)
                + " clientVector=" + player.claim.motion() + " rawInput=" + player.input.moveVector().horizontalLength(), Boar.DebugMessage.WARNING);
    }

    private void syncBlocks() {
        final Vec3 pos = player.mover().position();
        final int minX = (int) Math.floor(pos.x - 0.05F), maxX = (int) Math.ceil(pos.x + 0.05F);
        final int minZ = (int) Math.floor(pos.z - 0.05F), maxZ = (int) Math.ceil(pos.z + 0.05F);

        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                final BoarChunk chunk = player.compensatedWorld.getChunk(chunkX, chunkZ);
                if (chunk == null || player.tick - chunk.loadedTick() < MIN_CHUNK_AGE_FOR_BLOCK_SYNC) {
                    Boar.debug(player.getSession().name() + ": [movement-debug] skipped block sync because chunk is new chunk=(" + chunkX + ", " + chunkZ + ")"  + " loadedTick=" + (chunk == null ? "none" : chunk.loadedTick()) + " tick=" + player.tick, Boar.DebugMessage.INFO);
                    return;
                }
            }
        }

        for (int x = minX; x <= maxX; x++) {
            for (int y = (int) Math.floor(pos.y - 0.05F); y <= (int) Math.ceil(pos.y + 0.05F); y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    player.ghostBlocks.syncBlock(Vector3i.from(x, y, z));
                }
            }
        }
    }

    // Resend the server's last flags for this player with the correction's tick, and Boar's state of the flags that the client's input changes, in the flag words the server has sent.
    // The client replays with these flags, so they must match what we predicted with.
    private void syncMetadata() {
        if (player.lastServerFlags.isEmpty() || player.getVehicleData() != null) {
            return;
        }

        final EnumMap<EntityFlag, Boolean> flags = new EnumMap<>(player.lastServerFlags);
        final Set<EntityFlag> sent = ActorDataFlagComponent.completeWords(flags).keySet();
        for (final EntityFlag flag : INPUT_FLAGS) {
            // With Boar's state, the replay would bring back a pose that the server ends in a packet the client has not answered.
            if (sent.contains(flag) && !(POSES.contains(flag) && player.waitsForServerFlag(flag))) {
                flags.put(flag, player.actorDataFlag.has(flag));
            }
        }

        final SetEntityDataPacket packet = new SetEntityDataPacket();
        packet.setRuntimeEntityId(player.runtimeEntityId);
        packet.getMetadata().putFlags(flags);
        // The replay would bring back the size of the corrected tick, and the client would keep it.
        for (final PlayerMetadataAck metadata : player.unansweredServerMetadata) {
            putIfNamed(packet, EntityDataTypes.WIDTH, metadata.width());
            putIfNamed(packet, EntityDataTypes.HEIGHT, metadata.height());
            putIfNamed(packet, EntityDataTypes.SCALE, metadata.scale());
        }
        packet.setTick(player.simulationFrame);

        this.player.getConnection().sendPacket(packet);
    }

    private static <T> void putIfNamed(final SetEntityDataPacket packet, final EntityDataType<T> type, final T value) {
        if (value != null) {
            packet.getMetadata().putType(type, value);
        }
    }

    private void syncMovementSpeed() {
        if (player.getVehicleData() != null) {
            return;
        }
        final AttributeInstance movement = player.attributes.get(Attribute.MOVEMENT);
        final AttributeData last = player.lastMovementAttribute;
        final float min = last == null ? 0.0F : last.getMinimum();
        final float max = last == null ? Float.MAX_VALUE : last.getMaximum();

        final UpdateAttributesPacket packet = new UpdateAttributesPacket();
        packet.setRuntimeEntityId(player.runtimeEntityId);
        // Send our modifiers too (like the sprint boost). The client drops all of its modifiers on this packet, and it can
        // only remove a modifier later (e.g. when it stops sprinting) if it has it.
        final List<AttributeModifierData> modifiers = new ArrayList<>(movement.getModifiers());
        packet.setAttributes(new ArrayList<>(List.of(new AttributeData(Attribute.MOVEMENT.getIdentifier(), min, max, player.getSpeed(),
                last == null ? min : last.getDefaultMinimum(), last == null ? max : last.getDefaultMaximum(), movement.getBaseValue(), modifiers))));
        packet.setTick(player.simulationFrame);

        this.player.getConnection().sendPacket(packet);
    }

    public static void applyTeleportAccept(BoarPlayer player, TeleportAcceptAck ack) {
        player.getTeleportUtil().accept(ack.data(), ack.generation());
    }

    public static void applyMovementCorrection(BoarPlayer player, MovementCorrectionAck ack) {
        player.getTeleportUtil().removePendingCorrection();
        player.getTeleportUtil().markCorrected();
    }
}
