package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import ac.boar.anticheat.ack.types.DimensionSwitchAck;
import ac.boar.anticheat.ack.types.RespawnStateAck;
import ac.boar.anticheat.ack.types.VelocityAck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.check.impl.reach.Reach;
import ac.boar.anticheat.check.impl.badpackets.BadPacketA;
import ac.boar.anticheat.check.impl.timer.Timer;
import ac.boar.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.boar.anticheat.packets.input.teleport.TeleportHandler;
import ac.boar.anticheat.packets.player.PlayerInventoryPackets;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.BlockClimberSystem;
import ac.boar.anticheat.prediction.BlockPosNotificationSystem;
import ac.boar.anticheat.prediction.BoatTopRetry;
import ac.boar.anticheat.prediction.CollisionRetry;
import ac.boar.anticheat.prediction.DolphinBoost;
import ac.boar.anticheat.prediction.EarlyVelocityRetry;
import ac.boar.anticheat.prediction.EntityInsideSystem;
import ac.boar.anticheat.prediction.MoveTowardsClosestSpaceSystem;
import ac.boar.anticheat.prediction.PredictionRunner;
import ac.boar.anticheat.prediction.SpinHitRetry;
import ac.boar.anticheat.prediction.TickSystems;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.ticker.impl.LivingTicker;
import ac.boar.anticheat.prediction.vehicle.VehiclePredictionRunner;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.DimensionUtil;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.geyser.BoarChunk;
import ac.boar.anticheat.util.geyser.BoarChunkSection;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;

import java.util.List;
import java.util.function.Consumer;

public class AuthInputPackets extends TeleportHandler {

    public static void resetMatchedClaim(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        // Clear the last input's matched claim, even if this input is cancelled. A claim is valid for one input only.
        if (player.getVehicleData() != null) {
            player.getVehicleData().beginMatchedClaimAttempt();
        }
    }

    public void onInput(final BoarPlayer player, final BoarPacketContext context, final PlayerAuthInputPacket packet) {
        player.inputArrivalNs = System.nanoTime();
        player.getLatencyUtil().observeInputArrival(player.inputArrivalNs);

        // -------------------------------------------------------------------------
        // Timer check start here.
        final long claimedTick = packet.getTick();

        if (claimedTick < 0) { // Impossible, no way this can happen.
            player.getCheckHolder().manuallyFail(BadPacketA.class, "impossible tick=" + claimedTick);
            if (!player.disableMitigations()) {
                player.kick("Impossible tick id=" + claimedTick);
                context.cancel("impossible tick");
            }
            return;
        }

        player.tick++;
        player.simulationFrame = claimedTick;

        final Timer timer = (Timer) player.getCheckHolder().get(Timer.class);
        final Reach reach = (Reach) player.getCheckHolder().get(Reach.class);
        final Prediction prediction = (Prediction) player.getCheckHolder().get(Prediction.class);
        if (timer != null && timer.isInvalid()) {
            if (!player.disableMitigations()) {
                context.cancel("timer");
                player.mobEffects.activeEffects.values().forEach(StatusEffect::refuseTick);
                player.compensatedWorld.getEntities().values().forEach(entity -> entity.getHorseJumpEffect().invalidateClock());
                // The client still ran this tick, so a later seat offset must not seat the rider as at a link.
                if (player.getVehicleData() != null) {
                    player.getVehicleData().seatedAtLink = false;
                }
                if (reach != null) {
                    reach.invalidatePending();
                }
                Boar.debug(player.getSession().name() + ": [movement-debug] cancelled auth-input reason=timer tick=" + player.tick + " packetTick=" + packet.getTick() + " pos=" + packet.getPosition() + " delta=" + packet.getDelta(), Boar.DebugMessage.WARNING);
                if (player.blockBreak != null) {
                    player.blockBreak.onCancelledInput(packet);
                    player.blockBreak.endInput();
                }
                return;
            }
        }

        // Timer check end here.
        // -------------------------------------------------------------------------

        player.acceptedInputCount++;

        // A break adds its block action before the destroy transaction (GameMode::startDestroyBlock, then destroyBlock) and before the item stack request for the tool
        // (ServerAuthClientGameModeMessenger::sendTryDestroyBlock).
        if (player.blockBreak != null) {
            player.blockBreak.handle(packet);
        }
        PlayerInventoryPackets.onInputTransaction(player, context, packet);
        PlayerInventoryPackets.onInputRequest(player, context, packet);

        this.systems.tick(new InputTick(player, packet, prediction, reach));
        if (player.blockBreak != null) {
            player.blockBreak.endInput();
        }
    }

    // What one input's tick works on, for the systems below.
    private static final class InputTick {
        private final BoarPlayer player;
        private final PlayerAuthInputPacket packet;
        private final Prediction prediction;
        private final Reach reach;
        // Set when the input takes the path of the ordinary prediction, with the state it starts from.
        private MovementSnapshotComponent start;
        private PredictionRunner runner;
        private Runnable rerun;
        private boolean claimedVelocity;

        private InputTick(final BoarPlayer player, final PlayerAuthInputPacket packet, final Prediction prediction, final Reach reach) {
            this.player = player;
            this.packet = packet;
            this.prediction = prediction;
            this.reach = reach;
        }
    }

