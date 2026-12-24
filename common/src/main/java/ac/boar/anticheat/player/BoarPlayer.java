package ac.boar.anticheat.player;

import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.entity.component.PredictedMovementComponent;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.ack.BoarAcknowledgmentTransport;
import ac.boar.anticheat.ack.BoarBatchedAcknowledgmentTransport;
import ac.boar.anticheat.check.api.holder.CheckHolder;
import ac.boar.anticheat.collision.util.CuboidBlockIterator;
import ac.boar.anticheat.compensated.CompensatedInventory;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.validator.place.GhostBlocks;
import ac.boar.anticheat.compensated.world.CompensatedWorldImpl;
import ac.boar.anticheat.content.GameContent;
import ac.boar.anticheat.data.EntityDimensions;
import ac.boar.anticheat.data.Fluid;
import ac.boar.anticheat.data.FluidState;
import ac.boar.anticheat.data.PlayerItemInUse;
import ac.boar.anticheat.data.PlayerSleep;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.enchantment.Enchantment;
import ac.boar.anticheat.fault.Fault;
import ac.boar.mappings.block.Blocks;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.player.accessor.InventoryAccessor;
import ac.boar.anticheat.player.data.HorseJumpInput;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.PlayerBody;
import ac.boar.anticheat.player.data.PlayerData;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.ticker.base.EntityTicker;
import ac.boar.anticheat.prediction.vehicle.FollowerHistory;
import ac.boar.anticheat.prediction.vehicle.PositionPassenger;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.util.LatencyUtil;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.MovementTrace;
import ac.boar.anticheat.util.block.specific.PowderSnowBlock;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Mutable;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.anticheat.validator.blockbreak.BlockBreak;
import ac.boar.anticheat.validator.inventory.ItemTransactionValidator;
import ac.boar.api.anticheat.model.MessageRecipient;
import ac.boar.api.anticheat.model.NetworkSession;
import ac.boar.mappings.block.BlockMappings;
import ac.boar.mappings.entity.EntityDefinition;
import ac.boar.mappings.entity.EntityDefinitions;
import ac.boar.mappings.entity.EntityTypes;
import ac.boar.protocol.PacketInjector;
import io.netty.util.ReferenceCountUtil;
import lombok.Getter;
import lombok.Setter;
import lombok.SneakyThrows;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.TrigMath;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.codec.v975.Bedrock_v975;
import ac.boar.protocol.BoarConnection;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BoarPlayer extends PlayerData {
    @Getter
    private final NetworkSession session;
    @Getter
    private final BoarConnection connection;
    @Getter
    private final InventoryAccessor inventoryAccessor;

    public long runtimeEntityId, uniqueEntityId;
    public long acceptedInputCount, acceptedInputEpoch;
    // Kept here, not in VehicleData. VehicleData is replaced on each ride, so swapping between boats cannot skip the takeover grant cooldown.
    public long lastAcceptedBoatTakeoverInput = Long.MIN_VALUE;
    public final HorseJumpInput horseJumpInput = new HorseJumpInput();
    // Players from the player list, by uuid, with their unique entity id. Used before their entity is spawned.
    public final Map<UUID, Long> listedPlayers = new HashMap<>();

    // Players count differently than mobs in the passenger order of a vehicle.
    public boolean isPlayerEntity(final long uniqueId) {
        if (uniqueId == this.uniqueEntityId || this.listedPlayers.containsValue(uniqueId)) {
            return true;
        }

        final EntityCache cache = this.compensatedWorld.getTrackedEntityByUniqueId(uniqueId);
        return cache != null && cache.getType().is(EntityTypes.PLAYER);
    }

    // Null when Boar does not track the vehicle, or when the server has given its runtime ID to another actor.
    public EntityCache serverVehicle() {
        final EntityCache vehicle = this.serverVehicleId != null ? this.compensatedWorld.getTrackedEntityByUniqueId(this.serverVehicleId) : null;
        return vehicle != null && vehicle.getUniqueId() == this.serverVehicleId ? vehicle : null;
    }

    // When the current input arrived (in nanoseconds). We use it as the client tick time.
    public long inputArrivalNs;
    public final FollowerHistory.ArrivalClock followerArrivalClock = new FollowerHistory.ArrivalClock();
    private static final float FOLLOWER_TICK_DISTANCE_SQUARED = 8.0F * 8.0F;
    private static final float PREDICTED_MOVEMENT_TICK_DISTANCE_SQUARED = 16.0F * 16.0F;
    private final PredictedMovementComponent.InputClock inputClock = new PredictedMovementComponent.InputClock();
    // From our SEAT_OFFSET metadata: where we sit relative to the vehicle we ride.
    public Vector3f seatOffset = Vector3f.ZERO;

    @Getter
    private final PlayerBody ownBody = new PlayerBody(this);

    @Getter
    private final TeleportUtil teleportUtil = new TeleportUtil(this);

    @Getter
    private final CheckHolder checkHolder = new CheckHolder(this);

    @Getter
    private final LatencyUtil latencyUtil = new LatencyUtil(this);

    // Records each tick of the movement prediction. Flushed to the log on a prediction failure.
    @Getter
    private final MovementTrace movementTrace = new MovementTrace(this);

    @Getter
    @Setter
    private BoarAcknowledgmentTransport ackTransport;

    // Platform-provided replay hook. The default platform installs BoarHandlerAdaptor here
    // (see BoarPlayerManager#installHandlers); platforms that bridge their own packet-event
    // stream must install their own injector, or injectClientPacket drops every packet.
    @Setter
    private PacketInjector packetInjector;

    // Lag compensation
    public final CompensatedWorldImpl compensatedWorld = new CompensatedWorldImpl(this);
    public final GhostBlocks ghostBlocks = new GhostBlocks(this);
    public final CompensatedInventory compensatedInventory = new CompensatedInventory(this);

    // Validation
    public BlockBreak blockBreak;
    public final ItemTransactionValidator transactionValidator = new ItemTransactionValidator(this);

    @Getter
    private final PlayerItemInUse itemInUse = new PlayerItemInUse(this);

    public final PlayerSleep sleep = new PlayerSleep(this);

    // The /boar debug command writes this from another thread.
    @Getter
    private final Map<UUID, MessageRecipient> trackedDebugPlayers = new ConcurrentHashMap<>();

    // With mitigations off, Boar still runs its checks and reports violations, but does not correct, set back or kick the player for what it finds. It still cancels or holds a few packets.
    // Volatile, as a platform can switch it from another thread.
    @Setter
    private volatile boolean disableMitigations;

    public ScheduledFuture<?> future;

    private boolean timedOut;
    // The latency packets sent before this time count as sent then, so that a player the platform moved to another server gets a full wait there.
    private long latencyWaitFrom;
    private final AtomicBoolean removedForFaults = new AtomicBoolean();

    // The routes of packets to the client that run now, nested when Boar sends a packet of its own during one.
    // With mitigations on, the acknowledgments they queue reach the transport once their packet goes on, so that a packet dropped for a step that threw takes them with it.
    private int serverRoutes;
    private boolean holdingAcknowledgments;
    private final List<RouteAcknowledgment> routeAcknowledgments = new ArrayList<>();
    // Acknowledgments that a flush in the middle of their route sent before their packet was dropped.
    private final Set<Acknowledgment> voidedAcknowledgments = Collections.newSetFromMap(new IdentityHashMap<>());

    @SneakyThrows
    public BoarPlayer(NetworkSession session, BoarConnection connection, GameContent gameContent, InventoryAccessor inventoryAccessor, boolean disableMitigations) {
        super(gameContent);

        this.session = session;
        this.connection = connection;
        this.disableMitigations = disableMitigations;

        this.inventoryAccessor = inventoryAccessor;
    }

    void serverTick() {
        if (!this.getLatencyUtil().hasInFlight()) {
            // If acks are pending, the next outbound batch flush emits an NSL covering them — skip the keepalive to avoid an extra wire ping.
            // The BedrockPeer ticks every 50ms so the flush will happen well before any timeout threshold.
            if (this.ackTransport instanceof BoarBatchedAcknowledgmentTransport batched && batched.hasPending()) {
                return;
            }
            sendLatencyStack();
            return;
        }

        // The oldest latency packet that waits, not the last answer, so that a client that answers every packet late but within the wait stays.
        final long oldest = this.getLatencyUtil().oldestPendingMs();
        if (!this.timedOut && oldest != 0 && System.currentTimeMillis() - Math.max(oldest, this.latencyWaitFrom) > Boar.getConfig().maxLatencyWait()) {
            this.timedOut = true;
            // A timeout is not a cheat. Only remove the player from this server, so a proxied
            // network can send them to a fallback server instead of closing the connection.
            this.session.disconnectFromServer(Boar.getInstance().getAlertManager().getPrefix() + " Timed out!");
        }
    }

    public boolean isClosed() {
        return this.session.isClosed();
    }

    /**
     * Register an acknowledgment to be associated with the current Bedrock batch.
     */
    public void sendLatencyStack(Acknowledgment ack) {
        if (!this.hold(ack, true)) {
            this.ackTransport.send(ack);
        }
    }

    /**
     * Emit a keepalive ping (no acknowledgment). Used by {@code serverTick} for liveness
     * detection when the server is idle and not sending packets
     */
    public void sendLatencyStack() {
        this.ackTransport.keepalive();
    }

    /**
     * Register an acknowledgment to ride the next outbound bedrock batch's injected NSL. Identical
     * semantics to {@link #sendLatencyStack(Acknowledgment)} under the default batched transport.
     */
    public void queueAcknowledgment(Acknowledgment ack) {
        if (!this.hold(ack, false)) {
            this.ackTransport.attach(ack);
        }
    }

    private boolean hold(Acknowledgment ack, boolean fresh) {
        if (!this.holdingAcknowledgments || !this.inServerRoute()) {
            return false;
        }
        this.routeAcknowledgments.add(new RouteAcknowledgment(ack, fresh));
        return true;
    }

    // Removes this acknowledgment from the voided ones, and says whether it was there.
    public boolean takeVoided(Acknowledgment ack) {
        return !this.voidedAcknowledgments.isEmpty() && this.voidedAcknowledgments.remove(ack);
    }

    // Whether a route of a packet to the client runs now.
    public boolean inServerRoute() {
        return this.serverRoutes > 0;
    }

    /**
     * Begins the route of a packet to the client.
     *
     * @param hold whether the acknowledgments wait for the end of the route, which the outermost route decides
     * @return what {@link #endServerRoute} takes
     */
    public int beginServerRoute(boolean hold) {
        if (this.serverRoutes == 0) {
            this.holdingAcknowledgments = hold;
        }
        this.serverRoutes++;
        return this.routeAcknowledgments.size();
    }

    // Ends the route that beginServerRoute began. A dropped packet's acknowledgments are discarded, but not those of the packets Boar sent during its route, which went out.
    public void endServerRoute(int start, boolean dropped) {
        final boolean outermost = --this.serverRoutes == 0;
        if (start == this.routeAcknowledgments.size()) {
            return;
        }
        final List<RouteAcknowledgment> route = this.routeAcknowledgments.subList(start, this.routeAcknowledgments.size());
        if (dropped) {
            for (final RouteAcknowledgment acknowledgment : route.reversed()) {
                if (acknowledgment.kept) {
                    continue;
                }
                if (acknowledgment.sent) {
                    this.voidedAcknowledgments.add(acknowledgment.ack);
                }
                try {
                    acknowledgment.ack.discard(this);
                } catch (Throwable t) {
                    this.fault("discard of " + acknowledgment.ack.getClass().getSimpleName(), null, t, Fault.Action.STATE_LOST, true);
                }
            }
            route.removeIf(acknowledgment -> !acknowledgment.kept);
        }
        if (!outermost) {
            route.forEach(acknowledgment -> acknowledgment.kept = true);
            return;
        }
        final List<RouteAcknowledgment> ended = List.copyOf(this.routeAcknowledgments);
        this.routeAcknowledgments.clear();
        ended.forEach(this::send);
    }

    // Gives the transport the acknowledgments held so far, so that a flush in the middle of a route still carries them.
    public void handOverHeldAcknowledgments() {
        if (this.inServerRoute()) {
            List.copyOf(this.routeAcknowledgments).forEach(this::send);
        }
    }

    private void send(RouteAcknowledgment acknowledgment) {
        if (acknowledgment.sent) {
            return;
        }
        acknowledgment.sent = true;
        if (acknowledgment.fresh) {
            this.ackTransport.send(acknowledgment.ack);
        } else {
            this.ackTransport.attach(acknowledgment.ack);
        }
    }

    // fresh: queued with sendLatencyStack, not queueAcknowledgment. kept: of a packet Boar sent during the route. sent: already given to the transport.
    private static final class RouteAcknowledgment {
        private final Acknowledgment ack;
        private final boolean fresh;
        private boolean kept, sent;

        private RouteAcknowledgment(Acknowledgment ack, boolean fresh) {
            this.ack = ack;
            this.fresh = fresh;
        }
    }

    /**
     * Replay a Bedrock packet inbound as if the client had just sent it. Used to forward
     * an attack (or any other inbound packet) that was previously cancelled by a check.
     * The synthetic packet skips Boar's pipeline on its way downstream, so the
     * caller is responsible for any prior processing in the pipeline.
     */
    public void injectClientPacket(BedrockPacket packet) {
        if (this.packetInjector == null) {
            // A missing injector is a platform wiring bug — the packet a check approved for
            // replay is lost. Log it so the drop is visible, and release the caller's reference.
            Boar.debug("injectClientPacket: dropped " + packet.getClass().getSimpleName() + " for player " + getSession().name() + ": packet injector is null", Boar.DebugMessage.WARNING);
            ReferenceCountUtil.safeRelease(packet);
            return;
        }
        this.packetInjector.injectClientPacket(packet);
    }

    // The client does not move the player or let it jump while the player is dead, sleeps, or has the server's NO_AI flag once the client has it. Asleep or frozen it still sends the keys held, but a dead player's client sends no input.
    // Servers use NO_AI to freeze players, such as Dragonfly's Player#SetImmobile before a duel starts.
    public boolean isImmobile() {
        return this.actorDataFlag.has(EntityFlag.NO_AI) || this.sleep.isAsleep() || this.isDead();
    }

    public boolean isDead() {
        return this.attributes.get(Attribute.HEALTH).getValue() <= 0;
    }

    // Player::die (10944c660) gets a sleeping player up, and makes the box this small until the server sends a size.
    public void die() {
        this.sleep.stop();
        this.requestBox(0.2F, 0.2F);
    }

    // A box the client sets by itself. A size of the server from the same tick wins over it, also one that came before it.
    public void requestBox(final float width, final float height) {
        if (this.sizeTick != this.tick) {
            this.synchedWidth = width;
            this.synchedHeight = height;
            this.updateBox(1.62F);
        }
    }

    // The client's PassengerComponent: a ride of an actor the client has, or a static seat. A link to an actor the client does not have makes no passenger.
    public boolean isPassenger() {
        return this.staticSeat != null || this.getVehicleData() != null && this.getVehicleData().mountedEntity != null;
    }

    public boolean isMovementExempted() {
        try {
            return this.session.hasPermission("boar.exempt");
        } catch (Exception e) {
            this.fault("exempt permission check", e);
            return false;
        }
    }

    public void fault(String place, Throwable cause) {
        this.fault(place, null, cause);
    }

    // detail tells more about this one fault. Faults with different details are still counted together.
    public void fault(String place, String detail, Throwable cause) {
        Boar.getInstance().getFaultRegistry().dispatch(Fault.of(this, place, detail, cause, Fault.Action.NONE, this.inServerRoute()));
    }

    // For a state that must not occur. Nothing is thrown, so the detail ends with the line that called this.
    public void fault(String place, String detail) {
        final String line = StackWalker.getInstance().walk(frames -> frames.skip(1).findFirst()).map(frame -> " at " + frame.toStackTraceElement()).orElse("");
        this.fault(place, detail + line, (Throwable) null);
    }

    // serverPacket: the fault came from a packet to the client, also when no route of one runs now.
    public void fault(String place, String detail, Throwable cause, Fault.Action action, boolean serverPacket) {
        Boar.getInstance().getFaultRegistry().dispatch(Fault.of(this, place, detail, cause, action, serverPacket));
    }

    // Sends the player off the server, once, because Boar's own errors leave its model of the player wrong. A player with mitigations off stays.
    public void removeForFaults(String lastKind) {
        if (this.disableMitigations || !this.removedForFaults.compareAndSet(false, true)) {
            return;
        }
        Boar.getInstance().getPlatform().logger().warn("Boar removed " + this.session.name() + " for faults, the last one: " + lastKind);
        Boar.getInstance().getAlertManager().alert("§7Removed§3 " + this.session.name() + "§7 for faults, the last one:§6 " + lastKind);
        this.session.disconnectFromServer(Boar.getInstance().getAlertManager().getPrefix() + " Something went wrong. Please join again.");
    }

    // For a player the platform moved to another server: the player's ride, Boar's timeout, its removal and the player's fault counts were about the last one.
    public void serverChanged() {
        this.serverVehicleId = null;
        this.timedOut = false;
        this.removedForFaults.set(false);
        this.latencyWaitFrom = System.currentTimeMillis();
        Boar.getInstance().forgetFaults(this);
    }

    public boolean disableMitigations() {
        return this.disableMitigations;
    }

    // Actor::isInWaterOrRain (0x108cca850) tests from the actor's own position, which for a rider is its seat.
    // Boar has no biomes, so rain falls everywhere in the overworld, and only a full vanilla block over the top of the player's box is a roof.
    public boolean isInWaterOrRain() {
        final VehicleData vehicle = this.getVehicleData();
        if (this.hasWaterFlag()) {
            return true;
        }
        final boolean rain = this.rainLevel > 0.2F && this.compensatedWorld.getDimension() == Dimension.OVERWORLD;
        // The client runs a new link in its next tick, so until its first ride input it may still be where it was, with the water flag it had there.
        if (vehicle != null && vehicle.seatedAtLink && vehicle.riderPrevFeet != null) {
            final Vec3 before = vehicle.riderPrevFeet.up(this.getPlayerYOffset());
            if (vehicle.waterFlagBeforeLink || rain && this.openToTheSky(before.x, before.y, before.z)) {
                return true;
            }
        }
        if (!rain) {
            return false;
        }
        final Vec3 eyes = vehicle != null && vehicle.riderSeat != null ? vehicle.riderSeat : this.stateVector.position.up(this.getPlayerYOffset());
        if (this.openToTheSky(eyes.x, eyes.y, eyes.z)) {
            return true;
        }
        if (vehicle == null || !vehicle.pendingLeave) {
            return false;
        }
        // A client that left on its own stands about a block from the seat while Boar waits for the leave, so its claim counts within 1.5 blocks, from the seat's height.
        final Vec3 claim = this.claim.position();
        final float dx = claim.x - eyes.x, dz = claim.z - eyes.z;
        return dx * dx + dz * dz <= 1.5F * 1.5F && this.openToTheSky(claim.x, eyes.y, claim.z);
    }

    // Whether the client has the WasInWaterFlag now, on foot or riding.
    public boolean hasWaterFlag() {
        final VehicleData vehicle = this.getVehicleData();
        return vehicle == null ? this.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) : this.riderInWater(vehicle);
    }

    // Boar keeps the WasInWaterFlag only on foot. The client's rider has it when its box at the seat touches water, and never in a boat (InWaterSensingSystem::doInWaterSensing, 0x104a53828).
    // While a leave is pending the client may already stand beside the boat with its own flag, so a boat rider's box at the seat counts then.
    private boolean riderInWater(final VehicleData vehicle) {
        return (vehicle.type != VehicleType.BOAT || vehicle.pendingLeave) && new EntityTicker(this).touchesWater(this.aabbShape.boundingBox);
    }

    // Weather::isPrecipitatingAt (0x109d79fa8) at the block the box height over the actor's position, which is where Actor::isInWaterOrRain asks it.
    private boolean openToTheSky(final float eyeX, final float eyeY, final float eyeZ) {
        final int x = GenericMath.floor(eyeX), z = GenericMath.floor(eyeZ);
        for (int y = GenericMath.floor(eyeY + this.dimensions.height()); y < this.compensatedWorld.getHeightY(); y++) {
            final BoarBlockState state = this.compensatedWorld.getBlockState(x, y, z, 0);
            // Boar does not know whether the barrier and invisible bedrock stop rain on the client.
            if (state.isVanilla() && state.isFullBlock() && !state.block().is(Blocks.BARRIER) && !state.block().is(Blocks.INVISIBLE_BEDROCK)) {
                return false;
            }
        }
        return true;
    }

    public void kick(String reason) {
        if (this.disableMitigations) {
            return;
        }

        disconnect(reason);
    }

    private void disconnect(String reason) {
        this.session.disconnect(Boar.getInstance().getAlertManager().getPrefix() + " " + reason);
    }

    // Prediction related method
    public void tick() {
        this.followerArrivalClock.observe(this.inputArrivalNs, this.tick);
        try {
            for (final EntityCache cache : this.compensatedWorld.getEntities().values()) {
                cache.getHorseJumpEffect().tick();
                final boolean localBoat = cache.isLocallySimulatedBoat();
                cache.setControlledBoatStep(null);
                cache.setFollowerTickStart(cache.getCurrent() == null ? null : cache.actorPose(cache.getCurrent().getPos()));
                if (cache.getCurrent() != null) {
                    if (localBoat && (this.getVehicleData().ticks == 0 || this.getVehicleData().needsVehicleRestart)) {
                        cache.prepareBoatControlTick();
                    }
                    final int interpolationSteps = cache.tickCurrent();
                    if (localBoat && interpolationSteps > 0) {
                        cache.setControlledBoatStep(new EntityCache.ControlledBoatStep(this.tick, cache.getCurrent().getPos().clone(),
                                cache.getCurrent().getBoundingBox(), cache.getActorPitch(), cache.getActorYaw()));
                    }
                }
            }
        } catch (Exception e) {
            this.fault("entity tick", e);
        }
    }

    // AuthInput handles a trusted dismount first, then this runs. Normal entity interpolation (smooth movement) still runs earlier.
    // rideHeld: the client has left the vehicle it steered, and Boar waits for the dismount teleport.
    public void tickFollowerHistories(final boolean rideHeld) {
        final boolean clockSlipped = this.inputClock.slipped(this.inputArrivalNs, this.tick);
        final Vec3 position = this.stateVector.position;
        try {
            for (final EntityCache cache : this.compensatedWorld.getEntities().values()) {
                final FollowerHistory history = cache.getFollowerHistory();
                final boolean riding = this.getVehicleData() != null && this.getVehicleData().vehicleRuntimeId == cache.getRuntimeId();
                // A far actor's moves are not ticked. They resync when it comes close.
                final PredictedMovementComponent predictedMovement = cache.getPredictedMovement();
                if (predictedMovement != null && predictedMovement.latestMoveDistanceSquared(position.x, position.y, position.z) <= PREDICTED_MOVEMENT_TICK_DISTANCE_SQUARED) {
                    predictedMovement.tick(this.getLatencyUtil().answerWaitNs(), this.tick, clockSlipped);
                }
                // The client counts the ticks under water of every boat, not only of the one this player steers.
                if (cache.getVehicleType() == VehicleType.BOAT && cache.getCurrent() != null && (rideHeld || !cache.isLocallySimulatedBoat() || this.getVehicleData().useDriverSwitchTick(this.tick))) {
                    cache.countBoatUnderWater(cache.getBoatBuoyancy().probe(this, cache.getCurrent().getPos().up(cache.getYOffset())));
                }
                // The client shows its own moves of a vehicle it rides or steers, not the server's.
                if (predictedMovement != null && (riding || cache.isLocallySimulatedBoat())) {
                    predictedMovement.distrust();
                }
                // Tick all boats, nearby other vehicles, and the vehicle we ride.
                // A vehicle we used to control also needs its control-end entry after a far dismount.
                // Other far histories resync when they come close.
                // Whether we control this boat is decided after AuthInput's trusted dismount.
                if (cache.isLocallySimulatedBoat() && cache.getCurrent() != null) {
                    if (this.getVehicleData().useDriverSwitchTick(this.tick)) {
                        this.tickDriverSwitch(cache);
                        continue;
                    }
                    if (this.getVehicleData().ticks == 0 || this.getVehicleData().needsVehicleRestart) {
                        cache.captureBoatControlStartPose(history);
                    }
                    cache.resetToLocalControl(history);
                    continue;
                }
                // Near means near the shown pose OR the newest server move. The shown pose alone is not enough: it only moves while the history ticks.
                // After a teleport into range it stays at the old place, the history never ticks, and the first tick (the mount) resyncs with a box
                // over the whole teleport path. In-game testing showed this for horse mounts soon after a long teleport.
                if (history != null && (riding || history.isLocallyPredicted() || cache.getVehicleType() == VehicleType.BOAT
                        || history.distanceSquared(position.x, position.y, position.z) <= FOLLOWER_TICK_DISTANCE_SQUARED
                        || history.latestMoveDistanceSquared(position.x, position.y, position.z) <= FOLLOWER_TICK_DISTANCE_SQUARED)) {
                    this.tickRemoteFollowerHistory(cache, history, false);
                }
            }
        } catch (Exception e) {
            this.fault("follower history tick", e);
        }
    }

    public void tickDriverSwitch(final EntityCache cache) {
        final FollowerHistory history = cache.getFollowerHistory();
        if (history != null) {
            this.tickRemoteFollowerHistory(cache, history, true);
        } else {
            cache.beginDriverSwitchTick(null);
        }
        cache.finishDriverSwitchTick(history);
    }

    private void tickRemoteFollowerHistory(final EntityCache cache, final FollowerHistory history, final boolean duringDriverSwitch) {
        if (cache.getVehicleType() == VehicleType.BOAT && cache.getCurrent() != null) {
            if (history.isLocallyPredicted()) {
                if (duringDriverSwitch) {
                    cache.beginDriverSwitchTick(history);
                }
                final FollowerHistory.ActorPose actor = cache.actorPose(cache.getCurrent().getPos());
                // The fallback keeps using the existing interpolator. Its forced-completion queue is not modeled yet.
                final var interpolator = cache.getCurrent().getInterpolator();
                final Vec3 target = interpolator.getTargetPos();
                final var angles = cache.getPendingServerAngles();
                final FollowerHistory.ActorPose pendingTarget = target == null ? null : new FollowerHistory.ActorPose(
                        target.x, target.y + cache.getYOffset(), target.z,
                        angles == null ? actor.pitch() : angles.pitch(),
                        angles == null ? actor.yaw() : angles.yaw(),
                        angles == null ? actor.headYaw() : angles.headYaw(),
                        actor.onGround());
                history.resumeRemoteTick(this.inputArrivalNs, this.getLatencyUtil().nowLowerBoundNs(), this.tick, cache.getFollowerTickStart(), actor,
                        pendingTarget, interpolator.getStep());
                return;
            }
        }
        if (history.hasTicked() && !history.tickedLast(this.tick)) {
            history.resync(this.inputArrivalNs, this.getLatencyUtil().nowLowerBoundNs());
        }
        // A resync can change the history's target and steps left (remaining). It runs before this normal step.
        if (duringDriverSwitch) {
            cache.beginDriverSwitchTick(history);
        }
        history.tick(this.inputArrivalNs, this.getLatencyUtil().nowLowerBoundNs(), this.tick);
    }

    // TickMobEffectsSystem::_tickMobEffects (1051fa88c)
    public void tickEffects() {
        for (final Effect effect : List.copyOf(this.mobEffects.activeEffects.keySet())) {
            if (this.getEffect(effect).tick()) {
                this.removeEffect(effect);
            }
        }
    }

    public void postTick() {
        this.movementEffects.glideBoostTicks--; // Glide boost should tick regardless if the player is gliding or not!
        this.movementEffects.geyserBoostTicks--;
        this.movementEffects.dolphinBoostTicks--;
        this.getItemInUse().postTick();
    }

    @Override
    public void setPos(final Vec3 vec3, final boolean prev) {
        super.setPos(vec3, prev);
        this.nativeOriginY = this.getPlayerYOffset() + vec3.y; // done in FinalizeMoveSystemImpl::tickFinalizeMoveSystem
    }

    // The client's box is the synched width and height times SCALE, each side at least 0.005, and it keeps its box for a width of 1e9 or more (UpdateBoundingBox::baseSetSize).
    public void updateBox(final float eyeHeight) {
        final float width = Math.max(this.synchedWidth * this.synchedScale - 1.0E-4F, 0.005F);
        if (width < 1.0E9F) {
            this.setDimensions(EntityDimensions.fixed(width, Math.max(this.synchedHeight * this.synchedScale, 0.005F)).withEyeHeight(eyeHeight));
            this.setBoundingBox(PositionPassenger.feet(this));
        }
    }

    // The position as the client holds it and sends it.
    public Vec3 nativePosition() {
        return new Vec3(this.stateVector.position.x, this.nativeOriginY, this.stateVector.position.z);
    }

    // The body the last input describes, which Boar checks against it.
    public MovingBody judged() {
        return this.claim.vehicle() ? this.mover() : this.ownBody;
    }

    // The body the player's inputs move: the vehicle's while Boar simulates the vehicle the player drives, else the player's own.
    public MovingBody mover() {
        final VehicleData vehicle = this.getVehicleData();
        return vehicle != null && vehicle.boarSimulatesRide ? vehicle.body : this.ownBody;
    }

    public float getPositionUlp() {
        final MovingBody body = this.judged();
        return Math.max(Math.max(Math.ulp(body.position().x), Math.ulp(body.position().z)), Math.max(Math.ulp(this.claim.position().x), Math.ulp(this.claim.position().z)));
    }

    // An offset below this is accepted: the acceptance threshold plus one float step at the position (getPositionUlp).
    public float getPosAcceptanceLimit() {
        return this.getPosAcceptanceThreshold() + this.getPositionUlp();
    }

    // Whether the claim is of the body Boar checks, so that body may take it. It is not when the client sends the position of a vehicle Boar does not simulate.
    public boolean claimInStateForm() {
        return !this.claim.vehicle() || this.mover() != this.ownBody;
    }

    // MovePlayer, Respawn and ChangeDimension positions for ourselves use this Y offset, even while riding.
    public float getPlayerYOffset() {
        return EntityDefinitions.PLAYER.find().map(EntityDefinition::offset).orElse(0.0f);
    }

    public float getFrictionInfluencedSpeed(float slipperiness) {
        if (this.entityContext.hasComponent(OnGroundFlagComponent.TYPE)) {
            // GroundTravelTypeSystem::calcMoveRelativeSpeed - soul sand (without Soul Speed) only raises the friction used here, not the friction that slows velocity down at the end of the tick.
            float friction = slipperiness;
            if (this.compensatedWorld.getBlockState(this.getBlockPosBelowThatAffectsMyMovement(), 0).is(Blocks.SOUL_SAND) &&
                    !CompensatedInventory.getEnchantments(this.compensatedInventory.armorContainer.getBacking(3).getData()).containsKey(Enchantment.SOUL_SPEED)) {
                friction *= 1.225F;
            }

            float f = friction * 0.91F;
            if (f == 0.0F) {
                f = 0.54600006F;
            }
            final float ratio = 0.54600006F / f;
            return ratio * ratio * ratio * this.getSpeed();
        }

        return this.actorDataFlag.has(EntityFlag.SPRINTING) ? 0.026F : 0.02F;
    }

    // The speed a tick of a flight adds (MobMovementSpeed::tickPlayerFlyingSpeed 105b87178)
    public float getFlyingSpeed() {
        return this.abilities.getFlySpeed() * (this.actorDataFlag.has(EntityFlag.SPRINTING) ? 2 : 1);
    }

    // The part of its horizontal velocity the player keeps at the end of a tick. The friction is the block's under the player, or 1 in the air. The override is the FrictionModifierOverrideComponent, or null.
    // MobMovementFriction::tickNormalFriction (105b713bc on the ground, 105b738f4 in the air and 105b756a4 in a flight)
    public float getHorizontalDrag(final float friction, final boolean flying, final Float override) {
        if (override != null) {
            return friction * override * 0.91F;
        }
        // With the legacy flag the client sets a player's friction modifier back to 1 in every tick (ResetLegacyPlayerFrictionModifierSystem 104bf0de8). A client before 1.26.20 always moves as with the flag.
        if (this.actorDataFlag.has(EntityFlag.USES_LEGACY_FRICTION) || this.session.protocolVersion() < Bedrock_v975.CODEC.getProtocolVersion()) {
            return friction * 0.91F;
        }
        final float lost = (1 - friction) * this.attributes.get(flying ? Attribute.AIR_DRAG_MODIFIER : Attribute.FRICTION_MODIFIER).getValue();
        return (1 - Math.max(0, Math.min(lost, 1))) * this.getAirDrag(0.91F);
    }

    // The part of its vertical velocity the player keeps at the end of a tick on the ground or in the air
    // MobMovementDrag::tickApplyGroundVerticalDrag (105b693d4) and tickApplyAirVerticalDrag (105b69e88)
    public float getVerticalDrag() {
        return this.actorDataFlag.has(EntityFlag.HAS_GRAVITY) ? this.getAirDrag(0.98F) : 1;
    }

    // The part of a velocity the player keeps in the air, where it keeps this part with an air drag modifier of 1
    public float getAirDrag(final float kept) {
        return 1 - Math.max(0, Math.min((1 - kept) * this.attributes.get(Attribute.AIR_DRAG_MODIFIER).getValue(), 1));
    }

    public BoarBlockState getInBlockState() {
        if (this.inBlockState == null) {
            this.inBlockState = this.compensatedWorld.getBlockState(this.stateVector.position.toVector3i(), 0);
        }

        return this.inBlockState;
    }

    public boolean onClimbable() {
        return BlockMappings.get().getClimbableBlocks().contains(this.getInBlockState().block());
    }

    // A climbable block at the feet, or powder snow the player can walk on
    public boolean climbs(final Vec3 feet) {
        final BoarBlockState state = this.compensatedWorld.getBlockState(feet.toVector3i(), 0);
        return BlockMappings.get().getClimbableBlocks().contains(state.block()) || state.is(Blocks.POWDER_SNOW) && PowderSnowBlock.canEntityWalkOnPowderSnow(this);
    }

    // In scaffolding, or in powder snow the player can walk on, and not on the way down through it
    public boolean ascends() {
        return (this.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING) || this.actorDataFlag.has(EntityFlag.IN_ASCENDABLE_BLOCK)) && !this.actorDataFlag.has(EntityFlag.DESCEND_THROUGH_BLOCK);
    }

    public float getJumpPower() {
        // MobJumpFromGroundSystemImpl::mobJumpFromGround (104af3bd0)
        return (PlayerData.JUMP_HEIGHT + this.getJumpBoostPower()) * this.getBlockJumpFactor();
    }

    public float getJumpBoostPower() {
        return this.hasEffect(Effect.JUMP_BOOST) ? 0.1F * (this.mobEffects.activeEffects.get(Effect.JUMP_BOOST).getAmplifier() + 1.0F) : 0.0F;
    }

    public Vec3 jump(Vec3 vec3) {
        // (https://mojang.github.io/bedrock-protocol-docs/html/enums.html)
        // AutoJumpingInWater - "If an auto jump is currently triggering while touching water. Can be ignored if handling Jumping properly"
        // But they don't even send JUMPING input data if the player is auto jumping, nice job there mojang.
        // Matter of fact, this does not only apply to water, but lava as well! really misleading docs lol.
        boolean autoJumping = this.input.has(PlayerAuthInputData.AUTO_JUMPING_IN_WATER);
        boolean jumping = this.input.has(PlayerAuthInputData.JUMPING) || this.input.has(PlayerAuthInputData.ASCEND_BLOCK);
        boolean startJumping = this.input.has(PlayerAuthInputData.START_JUMPING);

        // MobJumpSystem::doMobJumpSystem (104af4e4c)
        if ((jumping || autoJumping || startJumping) && this.swimStopsJump()) {
            this.getMovementTrace().log("jump: stopped by the swim, amount=" + this.swimAmount.swimAmount + " selected=" + this.selectedFluid);
            return this.entityContext.hasComponent(WasInWaterFlagComponent.TYPE) ? new Vec3(vec3.x, 0, vec3.z) : vec3;
        }
        if (jumping || autoJumping) {
            if (this.ascends()) {
                this.getMovementTrace().log("jump: ascend");
                return new Vec3(vec3.x, 0.15F, vec3.z);
            }
            if (this.climbs(this.stateVector.position)) {
                this.getMovementTrace().log("jump: climb");
                return new Vec3(vec3.x, 0.2F, vec3.z);
            }
            if (this.selectedFluid != Fluid.EMPTY) {
                return vec3.add(0, 0.04F, 0);
            }
        }

        if (this.entityContext.hasComponent(OnGroundFlagComponent.TYPE) && startJumping) {
            vec3 = this.jumpFromGround(vec3);
        }

        return vec3;
    }

    // Whether the player swims with a dry head, or is part way into or out of a swim or a crawl
    public boolean swimStopsJump() {
        return this.actorDataFlag.has(EntityFlag.SWIMMING) && !this.entityContext.hasComponent(ActorHeadInWaterFlagComponent.TYPE)
            || this.swimAmount.swimAmount > 0 && this.swimAmount.swimAmount < 1;
    }

    private Vec3 jumpFromGround(Vec3 vec3) {
        float f = this.getJumpPower();
        if (f <= 1.0E-5f) {
            return vec3;
        }
        vec3 = new Vec3(vec3.x, Math.max(f, vec3.y), vec3.z);
        if (this.actorDataFlag.has(EntityFlag.SPRINTING)) {
            float g = this.actorRotation.yaw * MathUtil.DEGREE_TO_RAD;
            vec3 = vec3.add(-TrigMath.sin(g) * 0.2F, 0, TrigMath.cos(g) * 0.2F);
        }

        return vec3;
    }

    public float getBlockJumpFactor() {
        float f = this.compensatedWorld.getBlockState(this.judged().position().toVector3i(), 0).getJumpFactor();
        float g = this.compensatedWorld.getBlockState(this.getBlockPosBelowThatAffectsMyMovement(), 0).getJumpFactor();
        return f == 1.0 ? g : f;
    }

    public Vector3i getBlockPosBelowThatAffectsMyMovement() {
        // This is correct, not getOnPos, try moving on the edge of the slime block on JE/BE and you will see the difference.
        return this.judged().position().down(0.1F).toVector3i();
    }

    public Vector3i cachedOnPos;
    public Vector3i getOnPos(final float offset) {
        if (this.cachedOnPos == null) {
            Vector3i blockPos = null;
            float d = Float.MAX_VALUE;

            final CuboidBlockIterator iterator = CuboidBlockIterator.iterator(aabbShape.boundingBox.expand(1.0E-3F));
            while (iterator.step()) {
                int x = iterator.getX(), y = iterator.getY(), z = iterator.getZ();
                Vector3i blockPos2 = Vector3i.from(x, y, z);
                if (compensatedWorld.getBlockState(x, y, z, 0).findCollision(this, Vector3i.from(x, y, z), null, false).isEmpty()) {
                    continue;
                }

                float e = new Vec3(blockPos2).distToCenterSqr(this.stateVector.position);

                if (e < d || e == d && (blockPos == null || new Vec3(blockPos).compareTo(blockPos2) < 0)) {
                    blockPos = blockPos2;
                    d = e;
                }
            }

            if (blockPos != null) {
                this.cachedOnPos = blockPos;
            } else {
                this.cachedOnPos = this.stateVector.position.toVector3i();
            }
        }

        return Vector3i.from(this.cachedOnPos.getX(), GenericMath.floor(this.stateVector.position.y - offset), this.cachedOnPos.getZ());
    }

    public boolean isRegionUnloaded() {
        return this.isRegionUnloaded(this.aabbShape.boundingBox);
    }

    public boolean isRegionUnloaded(final Box box) {
        final Box lv = box.expand(1);
        int i = GenericMath.floor(lv.minX);
        int j = GenericMath.ceil(lv.maxX);
        int k = GenericMath.floor(lv.minZ);
        int l = GenericMath.ceil(lv.maxZ);
        return !this.compensatedWorld.hasChunksAt(i, k, j, l);
    }

    public boolean containsFluid(Box box) {
        int i = GenericMath.floor(box.minX);
        int j = GenericMath.ceil(box.maxX);
        int k = GenericMath.floor(box.minY);
        int l = GenericMath.ceil(box.maxY);
        int m = GenericMath.floor(box.minZ);
        int n = GenericMath.ceil(box.maxZ);
        Mutable lv = new Mutable();

        for (int o = i; o < j; o++) {
            for (int p = k; p < l; p++) {
                for (int q = m; q < n; q++) {
                    lv.set(o, p, q);
                    FluidState lv2 = this.compensatedWorld.getFluidState(lv);
                    if (lv2.fluid() != Fluid.EMPTY) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    public boolean canHopOutInto(float offsetX, float offsetY, float offsetZ) {
        return this.canHopOutInto(this.aabbShape.boundingBox.offset(offsetX, offsetY, offsetZ));
    }

    // Whether a mover can hop out of a liquid into this box. With a chunk column the client does not have within 8 blocks it cannot (MobMovementClimbOutOfLiquid::climbOutOfLiquid 105b3cd8c).
    public boolean canHopOutInto(Box box) {
        return this.compensatedWorld.noCollision(box) && !containsFluid(box) && this.compensatedWorld.missingColumns(box).isEmpty();
    }
}
