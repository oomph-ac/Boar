package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.vanilla.Attribute;
import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import ac.boar.anticheat.ack.types.DimensionSwitchAck;
import ac.boar.anticheat.ack.types.RespawnStateAck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.check.impl.reach.Reach;
import ac.boar.anticheat.check.impl.badpackets.BadPacketA;
import ac.boar.anticheat.check.impl.timer.Timer;
import ac.boar.anticheat.packets.input.teleport.TeleportHandler;
import ac.boar.anticheat.packets.other.VehiclePackets;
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
import ac.boar.anticheat.prediction.ScaffoldingActionSystem;
import ac.boar.anticheat.prediction.SpinHitRetry;
import ac.boar.anticheat.prediction.TickSystems;
import ac.boar.anticheat.prediction.MovementSnapshotComponent;
import ac.boar.anticheat.prediction.SpinAttackSystem;
import ac.boar.anticheat.prediction.vehicle.ExitVehicleSystem;
import ac.boar.anticheat.prediction.vehicle.VehiclePredictionRunner;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.compensated.world.base.CompensatedWorld;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.Dimension;
import ac.boar.anticheat.util.DimensionUtil;
import ac.boar.anticheat.util.geyser.BoarChunk;
import ac.boar.anticheat.util.geyser.BoarChunkSection;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.protocol.BoarPacketContext;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;

import java.util.List;
import java.util.function.Consumer;

public class AuthInputPackets extends TeleportHandler {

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
                // The client still ran this tick.
                runActorLinks(player);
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