    // The tick of one input, in the order it runs.
    private final TickSystems<InputTick> systems = new TickSystems<InputTick>()
            .register("Boar: ItemInUse.preTick", this::itemInUsePreTick)
            .register("Player::normalTick, the sleep", this::sleep)
            .register("MovementInputSystems", this::movementInputSystems)
            .register("Boar: ack debug", this::ackDebug)
            .register("InitialTickFilterSystem::ValidChunkFilter", this::validChunkFilter)
            .register("Boar: MovementTrace.begin", this::traceBegin)
            .register("Boar: Reach.validatePending", this::reachValidatePending)
            .register("Boar: BoarPlayer.tick", this::playerTick)
            .register("VehicleManagementSystems", this::vehicleManagementSystems)
            .register("Boar: follower histories, then DolphinBoostSystem", this::tickFollowerHistories)
            .register("Boar: path of the input", this::path)
            .register("Boar: start velocity", this::startVelocity, TickSystems.Category.RERUN_BY_RETRY)
            .register("ActorNormalTickSystems", this::actorNormalTick, TickSystems.Category.RERUN_BY_RETRY)
            .register("EntityInsideSystem", this::entityInside, TickSystems.Category.RERUN_BY_RETRY)
            .register("MoveTowardsClosestSpaceSystem", this::moveTowardsClosestSpace, TickSystems.Category.RERUN_BY_RETRY)
            .register("BlockClimberSystem", this::blockClimber, TickSystems.Category.RERUN_BY_RETRY)
            .register("BlockPosNotificationSystem", this::blockPosNotification, TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: prediction result", this::predictionResult, TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: SpinHitRetry", this::spinHitRetry)
            .register("Boar: DolphinBoost.retry", this::dolphinBoostRetry)
            .register("Boar: CollisionRetry", this::collisionRetry)
            .register("Boar: BoatTopRetry", this::boatTopRetry)
            .register("Boar: EarlyVelocityRetry", this::earlyVelocityRetry)
            .register("LocalPlayer::aiStep, the stop of a flight that landed", this::flightLanding)
            .register("Boar: Prediction.onPredictedInput", this::predictedInput)
            .register("Boar: chunks after the move", this::chunksAfterMove)
            .register("TickMovementEffectsSystem, then Boar: the judge", this::postPrediction)
            .register("TickMobEffectsSystem", this::tickMobEffects);

    private boolean itemInUsePreTick(final InputTick tick) {
        // Before the input data, whose sprint check reads the use the client may have stopped in this tick.
        tick.player.getItemInUse().preTick();
        return true;
    }

    private boolean sleep(final InputTick tick) {
        tick.player.sleep.tick(tick.packet);
        return true;
    }

    private boolean movementInputSystems(final InputTick tick) {
        LegacyAuthInputPackets.processAuthInput(tick.player, tick.packet, true);
        return true;
    }

    private boolean ackDebug(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final PlayerAuthInputPacket packet = tick.packet;
        if (player.tick <= player.ackDebugUntilTick || (Boar.getConfig().debugMode() && player.actorDataFlag.has(EntityFlag.USING_ITEM))) {
            final var input = packet.getInputData();
            Boar.debug(player.getSession().name() + ": [ack-debug] tick=" + player.tick + " t=" + (System.nanoTime() / 1_000_000L % 100_000L)
                    + "ms INPUT clientSprinting=" + input.contains(PlayerAuthInputData.SPRINTING)
                    + (input.contains(PlayerAuthInputData.START_SPRINTING) ? " START_SPRINTING" : "")
                    + (input.contains(PlayerAuthInputData.STOP_SPRINTING) ? " STOP_SPRINTING" : "")
                    + (input.contains(PlayerAuthInputData.START_USING_ITEM) ? " START_USING_ITEM" : "")
                    + (input.contains(PlayerAuthInputData.PERFORM_ITEM_INTERACTION) && packet.getItemUseTransaction() != null
                        ? " PERFORM_ITEM_INTERACTION(action=" + packet.getItemUseTransaction().getActionType() + ")" : "")
                    + " boarSprinting=" + player.actorDataFlag.has(EntityFlag.SPRINTING)
                    + " boarUsing=" + player.actorDataFlag.has(EntityFlag.USING_ITEM)
                    + " boarSpeed=" + player.getSpeed(), Boar.DebugMessage.INFO);
        }
        return true;
    }

    private boolean validChunkFilter(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final Vec3 position = player.mover().position();
        final int chunkX = GenericMath.floor(position.x) >> 4;
        final int chunkZ = GenericMath.floor(position.z) >> 4;
        final BoarChunk chunkInside = player.compensatedWorld.getChunk(chunkX, chunkZ);
        if (chunkInside != null) {
            player.insideUnloadedChunk = !player.compensatedWorld.isLoadedAt(player.mover().nativePosition());
            if (Boar.DEBUG_CHUNKS && !chunkInside.hasAllSections() && chunkInside.warnForMissingSections()) {
                StringBuilder missing = null;
                for (int idx = 0; idx < chunkInside.sections().length; idx++) {
                    BoarChunkSection sec = chunkInside.getSection(idx);
                    if (sec == null) {
                        if (missing == null) missing = new StringBuilder("["); else missing.append(", ");
                        missing.append(idx);
                    }
                }
                if (missing != null) missing.append("]"); else missing = new StringBuilder("[]");
                Boar.chunkDebug(player.getSession().name() + ": inside loaded chunk but has missing sub-chunks: " + missing, Boar.DebugMessage.WARNING);
            }
        } else {
            player.insideUnloadedChunk = true;
        }
        return true;
    }

    private boolean traceBegin(final InputTick tick) {
        // Start a fresh movement trace for this tick, with a snapshot of the start state.
        tick.player.getMovementTrace().begin();
        return true;
    }

    private boolean reachValidatePending(final InputTick tick) {
        if (tick.reach != null) { // null when the Reach check is disabled via disabled-checks - don't NPE.
            tick.reach.validatePending();
        }
        return true;
    }

    private boolean playerTick(final InputTick tick) {
        tick.player.tick();
        return true;
    }

    private boolean vehicleManagementSystems(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final PlayerAuthInputPacket packet = tick.packet;
        // Read the old input phase first. updateFromInput overwrites inputClaimsClientPrediction.
        final boolean horseDeathExit = prepareHorseDeathExit(player, packet);
        if (player.getVehicleData() != null) {
            player.getVehicleData().updateFromInput(packet);
        }
        player.horseJumpInput.tick(player, packet.getTick(), packet.getInputData().contains(PlayerAuthInputData.JUMPING));

        if (player.getVehicleData() != null) {
            // Teleports are not handled while riding yet. Keep the last one for dismount.
            final TeleportData accepted = player.getTeleportUtil().takeAcceptedTeleport();
            if (accepted != null) {
                player.getVehicleData().parkedTeleport = accepted;
            }
            // Still steering the vehicle after it, so it was not a dismount teleport.
            if (player.getVehicleData().inputClaimsClientPrediction) {
                player.getVehicleData().parkedTeleport = null;
            }

            // The client can leave on its own before the server answers, so check this before serverDismount.
            // A server teleport the client has not handled yet comes later, on foot.
            final ExitStart localExit = horseDeathExit ? null : localExitStart(player);
            switch (localExit != null ? DismountState.LOCAL_EXIT : this.serverDismount(player, packet)) {
                case LOCAL_EXIT -> {
                    // horseJumpInput already has the client's reset from the leave request (VehiclePackets), so keep it.
                    leaveRide(player, localExit);
                    player.getMovementTrace().log("path: vehicle, the client left it on its own before the server answered, feet=" + localExit.feet()
                            + " actorY=" + localExit.actorY());
                }
                case WAITING_FOR_TELEPORT -> {
                    if (horseDeathExit) {
                        player.getVehicleData().logHorseDeath(player, "decline reason=pending-teleport");
                    }
                    player.getVehicleData().heldTeleportHandled |= packet.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT);
                    player.tickFollowerHistories(true);
                    player.getMovementTrace().log("path: vehicle, left it before the dismount teleport arrived, held");
                    player.compensatedWorld.cleanChunksAtPlayerPosition();
                    player.tickEffects();
                    return false;
                }
                case LEFT -> {
                    if (horseDeathExit) {
                        player.getVehicleData().logHorseDeath(player, "decline reason=server-dismount-teleport");
                    }
                    final TeleportData teleport = player.getVehicleData().parkedTeleport;
                    final boolean handledEarlier = player.getVehicleData().heldTeleportHandled
                            && !packet.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT);
                    player.getVehicleData().invalidateJumpInputUnlessLeaving(player);
                    player.setVehicleData(null);
                    player.getTeleportUtil().apply(teleport);
                    player.getMovementTrace().log("path: vehicle, left it with the dismount teleport " + teleport.getPosition());
                    if (handledEarlier) {
                        // The client handled the teleport on the input we held (it had HANDLE_TELEPORT, so that tick skipped travel).
                        // Run that skipped tick now. This input then moves normally below.
                        // In-game testing showed that without this, we also skipped travel on this input and fell one tick behind the client.
                        this.processTeleport(player);
                        this.entityInside(tick);
                        this.blockClimber(tick);
                        this.blockPosNotification(tick);
                        player.getMovementTrace().log("path: the client handled the dismount teleport on the held input; ran that tick, now moving normally");
                    }
                }
                case RIDING -> {
                    final ExitStart followerStart = horseDeathExit ? null : followerDeathExitStart(player, packet);
                    if (followerStart != null) {
                        final VehicleData vehicle = player.getVehicleData();
                        vehicle.invalidateJumpInputUnlessLeaving(player);
                        leaveRide(player, followerStart);
                        vehicle.logFollowerDeath(player, "decision result=left feet=" + followerStart.feet() + " actorY=" + followerStart.actorY());
                    } else if (horseDeathExit) {
                        final VehicleData vehicle = player.getVehicleData();
                        final ExitStart start = vehicle.parkedTeleport == null ? exitStart(player, player.mover().position(), false, null, 0) : null;
                        if (start == null) {
                            vehicle.logHorseDeath(player, "decline reason=" + (vehicle.parkedTeleport != null ? "parked-teleport" : "geometry"));
                        } else {
                            vehicle.invalidateJumpInputUnlessLeaving(player);
                            leaveRide(player, start);
                            vehicle.logHorseDeath(player, "decision result=left feet=" + start.feet() + " actorY=" + start.actorY());
                        }
                    }
                }
            }
        }
        return true;
    }

    private boolean tickFollowerHistories(final InputTick tick) {
        tick.player.tickFollowerHistories(false);
        DolphinBoost.tick(tick.player);
        return true;
    }

    private boolean path(final InputTick tick) {
        final BoarPlayer player = tick.player;
        final PlayerAuthInputPacket packet = tick.packet;
        // A run of inputs whose claimed velocity Boar bounds starts from this input's velocity after an input Boar did not bound, and again at a velocity from the server.
        if (player.certainVelocity != null || player.boundTick != player.tick - 1) {
            startRun(player, player.certainVelocity != null ? player.certainVelocity.getVelocity() : player.judged().velocity());
        }
        player.boundStartOnGround = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE);
        if (player.isPassenger()) {
            player.fallDistance.fallDistance = 0;
        }
        if (player.getVehicleData() != null) {
            player.standingInputs = 0;
            player.getMovementTrace().log("path: vehicle");
            new VehiclePredictionRunner(player).run();
        } else if (this.processTeleport(player)) {
            player.getMovementTrace().log("path: teleport, skipped ordinary travel");
        } else if (player.staticSeat != null && player.staticSeat.prepare(player, packet)) {
            // Static seat does not move.
        } else if (player.inLoadingScreen) {
            // Prevent abuse with clients that decide to never send the end loading screen for whatever reason (???)
            // The client has no movement tick on a loading screen (SkipMovementTickOnEntitiesWithComponentSystem 101670280), so it keeps a velocity that the server sends then.
            player.getMovementTrace().log("path: loading screen, no movement expected");
            processSkipped(player);
        } else if (player.insideUnloadedChunk) {
            player.getMovementTrace().log("path: unloaded chunk, no movement expected");
            if (tick.prediction != null) {
                tick.prediction.onUnloadedChunkInput();
            }
            processUnloaded(player);
        } else if (standsAfterLoadingScreen(player)) {
            player.getMovementTrace().log("path: no movement tick yet after the loading screen, no movement expected");
            processSkipped(player);
        } else if (player.isMovementExempted() || player.lostStateInput) {
            // The client moves with the change of a packet whose step threw from the input after its answer, and Boar may have missed part of that change.
            player.getMovementTrace().log("path: exempted (movementExempt=" + player.isMovementExempted()
                    + " lostStateInput=" + player.lostStateInput + ")");
            processExempted(player);
            tick.claimedVelocity = true;
        } else if (player.isImmobile()) {
            // In a sleep and from the first input after the NO_AI flag, the client's MobTravelImmobileFilterSystem removes the player's travel and ImmobileSystem::doImmobileSystem (104a529ec) zeroes its velocity, a knockback included. At 0 health the client sends no input.
            player.getMovementTrace().log("path: immobile, no movement expected");
            // SetPreviousPositionSystem still runs.
            player.stateVector.prevPosition = player.stateVector.position.clone();
            processImmobile(player);
        } else {
            player.getMovementTrace().log("path: prediction");
            tick.start = MovementSnapshotComponent.extract(player);
            tick.runner = new PredictionRunner(player);
            tick.rerun = () -> this.systems.tick(tick, TickSystems.Category.RERUN_BY_RETRY);
        }
        return true;
    }

    // The client names the same place and velocity in each input from the end of its loading screen to its first movement tick.
    private static boolean standsAfterLoadingScreen(final BoarPlayer player) {
        if (player.standingInputs == 0) {
            return false;
        }
        final Vec3 velocity = player.certainVelocity != null ? player.certainVelocity.getVelocity() : player.stateVector.velocity;
        final VelocityAck early = player.getLatencyUtil().unansweredVelocity();
        final float limit = player.getPosAcceptanceLimit();
        final boolean stands = player.claim.position().distanceTo(player.stateVector.position) < limit
                && (player.claim.delta().distanceTo(velocity) < limit || early != null && player.claim.delta().distanceTo(early.motion()) < limit);
        player.standingInputs = stands ? player.standingInputs - 1 : 0;
        return stands;
    }

    private boolean startVelocity(final InputTick tick) {
        if (tick.runner != null) {
            tick.runner.findBestTickStartVelocity();
        }
        return true;
    }

    private boolean actorNormalTick(final InputTick tick) {
        if (tick.runner != null) {
            tick.runner.tick();
        } else {
            LivingTicker.takeSpinAttack(tick.player);
        }
        return true;
    }

    private boolean entityInside(final InputTick tick) {
        applyBlocks(tick, EntityInsideSystem::tick);
        return true;
    }

    private boolean blockPosNotification(final InputTick tick) {
        applyBlocks(tick, BlockPosNotificationSystem::tick);
        return true;
    }

    // Lets the blocks in or under the player change its velocity.
    private static void applyBlocks(final InputTick tick, final Consumer<BoarPlayer> system) {
        final BoarPlayer player = tick.player;
        // The client has no movement tick in a column it lacks, or from the start of a loading screen to a few inputs after its end (SkipMovementTickOnEntitiesWithComponentSystem 101670280).
        if (player.insideUnloadedChunk || player.inLoadingScreen || player.standingInputs > 0) {
            return;
        }
        final Vec3 velocity = player.stateVector.velocity.clone();
        system.accept(player);
        if (tick.claimedVelocity || player.isPassenger()) {
            // The claim already has the pushes of these blocks, and the seat holds a rider against them. A slowdown waits for the rider's first step on foot.
            player.stateVector.velocity = velocity;
        }
    }

    private boolean moveTowardsClosestSpace(final InputTick tick) {
        MoveTowardsClosestSpaceSystem.tick(tick.player);
        return true;
    }

    private boolean blockClimber(final InputTick tick) {
        // The client has no movement tick in a column it lacks.
        if (!tick.player.insideUnloadedChunk) {
            BlockClimberSystem.tick(tick.player);
        }
        return true;
    }

    private boolean predictionResult(final InputTick tick) {
        if (tick.runner != null) {
            tick.runner.storeResult();
        }
        return true;
    }

    private boolean flightLanding(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (tick.runner != null) {
            LivingTicker.stopFlightOnLanding(player, player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));
        } else if (!player.isPassenger()) {
            // Boar did not move the player, so the landing is the claim's: a vertical collision on a move down.
            LivingTicker.stopFlightOnLanding(player, player.claim.verticalCollision() && player.claim.nativeOriginY() < player.prevClaim.nativeOriginY());
        }
        return true;
    }

    private boolean spinHitRetry(final InputTick tick) {
        if (tick.runner != null) {
            SpinHitRetry.attempt(tick.player, tick.start, tick.rerun);
        }
        return true;
    }

    private boolean dolphinBoostRetry(final InputTick tick) {
        if (tick.runner != null) {
            DolphinBoost.retry(tick.player, tick.start, tick.rerun);
        }
        return true;
    }

    private boolean collisionRetry(final InputTick tick) {
        if (tick.runner != null) {
            CollisionRetry.attempt(tick.player, tick.start, tick.rerun);
        }
        return true;
    }

    private boolean boatTopRetry(final InputTick tick) {
        if (tick.runner != null) {
            BoatTopRetry.attempt(tick.player, tick.start, tick.rerun);
        }
        return true;
    }

    private boolean earlyVelocityRetry(final InputTick tick) {
        if (tick.runner != null) {
            EarlyVelocityRetry.attempt(tick.player, tick.start, tick.rerun);
        }
        return true;
    }

    private boolean predictedInput(final InputTick tick) {
        if (tick.runner != null) {
            tick.runner.capturePrediction();
            if (tick.prediction != null) {
                tick.prediction.onPredictedInput(tick.start.position());
            }
        }
        return true;
    }

    private boolean chunksAfterMove(final InputTick tick) {
        final BoarPlayer player = tick.player;
        player.lostStateInput = false;
        player.insideUnloadedChunk = !player.compensatedWorld.isLoadedAt(player.mover().nativePosition());
        player.compensatedWorld.cleanChunksAtPlayerPosition();
        return true;
    }

    private boolean postPrediction(final InputTick tick) {
        LegacyAuthInputPackets.doPostPrediction(tick.player, tick.packet);
        return true;
    }

    private boolean tickMobEffects(final InputTick tick) {
        tick.player.tickEffects();
        return true;
    }

    private static boolean prepareHorseDeathExit(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        final VehicleData vehicle = player.getVehicleData();
        if (vehicle == null) {
            return false;
        }
        if (packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
            if (vehicle.isHorseDeathExitMount(player, vehicle.mountedEntity)) {
                vehicle.horseDeathInputSeen = true;
            }
            return false;
        }
        if (!vehicle.horseDeathAuthorized) {
            if (vehicle.horseDeathInputSeen && !vehicle.horseDeathDecided) {
                vehicle.horseDeathDecided = true;
                vehicle.logHorseDeath(player, "latch reason=unauthorized-first-flagless");
            }
            return false;
        }
        final boolean eligible = vehicle.canEndHorseDeath(player, vehicle.mountedEntity);
        vehicle.horseDeathAuthorized = false;
        vehicle.horseDeathDecided = true;
        vehicle.logHorseDeath(player, "decision eligible=" + eligible);
        if (!eligible) {
            vehicle.logHorseDeath(player, "decline reason=changed-ride-authority");
        }
        return eligible;
    }

    // The rider's exit pose when it leaves a vehicle (after a mount died, or on its own): feet position and the actor (eye) Y the client stores.
    private record ExitStart(Vec3 feet, float actorY) {}

    // Ends the ride on this input, with the rider at start.
    private static void leaveRide(final BoarPlayer player, final ExitStart start) {
        player.setVehicleData(null);
        player.setPos(start.feet());
        player.boxFromPosition = true;
        // Store both floats the client uses. Undoing the feet subtraction can lose a bit of precision.
        player.nativeOriginY = start.actorY();
        player.stateVector.velocity = Vec3.ZERO.clone();
        player.certainVelocity = null;
    }

    // Follower death exit, see VehicleData.isFollowerDeathExitMount.
    // This decides by the claimed Y, not by time. Until followerDeathDeadline:
    // - An input without IN_CLIENT_PREDICTED_IN_VEHICLE whose Y is closer to the seat than to the client's exit start keeps the ride.
    //   The seat check judges it and the authorization stays.
    // - The first input closer to the exit start ends the ride there. Normal on-foot prediction then judges that input.
    // - A tie keeps the ride.
    private static ExitStart followerDeathExitStart(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        // Not null: the only caller runs inside onInput's player.getVehicleData() != null block.
        final VehicleData vehicle = player.getVehicleData();
        if (!vehicle.followerDeathAuthorized) {
            return null;
        }
        if (player.tick > vehicle.followerDeathDeadline) {
            vehicle.declineFollowerDeath(player, "expired");
            return null;
        }
        if (packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE)) {
            vehicle.logFollowerDeath(player, "skip reason=predicted-input");
            return null;
        }
        final EntityCache cache = vehicle.mountedEntity;
        if (!vehicle.canEndFollowerDeath(player, cache)) {
            vehicle.declineFollowerDeath(player, "changed-ride-authority clientSimulates=" + VehicleTicker.clientSimulates(player, vehicle)
                    + " ticks=" + vehicle.ticks);
            return null;
        }
        if (vehicle.parkedTeleport != null) {
            // The server already sent the dismount teleport for this ride. The normal LEFT path (serverDismount) ends it.
            vehicle.declineFollowerDeath(player, "parked-teleport");
            return null;
        }
        final var current = cache.getCurrent();
        final var stationaryCamel = vehicle.guardedStationaryCamelExit(player, cache);
        final Vec3 claimed = vehicle.guardedFollowerDeathPosition(player, cache);
        final Vec3 actor;
        if (stationaryCamel != null) {
            actor = new Vec3(stationaryCamel.actor());
            vehicle.logFollowerDeath(player, "geometry source=frozen-stationary-camel");
        } else if (claimed != null) {
            // The client drove this mount (a saddled donkey or mule). It leaves from its own last vehicle position, which our physics accepted
            // (the matched claim). In-game testing showed the server's position for the mount can be behind the client's, even when it stands still.
            actor = new Vec3(claimed.x, claimed.y + cache.getYOffset(), claimed.z);
            vehicle.logFollowerDeath(player, "geometry source=matched-claim");
        } else if (current == null || vehicle.followerDeathPositionChanged || current.getPos().distanceTo(current.getPrevPos()) != 0) {
            // The actor is moving and the client did not drive it. We do not know where the client saw it, so keep the ride.
            // "Moving" means the position changed. Empty and rotation-only updates also restart the interpolation counter, but do not move it.
            vehicle.logFollowerDeath(player, "skip reason=actor-moving");
            return null;
        } else {
            // The actor stands still. Use its current position.
            actor = new Vec3(current.getPos().x, current.getPos().y + cache.getYOffset(), current.getPos().z);
        }
        final ExitStart start = exitStart(player, actor, true, stationaryCamel == null ? null : stationaryCamel.yaw(), 0);
        if (start == null) {
            vehicle.declineFollowerDeath(player, "geometry");
            return null;
        }
        final float claimedY = packet.getPosition().getY();
        final float seatY = actor.y + player.seatOffset.getY();
        final float toStart = Math.abs(claimedY - start.actorY()), toSeat = Math.abs(claimedY - seatY);
        if (!(toStart < toSeat)) {
            vehicle.logFollowerDeath(player, "skip reason=seat-row claimedY=" + claimedY + " seatY=" + seatY + " startY=" + start.actorY());
            return null;
        }
        vehicle.followerDeathAuthorized = false;
        vehicle.followerDeathDecided = true;
        return start;
    }

    /**
     * Where the client puts itself when it leaves a vehicle on its own, after it sent InteractPacket LEAVE_VEHICLE (pendingLeave).
     * The client does not wait for the server: ExitVehicleSystemImpl::_tickExitVehicle (0x10519c508) runs for every vehicle without the
     * server-only dismount flag (DoesServerAuthOnlyDismountFlagComponent, actor flag 123). Its next input has no IN_CLIENT_PREDICTED_IN_VEHICLE
     * and is on foot. If the server refuses the leave, it sends the link again, which is a new mount (applyVehicleSet).
     * <p>
     * Modeled: only the first candidate of the leave exit pattern (VehicleUtils::testPosFollowingEjectPattern). For a still vehicle
     * (horizontal move squared at most 9.801e-05) the directions are (-1,0,0) and (0,0,-1). The first try is (0,0,-1), no vertical offset.
     * The cell and seat checks are exitStart's, with exitZ -1.
     * Not modeled (we keep the ride and the seat check judges the input):
     * - A vehicle that moved in one of our last two ticks (the client then turns the directions toward the move).
     * - A blocked first candidate, a floor that is not a full block (a boat on water), a seat that is not centered.
     * - A vehicle the client does not simulate (VehicleTicker.clientSimulates).
     * - The legacy actor pattern, used for worlds older than NetherUpdate_U3 (VehicleUtils::getActorExitPatternStrategy).
     */
    private static ExitStart localExitStart(final BoarPlayer player) {
        // Not null: the only caller runs inside onInput's player.getVehicleData() != null block.
        final VehicleData vehicle = player.getVehicleData();
        if (!vehicle.pendingLeave || vehicle.inputClaimsClientPrediction || vehicle.localExitDecided) {
            return null;
        }
        vehicle.localExitDecided = true;
        final Vec3 position = player.mover().position();
        final String decline;
        ExitStart start = null;
        if (!VehicleTicker.clientSimulates(player, vehicle)) {
            decline = "not-client-simulated";
        } else if (vehicle.mountedEntity.hasFlag(EntityFlag.DOES_SERVER_AUTH_ONLY_DISMOUNT)) {
            decline = "server-only-dismount";
        } else if (vehicle.parkedTeleport != null) {
            // The client handled a server teleport, which ends the ride there. The LEFT path (serverDismount) does that.
            decline = "parked-teleport";
        } else if (vehicle.stillTicks < 2) {
            decline = "vehicle-moved stillTicks=" + vehicle.stillTicks;
        } else if (position.x != vehicle.position.x || position.y != vehicle.position.y || position.z != vehicle.position.z) {
            decline = "position-changed";
        } else {
            start = exitStart(player, position, false, null, -1);
            decline = start == null ? "geometry" : null;
        }
        if (start == null) {
            Boar.debug(player.getSession().name() + ": [movement-debug] ride: local exit declined reason=" + decline + " runtime=" + vehicle.vehicleRuntimeId,
                    Boar.DebugMessage.INFO);
        }
        return start;
    }

    // The server sends a server-moved vehicle (pig, donkey, camel, ...) this far above its block (Bedrock entity definition offset).
    private static final float SERVER_ENTITY_OFFSET = 0.00001F;

    /**
     * Where the client puts the rider when it leaves a vehicle: a dead mount (horse or follower), or a local exit (localExitStart).
     * Returns null when we cannot model it.
     * Only the client's first exit candidate is modeled. Needs a centered seat (unless frozenYaw is given) and a known, clear full-block floor.
     * <p>
     * serverMoved: true for followers (the server moves them), so Y may sit one or two SERVER_ENTITY_OFFSET steps above the block top,
     * for example 30.00001 or 30.00002. False for a horse death exit and the local exit: Y must be the block top.
     * The seat math still uses the raw server Y, like the client.
     * <p>
     * exitZ: the Z of the first exit candidate, 0 or -1 (one block -Z). It moves both the probed cell and the result.
     * Client: the candidate check lambda next to ExitVehicleSystemImpl::_tickExitVehicle (0x10519dcfc) floors (block center + candidate)
     * to get the cell. The result adds the candidate to the seat.
     */
    private static ExitStart exitStart(final BoarPlayer player, final Vec3 vehicle, final boolean serverMoved, final Float frozenYaw, final int exitZ) {
        final Vector3f seatOffset = player.seatOffset;
        final float width = player.dimensions.width(), height = player.dimensions.height();
        final float riderOffset = player.getPlayerYOffset();
        if (frozenYaw == null && (seatOffset.getX() != 0 || seatOffset.getZ() != 0) || !MathUtil.finite(seatOffset)
                || frozenYaw != null && !Float.isFinite(frozenYaw) || !MathUtil.finite(vehicle)
                || !Float.isFinite(width) || !Float.isFinite(height) || !Float.isFinite(riderOffset) || width <= 0 || height <= 0) {
            return null;
        }
        final float seatX;
        final float seatZ;
        if (frozenYaw == null) {
            seatX = vehicle.x;
            seatZ = vehicle.z;
        } else {
            final Vector3f shift = MathUtil.seatShift(frozenYaw, seatOffset);
            seatX = vehicle.x + shift.getX();
            seatZ = vehicle.z + shift.getZ();
        }
        final float seatY = vehicle.y + seatOffset.getY();
        // Use the rider's own position and box, not the horse's box. Each step rounds to float.
        final float minY = seatY - riderOffset, maxY = minY + height;
        final float halfWidth = width / 2F, minX = seatX - halfWidth, maxX = seatX + halfWidth;
        // The client moves this box to the seat first. Our box is already at the seat, so that move is zero.
        final int probeX = GenericMath.floor(vehicle.x), probeY = GenericMath.floor(vehicle.y), probeZ = GenericMath.floor(vehicle.z) + exitZ;
        // Floor checks use the block top. The seat math above uses the raw server Y.
        final float floorTop = (float) probeY;
        if (serverMoved && vehicle.y != floorTop) {
            final float oneOffset = serverOffsetY(probeY, vehicle.y);
            final float allowed = vehicle.y == oneOffset + SERVER_ENTITY_OFFSET ? vehicle.y : oneOffset;
            if (allowed != vehicle.y) {
                return null;
            }
        } else if (floorTop != vehicle.y) {
            return null;
        }
        final float alignY = (float) probeY - minY;
        // On a full-block floor the client's floor correction is zero. The modeled exit candidate has no Y offset. So neither changes Y here.
        final float selected = seatY + alignY;
        final float actorY = selected + .001F, feetY = actorY - riderOffset;
        if (!Float.isFinite(actorY) || !Float.isFinite(feetY)) {
            return null;
        }
        final float nativeWidth = Math.min(maxX - minX, 1F);
        final float nativeHeight = maxY - minY;
        final float probeCenterX = (float) probeX + .5F, probeCenterZ = (float) probeZ + .5F;
        final Box probeBox = new Box(probeCenterX - nativeWidth / 2F, (float) probeY, probeCenterZ - nativeWidth / 2F,
                probeCenterX + nativeWidth / 2F, (float) probeY + nativeHeight, probeCenterZ + nativeWidth / 2F);
        final Vec3 feet = new Vec3(seatX, feetY, exitZ == 0 ? seatZ : seatZ + exitZ);
        final Box finalBox = player.dimensions.getBoxAt(feet);
        try (final var reads = player.compensatedWorld.trackBlockReads()) {
            final BoarBlockState floor = knownExitBlock(player, probeX, probeY - 1, probeZ, 0);
            if (floor == null) {
                return null;
            }
            // The floor must be one full-block shape.
            final var shapes = floor.findCollision(player, Vector3i.from(probeX, probeY - 1, probeZ), probeBox, false);
            if (shapes.size() != 1) {
                return null;
            }
            final Box shape = shapes.getFirst();
            if (shape.minX != probeX || shape.maxX != probeX + 1F || shape.minY != probeY - 1F || shape.maxY != floorTop
                    || shape.minZ != probeZ || shape.maxZ != probeZ + 1F) {
                return null;
            }
            if (!clearKnownExitBox(player, probeBox) || !clearKnownExitBox(player, finalBox) || !reads.known()) {
                return null;
            }
        }
        return new ExitStart(feet, actorY);
    }

    // The exact float the server sends for block Y plus the entity offset. Absolute moves add in double. Delta moves add in float.
    private static float serverOffsetY(final int blockY, final float y) {
        final float delta = (float) blockY + SERVER_ENTITY_OFFSET;
        return y == delta ? delta : (float) ((double) blockY + (double) SERVER_ENTITY_OFFSET);
    }

    // The block at this cell, or null when its chunk data or its block mapping is not known.
    private static BoarBlockState knownExitBlock(final BoarPlayer player, final int x, final int y, final int z, final int layer) {
        final var raw = player.compensatedWorld.getKnownMappedRawBlockAt(x, y, z, layer);
        if (raw.isEmpty()) {
            return null;
        }
        final int rawId = raw.getAsInt();
        player.compensatedWorld.observeBlockRead(x, y, z, layer);
        return BoarBlockState.create(player.fromRawBlockId(rawId), Vector3i.from(x, y, z), layer);
    }

    // True when every block around the box is known and none of them overlaps it. A block that only shares a face with the box is fine.
    private static boolean clearKnownExitBox(final BoarPlayer player, final Box box) {
        // Also check the cells around the box. Some block shapes stick out of their own block. Normal movement checks them too.
        for (int x = GenericMath.floor(box.minX - 1F); x <= GenericMath.floor(box.maxX + 1F); x++) {
            for (int z = GenericMath.floor(box.minZ - 1F); z <= GenericMath.floor(box.maxZ + 1F); z++) {
                for (int y = GenericMath.floor(box.minY - 1F); y <= GenericMath.floor(box.maxY + 1F); y++) {
                    for (int layer = 0; layer <= 1; layer++) {
                        final BoarBlockState block = knownExitBlock(player, x, y, z, layer);
                        if (block == null || !block.findCollision(player, Vector3i.from(x, y, z), box, true).isEmpty()) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private enum DismountState {
        RIDING, WAITING_FOR_TELEPORT, LEFT, LOCAL_EXIT
    }

    // The client leaves a vehicle it simulates once it gets the dismount teleport. This can be some inputs before the server removes the link.
    // After that, the client stops sending the predicted vehicle. If no server teleport came this ride, we keep simulating.
    private DismountState serverDismount(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        final VehicleData vehicle = player.getVehicleData();
        final boolean clientSimulates = VehicleTicker.clientSimulates(player, vehicle);
        // A follower's normal MovePlayer teleport ends the ride before a later REMOVE link.
        // Only a server teleport accepted for this exact ride allows this input.
        if (!clientSimulates && !vehicle.inputClaimsClientPrediction && vehicle.parkedTeleport != null
                && vehicle.parkedTeleport.isOrdinaryTeleportForRide(vehicle) && packet.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT)) {
            return DismountState.LEFT;
        }
        if (!clientSimulates || vehicle.inputClaimsClientPrediction) {
            return DismountState.RIDING;
        }

        final TeleportUtil teleports = player.getTeleportUtil();
        if (teleports.getPendingTeleports() > 0 && teleports.getLastTeleportSince(vehicle.mountTick) != null) {
            return DismountState.WAITING_FOR_TELEPORT;
        }

        return vehicle.parkedTeleport != null && vehicle.parkedTeleport != vehicle.preDriverSwitchTeleport ? DismountState.LEFT : DismountState.RIDING;
    }

    public static void onMovePlayer(final BoarPlayer player, final BoarPacketContext context, final MovePlayerPacket packet) {
        if (packet.getRuntimeEntityId() != player.runtimeEntityId || packet.getMode() == MovePlayerPacket.Mode.HEAD_ROTATION) {
            return;
        }
        Boar.debug(player.getSession().name() + ": [movement-debug] queued server teleport source=MovePlayerPacket mode="
                + packet.getMode() + " cause=" + packet.getTeleportationCause() + " pos=" + packet.getPosition()
                + " tick=" + player.tick + " dead=" + player.isDead(), Boar.DebugMessage.WARNING);
        final TeleportData.Source source = switch (packet.getMode()) {
            case NORMAL -> TeleportData.Source.MOVE_PLAYER_NORMAL;
            case RESPAWN -> TeleportData.Source.MOVE_PLAYER_RESPAWN;
            default -> TeleportData.Source.MOVE_PLAYER_TELEPORT;
        };
        final TeleportData.MovePlayerContext moveContext = new TeleportData.MovePlayerContext(packet.getMode(), packet.getRidingRuntimeEntityId(),
                packet.getTick(), player.getVehicleData());
        player.getTeleportUtil().queue(new TeleportData(new Vec3(packet.getPosition()), packet.isOnGround(), source, moveContext));
    }

    public static void onChangeDimension(final BoarPlayer player, final BoarPacketContext context, final ChangeDimensionPacket packet) {
        player.staticSeatTracker.resetSent(player);
        int dimensionId = packet.getDimension();
        final Dimension dimension = DimensionUtil.dimensionFromId(dimensionId);

        // The client puts its feet at this position (Actor::moveTo 108cd05b8), not its eyes as for a MovePlayerPacket.
        player.getTeleportUtil().queue(new TeleportData(new Vec3(packet.getPosition()).up(player.getPlayerYOffset()), false, TeleportData.Source.CHANGE_DIMENSION));
        player.pendingDimensionSwitches++;
        player.queueAcknowledgment(new DimensionSwitchAck(dimension, packet.getLoadingScreenId()));
    }

    // The vanilla server sends runtime id 0 in the player's own RespawnPacket (Player::recheckSpawnPosition) so accept 0 as well as the player's id.
    public static void onRespawn(final BoarPlayer player, final BoarPacketContext context, final RespawnPacket packet) {
        if (!((packet.getRuntimeEntityId() == player.runtimeEntityId || packet.getRuntimeEntityId() == 0) && packet.getState() != RespawnPacket.State.CLIENT_READY)) {
            return;
        }
        player.staticSeatTracker.resetSent(player);
        player.sendLatencyStack(new RespawnStateAck(packet.getState()));
        if (packet.getState() == RespawnPacket.State.SERVER_READY) {
            player.compensatedWorld.markSpawn(CompensatedWorld.SpawnSource.RESPAWN, player.compensatedWorld.getDimension(), packet.getPosition().getX(), packet.getPosition().getZ());
            Boar.debug(player.getSession().name() + ": [movement-debug] queued server teleport source=RespawnPacket runtimeId="
                    + packet.getRuntimeEntityId() + " pos=" + packet.getPosition() + " tick=" + player.tick, Boar.DebugMessage.WARNING);
            player.getTeleportUtil().queue(new TeleportData(new Vec3(packet.getPosition()), false, TeleportData.Source.RESPAWN));
        }
    }

    public static void applyDimensionSwitch(final BoarPlayer player, final DimensionSwitchAck ack) {
        if (player.getVehicleData() != null) {
            player.getVehicleData().invalidateMatchedClaim(player.tick + 1);
        }
        player.pendingDimensionSwitches = Math.max(0, player.pendingDimensionSwitches - 1);
        if (player.compensatedWorld.getDimension() != ack.dimension()) {
            player.currentLoadingScreen = ack.loadingScreenId();
            player.inLoadingScreen = true;
            player.loadingScreens++;
        }
        player.compensatedWorld.clearChunks();
        player.compensatedWorld.setDimension(ack.dimension());
        // The weather of the client's new dimension starts from the rain of the StartGame.
        player.rainTarget = Math.max(player.rainTarget, player.startGameRain);
        player.rainLevel = Math.max(player.rainLevel, player.startGameRain);
        player.ghostBlocks.clearPlacements();
        // LocalPlayer::changeDimension (1037c08bc) keeps the abilities and the actor flags.
    }

    public static void applyRespawnState(final BoarPlayer player, final RespawnStateAck ack) {
        if (player.getVehicleData() != null) {
            player.getVehicleData().invalidateMatchedClaim(player.tick + 1);
            player.getVehicleData().boatTakeover = null;
        }
        // The client puts a dead player back into the world at SERVER_READY (Player::respawn 1094606b8), and resets it (Player::resetUserPos 10944b3e4).
        if (ack.state() == RespawnPacket.State.SERVER_READY && player.isDead()) {
            final AttributeInstance health = player.attributes.get(Attribute.HEALTH);
            health.setValue(health.getMaximum());
            player.hunger = 20;
            List.copyOf(player.mobEffects.activeEffects.keySet()).forEach(player::removeEffect);
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
            player.actorDataFlag.set(EntityFlag.SWIMMING, false);
        }
    }
}