    // The tick of one input, in the order it runs.
    private final TickSystems<InputTick> systems = new TickSystems<InputTick>()
            .register("ActorLinkSystem", this::actorLinks)
            .register("Boar: ItemInUse.preTick", this::itemInUsePreTick)
            .register("Player::normalTick, the sleep", this::sleep)
            .register("Boar: the input of the packet", MovementInputSystems::readInput)
            .register("CurrentSwimAmountSystem", MovementInputSystems::currentSwimAmount)
            .register("ClientInputUpdateSystem", MovementInputSystems::sneaking)
            .register("SpinAttackSystem", MovementInputSystems::spinAttack)
            .register("Boar: START_USING_ITEM", MovementInputSystems::itemUse)
            .register("SprintTriggerSystem", MovementInputSystems::sprintTrigger)
            .register("Boar: the sprint after the server stopped it", MovementInputSystems::sprintAfterServerStop)
            .register("SprintTriggerSystem, the stop", MovementInputSystems::stopSprintWithoutForward)
            .register("FlyTriggerSystem", MovementInputSystems::flyTrigger)
            .register("GlideTriggerSystem", MovementInputSystems::glideTrigger)
            .register("StopGlidingIntentSystem", MovementInputSystems::stopGliding)
            .register("SneakTriggerSystem", MovementInputSystems::sneakTrigger)
            .register("UpdateHorizontalPoseSystem, VanillaOffsetSystem", MovementInputSystems::vanillaOffset)
            .register("Boar: the claim of the packet", MovementInputSystems::takeClaim)
            .register("Boar: ack debug", this::ackDebug)
            .register("InitialTickFilterSystem::ValidChunkFilter", this::validChunkFilter)
            .register("Boar: MovementTrace.begin", this::traceBegin)
            .register("Boar: Reach.validatePending", this::reachValidatePending)
            .register("Boar: BoarPlayer.tick", this::playerTick)
            .register("VehicleManagementSystems", this::vehicleManagementSystems)
            .register("Boar: follower histories, then DolphinBoostSystem", this::tickFollowerHistories)
            .register("Boar: path of the input", this::path)
            .register("Boar: start velocity", predicted(tick -> tick.runner.findBestTickStartVelocity()), TickSystems.Category.RERUN_BY_RETRY)
            .register("LiquidBlocksFetch, InWaterSensingSystem", predicted(PlayerMoveSystems::senseWater), TickSystems.Category.RERUN_BY_RETRY)
            .register("UnderWaterSensingSystem", predicted(PlayerMoveSystems::senseEyes), TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: the end of a swim out of the water", predicted(PlayerMoveSystems::endSwimOutOfWater), TickSystems.Category.RERUN_BY_RETRY)
            .register("SpinAttackSystem, the launch and the end", this::spinAttack, TickSystems.Category.RERUN_BY_RETRY)
            .register("ClientInputUpdateSystem, the move vector", predicted(PlayerMoveSystems::slowInput), TickSystems.Category.RERUN_BY_RETRY)
            .register("ItemUseSlowdownApplySystem", predicted(PlayerMoveSystems::slowInputByItemUse), TickSystems.Category.RERUN_BY_RETRY)
            .register("VerticalFlySpeedControlSystem", predicted(PlayerMoveSystems::controlVerticalFlySpeed), TickSystems.Category.RERUN_BY_RETRY)
            .register("WaterSinkInputSystem", predicted(PlayerMoveSystems::sinkInWater), TickSystems.Category.RERUN_BY_RETRY)
            .register("ScaffoldingActionSystem", predicted(tick -> ScaffoldingActionSystem.tick(tick.player)), TickSystems.Category.RERUN_BY_RETRY)
            .register("MobJumpSystem", predicted(PlayerMoveSystems::jump), TickSystems.Category.RERUN_BY_RETRY)
            .register("UpdateOnewayCollisionsSystem", predicted(PlayerMoveSystems::updateOnewayCollisions), TickSystems.Category.RERUN_BY_RETRY)
            .register("SwimControlSystem", predicted(PlayerMoveSystems::controlSwim), TickSystems.Category.RERUN_BY_RETRY)
            .register("ActorTravelSystems", predicted(PlayerMoveSystems::travel), TickSystems.Category.RERUN_BY_RETRY)
            .register("ActorMoveSystem", predicted(PlayerMoveSystems::move), TickSystems.Category.RERUN_BY_RETRY)
            .register("MobMovementClimb to MobMovementFriction", predicted(PlayerMoveSystems::applyDragAndGravity), TickSystems.Category.RERUN_BY_RETRY)
            .register("MobMovementClimbOutOfLiquid", predicted(PlayerMoveSystems::climbOutOfLiquid), TickSystems.Category.RERUN_BY_RETRY)
            .register("GeyserBoostSystem", predicted(PlayerMoveSystems::boostByGeyser), TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: the drawn place of an exit", predicted(tick -> ExitVehicleSystem.takeDrawnPlace(tick.player)), TickSystems.Category.RERUN_BY_RETRY)
            .register("EntityInsideSystem", this::entityInside, TickSystems.Category.RERUN_BY_RETRY)
            .register("MoveTowardsClosestSpaceSystem", this::moveTowardsClosestSpace, TickSystems.Category.RERUN_BY_RETRY)
            .register("BlockClimberSystem", this::blockClimber, TickSystems.Category.RERUN_BY_RETRY)
            .register("BlockPosNotificationSystem", this::blockPosNotification, TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: prediction result", predicted(tick -> tick.runner.storeResult()), TickSystems.Category.RERUN_BY_RETRY)
            .register("Boar: SpinHitRetry", predicted(tick -> SpinHitRetry.attempt(tick.player, tick.start, tick.rerun)))
            .register("Boar: DolphinBoost.retry", predicted(tick -> DolphinBoost.retry(tick.player, tick.start, tick.rerun)))
            .register("Boar: CollisionRetry", predicted(tick -> CollisionRetry.attempt(tick.player, tick.start, tick.rerun)))
            .register("Boar: BoatTopRetry", predicted(tick -> BoatTopRetry.attempt(tick.player, tick.start, tick.rerun)))
            .register("Boar: EarlyVelocityRetry", predicted(tick -> EarlyVelocityRetry.attempt(tick.player, tick.start, tick.rerun)))
            .register("LocalPlayer::aiStep, the stop of a flight that landed", this::flightLanding)
            .register("Boar: Prediction.onPredictedInput", this::predictedInput)
            .register("Boar: chunks after the move", this::chunksAfterMove)
            .register("TickMovementEffectsSystem", this::tickMovementEffects)
            .register("Boar: MovementJudge.judge", this::judge)
            .register("TickMobEffectsSystem", this::tickMobEffects);

    // A step that only an input on the prediction path runs.
    private static TickSystems.Step<InputTick> predicted(final Consumer<InputTick> system) {
        return tick -> {
            if (tick.runner != null) {
                system.accept(tick);
            }
            return true;
        };
    }

    private boolean actorLinks(final InputTick tick) {
        runActorLinks(tick.player);
        return true;
    }

    // Runs the links that the client has since its last tick (ActorLinkSystem 10506da90).
    private static void runActorLinks(final BoarPlayer player) {
        Runnable link;
        while ((link = player.actorLinks.poll()) != null) {
            link.run();
        }
        player.leavePlace = null;
    }

    private boolean itemInUsePreTick(final InputTick tick) {
        // Before the input data, whose sprint check reads the use the client may have stopped in this tick.
        tick.player.getItemInUse().preTick();
        return true;
    }

    private boolean sleep(final InputTick tick) {
        tick.player.sleep.tick(tick.packet);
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
        final boolean handlesTeleport = packet.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT);
        if (player.getVehicleData() != null) {
            player.getVehicleData().updateFromInput(packet);
        }
        player.horseJumpInput.tick(player, packet.getTick(), packet.getInputData().contains(PlayerAuthInputData.JUMPING));

        if (player.getVehicleData() != null) {
            // The client gets off by itself before the server answers. A server's teleport that it has not handled yet comes later, on foot.
            final ExitVehicleSystem.Exit localExit = localExit(player);
            if (localExit != null) {
                // horseJumpInput already has the client's reset from the leave request (VehiclePackets), so keep it.
                leaveRide(player, localExit);
                player.getMovementTrace().log("path: vehicle, the client left it on its own before the server answered, " + localExit);
            } else if (player.getTeleportUtil().takenBeforeAnswer(handlesTeleport, VehicleTicker.clientSimulates(player, player.getVehicleData()) && !player.getVehicleData().inputClaimsClientPrediction)) {
                player.tickFollowerHistories(true);
                player.getMovementTrace().log("path: vehicle, left it before the dismount teleport arrived, held");
                player.compensatedWorld.cleanChunksAtPlayerPosition();
                player.tickEffects();
                return false;
            }
        } else if (player.getTeleportUtil().takeTickBeforeAnswer(handlesTeleport)) {
            // That tick skipped travel. This input moves normally below.
            this.processTeleport(player);
            this.entityInside(tick);
            this.blockClimber(tick);
            this.blockPosNotification(tick);
            player.getMovementTrace().log("path: the client handled the dismount teleport on the held input; ran that tick, now moving normally");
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
        final boolean linked = player.linkTick == player.tick;
        if (player.getVehicleData() != null || linked) {
            player.standingInputs = 0;
            player.getTeleportUtil().tickRide();
            // A rider with its chunk has a movement tick, which uses up the tick of a teleport.
            if (!player.insideUnloadedChunk) {
                player.getTeleportUtil().dropTeleportTick();
            }
            if (player.getVehicleData() != null) {
                player.getMovementTrace().log("path: vehicle");
                new VehiclePredictionRunner(player).run();
            } else {
                player.getMovementTrace().log("path: got on and off a vehicle in this tick, no movement expected");
                processSkipped(player);
                boundAtRest(player, player.stateVector.velocity);
            }
        } else if (this.processTeleport(player)) {
            player.getMovementTrace().log("path: teleport, skipped ordinary travel");
        } else if (player.staticSeat != null && player.staticSeat.prepare(player, packet)) {
            // Static seat does not move.
        } else if (player.insideUnloadedChunk && !player.inLoadingScreen) {
            player.getMovementTrace().log("path: unloaded chunk, no movement expected");
            if (tick.prediction != null) {
                tick.prediction.onUnloadedChunkInput();
            }
            processUnloaded(player);
        } else if (standsForLoadingScreen(player)) {
            player.getMovementTrace().log("path: loading screen, no movement expected");
            processSkipped(player);
            boundAtRest(player, player.stateVector.velocity);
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

    private boolean spinAttack(final InputTick tick) {
        if (tick.runner != null) {
            SpinAttackSystem.tick(tick.player);
        } else {
            SpinAttackSystem.tickUnpredicted(tick.player);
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
        // The client has no movement tick in a column it lacks, or from the start of a loading screen to the client's first movement tick after it.
        if (player.insideUnloadedChunk || player.inLoadingScreen || player.standingInputs > 0) {
            return;
        }
        final Vec3 velocity = player.stateVector.velocity.clone();
        system.accept(player);
        if (tick.claimedVelocity) {
            // The claim already has what these blocks do to the velocity.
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

    // LocalPlayer::aiStep (1037b74fc): a flight that ends the tick on the ground stops in the base layer, unless the player is in creative with MAY_FLY.
    private static void stopFlightOnLanding(final BoarPlayer player, final boolean onGround) {
        if (!onGround || player.abilities.layered(Ability.FLYING) != Boolean.TRUE) {
            return;
        }
        if (player.actorGameType.gameType == GameType.CREATIVE && player.abilities.layered(Ability.MAY_FLY) == Boolean.TRUE) {
            return;
        }
        player.getMovementTrace().log("flying: landed, flight stopped");
        player.abilities.setBase(Ability.FLYING, false);
    }

    private boolean flightLanding(final InputTick tick) {
        final BoarPlayer player = tick.player;
        if (tick.runner != null) {
            stopFlightOnLanding(player, player.entityContext.hasComponent(OnGroundFlagComponent.TYPE));
        } else if (!player.isPassenger()) {
            // Boar did not move the player, so the landing is the claim's: a vertical collision on a move down.
            stopFlightOnLanding(player, player.claim.verticalCollision() && player.claim.nativeOriginY() < player.prevClaim.nativeOriginY());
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
        player.drawnMove = Vec3.ZERO;
        player.insideUnloadedChunk = !player.compensatedWorld.isLoadedAt(player.mover().nativePosition());
        player.compensatedWorld.cleanChunksAtPlayerPosition();
        return true;
    }

    private boolean tickMovementEffects(final InputTick tick) {
        tick.player.postTick();
        return true;
    }

    private boolean judge(final InputTick tick) {
        MovementJudge.judge(tick.player, tick.packet);
        return true;
    }

    private boolean tickMobEffects(final InputTick tick) {
        tick.player.tickEffects();
        return true;
    }

    // Ends the ride on this input, with the rider at its exit.
    private static void leaveRide(final BoarPlayer player, final ExitVehicleSystem.Exit exit) {
        player.setVehicleData(null);
        exit.place(player);
        player.boxFromPosition = true;
    }

    // The client gets off right after its InteractPacket LEAVE_VEHICLE, before the server answers (ExitVehicleSystemImpl::_tickExitVehicle 10519c508), and its next input is on foot.
    // Null when the ride goes on.
    private static ExitVehicleSystem.Exit localExit(final BoarPlayer player) {
        final VehicleData vehicle = player.getVehicleData();
        if (!vehicle.pendingLeave || vehicle.inputClaimsClientPrediction) {
            return null;
        }
        final ExitVehicleSystem.Search search = VehiclePackets.exitSearch(player, vehicle);
        final ExitVehicleSystem.Exit exit = search == null ? null : ExitVehicleSystem.beside(player, search);
        if (exit == null) {
            player.getMovementTrace().log("ride: the rider asked to get off, and Boar has no place for it");
        }
        return exit;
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
        player.getTeleportUtil().queue(new TeleportData(new Vec3(packet.getPosition()), packet.isOnGround(), source, packet.getRidingRuntimeEntityId()));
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
        player.pendingDimensionSwitches = Math.max(0, player.pendingDimensionSwitches - 1);
        if (player.compensatedWorld.getDimension() != ack.dimension()) {
            player.currentLoadingScreen = ack.loadingScreenId();
            player.inLoadingScreen = true;
            player.changesDimension = true;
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
