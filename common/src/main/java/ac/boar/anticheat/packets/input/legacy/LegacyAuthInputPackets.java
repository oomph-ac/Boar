package ac.boar.anticheat.packets.input.legacy;

import ac.boar.anticheat.check.api.Check;
import ac.boar.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.Boar;
import ac.boar.anticheat.data.PlayerItemInUse;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.data.input.ReplayableActorInput;
import ac.boar.anticheat.data.inventory.BoarItemStack;
import ac.boar.anticheat.data.inventory.UnknownItem;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.packets.input.teleport.TeleportHandler;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.UncertainRunner;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.util.InputUtil;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.Ability;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public class LegacyAuthInputPackets {

    private static final float MAX_CLIENT_DELTA = 16.0F;

    private static ClientClaim claimOf(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        final Vec3 delta = new Vec3(
                MathUtil.clamp(packet.getDelta().getX(), -MAX_CLIENT_DELTA, MAX_CLIENT_DELTA),
                MathUtil.clamp(packet.getDelta().getY(), -MAX_CLIENT_DELTA, MAX_CLIENT_DELTA),
                MathUtil.clamp(packet.getDelta().getZ(), -MAX_CLIENT_DELTA, MAX_CLIENT_DELTA)
        );
        // With IN_CLIENT_PREDICTED_IN_VEHICLE the client sends the position and the delta of the vehicle it drives, else its own (LocalPlayer::sendInput 0x1037bf9b4).
        final VehicleData vehicle = player.getVehicleData();
        final boolean ofVehicle = vehicle != null && packet.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE);
        return new ClientClaim(ofVehicle, new Vec3(packet.getPosition().down(ofVehicle ? vehicle.bodyYOffset() : player.getPlayerYOffset())), packet.getPosition().getY(), delta, packet.getMotion(),
                packet.getInputData().contains(PlayerAuthInputData.HORIZONTAL_COLLISION), packet.getInputData().contains(PlayerAuthInputData.VERTICAL_COLLISION));
    }

    public static void doPostPrediction(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        player.postTick();

        final MovingBody body = player.judged();
        final boolean driverSwitchRider = player.getVehicleData() != null && player.getVehicleData().isDriverSwitchRiderTick(player.tick);
        if (VehicleTicker.serverDriven(player, player.getVehicleData()) || driverSwitchRider) {
            // The server places the rider. Do not correct the rider's client view. Do not use that view as the position or velocity after the ride.
            player.getTeleportUtil().updateLastKnownValid(body.nativePosition());
            player.getMovementTrace().log(driverSwitchRider ? "post: boat driver switch rider, kept acknowledged seat"
                    : "post: server-driven rider, kept acknowledged seat");
            if (!player.getTeleportUtil().hasPendingCorrection() && player.getTeleportUtil().isCorrectionCooldown()) {
                player.getTeleportUtil().setCorrectionCooldown(false);
            }
            correctInputData(player, packet);
            return;
        }

        if (player.insideUnloadedChunk) {
            correctInputData(player, packet);
            return;
        }

        player.getTeleportUtil().updateLastKnownValid(body.nativePosition());

        keepOwnHeight(player);

        // Properly calculated offset by comparing position instead of poorly calculated velocity that get calculated using (pos - prevPos) to account for floating point errors.
        float offset = body.position().distanceTo(player.claim.position());
        final float rawOffset = offset;
        final boolean heldStaticSeat = player.staticSeat != null && player.staticSeat.heldThisTick(player);
        float extraOffset = heldStaticSeat ? 0 : new UncertainRunner(player).extraOffset(offset);
        offset -= extraOffset;

        player.getMovementTrace().log("offset: raw=" + rawOffset + " extra=" + extraOffset
                + " final=" + offset
                + " predictedPos=" + body.position() + " actualPos=" + player.claim.position());

        for (Map.Entry<Class<?>, Check> entry : player.getCheckHolder().entrySet()) {
            Check v = entry.getValue();
            if (v instanceof OffsetHandlerCheck check) {
                check.onPredictionComplete(offset);
            }
        }

        // Keep the predicted movement during a pending correction or its cooldown tick.
        // The horse block and the accept code below share this test. Nothing between them changes the teleport state, the offset or the positions.
        final boolean hasPendingCorrection = player.getTeleportUtil().hasPendingCorrection();
        final boolean inCorrectionCooldown = player.getTeleportUtil().isCorrectionCooldown();
        final boolean canAcceptClient = !hasPendingCorrection && !inCorrectionCooldown;
        final boolean acceptPosition = canAcceptClient && player.claimInStateForm() && offset < player.getPosAcceptanceThreshold() + player.getPositionUlp();

        final var vehicle = player.getVehicleData();
        if (vehicle != null && vehicle.type == VehicleType.HORSE) {
            vehicle.finishSlidingClear(acceptPosition && player.claim.vehicle() && vehicle.matchesMountedEntity(player.compensatedWorld.getEntity(vehicle.vehicleRuntimeId)));
            vehicle.acceptMatchedClaim(player, packet, rawOffset, acceptPosition);
        }

        if (player.disableMitigations()) {
            // The client stays where it claims. The next tick takes the claimed velocity only up to Boar's after an input Boar checked, and only within what the client can reach this tick after one it did not, so a claimed speed or lift does not carry on.
            final Prediction prediction = (Prediction) player.getCheckHolder().get(Prediction.class);
            final boolean checked = prediction != null && prediction.checkedThisTick();
            final Vec3 velocity = checked ? capped(player.claim.delta(), body.velocity(), player.getPosAcceptanceThreshold() + extraOffset) : TeleportHandler.boundExemptVelocity(player, body.velocity());
            if (velocity.distanceTo(player.claim.delta()) > 0) {
                player.getMovementTrace().log("post: capped claimed velocity " + player.claim.delta() + " to " + velocity);
            }
            body.setVelocity(velocity);
            player.lastTickFinalVelocity = velocity.clone();
            if (player.claimInStateForm()) {
                body.setPosition(player.claim.position().clone(), false);
                body.setNativeOriginY(player.claim.nativeOriginY());
            }
        } else {
            final boolean acceptVelocity = canAcceptClient
                    && body.velocity().distanceTo(player.claim.delta()) - extraOffset < player.getPosAcceptanceThreshold();

            // Have to do this due to loss precision, especially elytra!
            if (acceptVelocity) {
                player.getMovementTrace().log("post: accepted client velocity " + player.claim.delta());
                body.setVelocity(player.claim.delta().clone());
            }

            if (acceptPosition) {
                player.getMovementTrace().log("post: accepted client position " + player.claim.position());
                body.setPosition(player.claim.position().clone(), false);
                body.setNativeOriginY(player.claim.nativeOriginY());
            }

            // A zero threshold never accepts velocity, even an exact one, so finishing the repair needs an exact match.
            // An accepted velocity is a copy of the client's, so it matches.
            // Compare each component. Do not test for a zero distance: squaring a tiny difference can underflow (round down) to zero.
            final Vec3 velocity = body.velocity();
            final Vec3 claimed = player.claim.delta();
            final boolean repairVelocityMatches = velocity.x == claimed.x && velocity.y == claimed.y && velocity.z == claimed.z;

            if (vehicle != null && vehicle.awaitingBoatFormatInput && vehicle.driver && vehicle.inputClaimsClientPrediction
                    && vehicle.predictedVehicleUniqueId == vehicle.vehicleUniqueId && !vehicle.invalidVehicleInput && acceptPosition
                    && repairVelocityMatches) {
                // End the repair only after we accept the boat-format result. The input flag arriving is not enough.
                vehicle.awaitingBoatFormatInput = false;
                player.getMovementTrace().log("boat: accepted vehicle-format state, boat-format input arrived");
            }

            if (!canAcceptClient) {
                player.getMovementTrace().log("post: kept prediction (pendingCorrection=" + hasPendingCorrection
                        + " correctionCooldown=" + inCorrectionCooldown + ")");
            }

            if (!hasPendingCorrection && inCorrectionCooldown) {
                player.getTeleportUtil().setCorrectionCooldown(false);
            }
        }

        if (heldStaticSeat && !player.disableMitigations()) {
            player.staticSeat.hold(player);
        }
        correctInputData(player, packet);
    }

    // FlyTriggerSystem::doIntentTick (1051a67d4) starts a flight only with MAY_FLY and when the player rides nothing.
    private static boolean canStartFlight(final BoarPlayer player) {
        return player.abilities.abilities.contains(Ability.MAY_FLY) && !player.isPassenger();
    }

    // The claimed velocity with its horizontal length at most the predicted one's plus the margin, keeping its direction, and its y within the margin of the predicted y.
    private static Vec3 capped(final Vec3 claimed, final Vec3 predicted, final float margin) {
        final float claimedLength = (float) Math.sqrt(claimed.x * claimed.x + claimed.z * claimed.z);
        final float maxLength = (float) Math.sqrt(predicted.x * predicted.x + predicted.z * predicted.z) + margin;
        final float scale = claimedLength > maxLength ? maxLength / claimedLength : 1;
        return new Vec3(claimed.x * scale, MathUtil.clamp(claimed.y, predicted.y - margin, predicted.y + margin), claimed.z * scale);
    }

    public static void correctInputData(final BoarPlayer player, final PlayerAuthInputPacket packet) {
        if (player.isMovementExempted() || player.disableMitigations()) {
            return;
        }

        // https://github.com/GeyserMC/Geyser/blob/master/core/src/main/java/org/geysermc/geyser/translator/protocol/bedrock/entity/player/input/BedrockMovePlayer.java#L90
        // Geyser check for our vertical collision for calculation for ground, do this to prevent possible no-fall bypass.
        packet.getInputData().remove(PlayerAuthInputData.HORIZONTAL_COLLISION);
        packet.getInputData().remove(PlayerAuthInputData.VERTICAL_COLLISION);

        // The client sends its own player's flags, also when it drives a vehicle (LocalPlayer::sendInput 0x1037bf57c).
        if (player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE)) {
            packet.getInputData().add(PlayerAuthInputData.HORIZONTAL_COLLISION);
        }

        if (player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE)) {
            packet.getInputData().add(PlayerAuthInputData.VERTICAL_COLLISION);
        }

        // Prevent player from spoofing this to trick Geyser into sending the wrong ground status.
        packet.setDelta(player.judged().velocity().toVector3f());
    }

    // The inputs that would move an immobile player up or down, which the client ignores while the player is immobile.
    private static final Set<PlayerAuthInputData> IMMOBILE_IGNORED = EnumSet.of(PlayerAuthInputData.JUMPING, PlayerAuthInputData.START_JUMPING,
            PlayerAuthInputData.AUTO_JUMPING_IN_WATER, PlayerAuthInputData.ASCEND_BLOCK, PlayerAuthInputData.DESCEND_BLOCK, PlayerAuthInputData.WANT_DOWN);

    public static void processAuthInput(final BoarPlayer player, final PlayerAuthInputPacket packet, boolean processInputData) {
        final boolean immobile = player.isImmobile();
        Set<PlayerAuthInputData> inputData = packet.getInputData();
        if (immobile) {
            inputData = EnumSet.noneOf(PlayerAuthInputData.class);
            inputData.addAll(packet.getInputData());
            inputData.removeAll(IMMOBILE_IGNORED);
        }
        player.input = new ReplayableActorInput(inputData, packet.getRawMoveVector(), InputUtil.moveVector(player, packet), packet.getRotation(), packet.getInteractRotation(), packet.getInputMode());
        // Stored after the input flags are handled, so that they see the claim of the last tick.
        final ClientClaim claim = claimOf(player, packet);

        player.actorRotation.prevYaw = player.actorRotation.yaw;
        player.actorRotation.prevPitch = player.actorRotation.pitch;
        player.actorRotation.yaw = player.input.rotation().getY();
        player.actorRotation.pitch = player.input.rotation().getX();

        player.prevInteractRotation = player.interactRotation.clone();
        player.interactRotation = player.input.interactRotation().clone();

        player.inputMode = player.input.inputMode();

        if (processInputData) {
            processInputData(player, claim, packet.getInputData());
            updateVanillaOffset(player);

            // Player isn't moving forward but is sprinting, this shouldn't happen unless the player is swimming
            // The client keeps the swim and the sprint flag while the input vector's length is at least 0.7071 long, in any direction
            // as-per SwimTriggerSystem::doTick
            final boolean forward = player.isImmobile() ? keepsSprint(sprintVector(player)) : player.input.moveVector().z > 0;
            if (!forward && player.actorDataFlag.has(EntityFlag.SPRINTING) && !player.actorDataFlag.has(EntityFlag.SWIMMING)) {
                // As in the client's own stop (SprintTriggerSystem::setSprinting 104c78de8), the sprint speed goes with the flag.
                player.setSprinting(false);
                if (!player.disableMitigations()) { // tell the server that the player "wants" to stop sprinting.
                    packet.getInputData().add(PlayerAuthInputData.STOP_SPRINTING);
                }
            }
        }

        final ClientClaim last = player.claim;
        player.claim = claim;
        if (last.vehicle() == claim.vehicle()) {
            player.prevClaim = last.copy();
        } else {
            // The last input described the other body, so the previous claim is Boar's own state.
            final MovingBody body = player.judged();
            player.prevClaim = new ClientClaim(claim.vehicle(), body.position().clone(), body.nativeOriginY(), body.velocity().clone(), last.motion(), last.horizontalCollision(), last.verticalCollision());
        }
        // Before the move as well, since an input Boar does not predict takes the claim as it is.
        keepOwnHeight(player);
    }

    // The eyes the client sends can be the same for two feet heights one float step apart, so keep Boar's height where it gives the same eyes.
    private static void keepOwnHeight(final BoarPlayer player) {
        final MovingBody body = player.judged();
        if (player.claimInStateForm() && player.claim.nativeOriginY() == body.nativeOriginY()) {
            player.claim.position().y = body.position().y;
        }
    }

    private static boolean flagAtTickStart(BoarPlayer player, EntityFlag flag, PlayerAuthInputData start, PlayerAuthInputData stop) {
        if (player.input.has(stop)) {
            return true;
        }
        if (player.input.has(start)) {
            return false;
        }
        return player.actorDataFlag.has(flag);
    }

    private static void updateVanillaOffset(final BoarPlayer player) {
        // VanillaOffsetSystemUtil::_clientTick and UnderWaterSensingSystem::doUnderWaterSensing.
        player.headSampleOffsetY = player.vanillaOffset.previousVanillaOffsetY;
        player.vanillaOffset.previousVanillaOffsetY = player.vanillaOffset.vanillaOffsetY;

        // UpdateHorizontalPoseSystem::update, which runs after the spin's start and stop of the same tick.
        final boolean spinning = (player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS) || player.startsSpinAttack()) && !player.input.has(PlayerAuthInputData.STOP_SPIN_ATTACK);
        final boolean horizontal = player.actorDataFlag.has(EntityFlag.GLIDING)
                || spinning
                || player.actorDataFlag.has(EntityFlag.SWIMMING)
                || player.actorDataFlag.has(EntityFlag.CRAWLING);
        float targetEyeHeight = 1.62001F;
        if (horizontal) {
            targetEyeHeight = 0.4F;
        } else if (player.actorDataFlag.has(EntityFlag.SNEAKING)) {
            // VanillaOffsetSystem::tick uses the world base game version from StartGame.
            targetEyeHeight = 1.62001F - player.sneakingEyeHeightReduction;
        }
        final float targetOffsetY = 1.62001F - targetEyeHeight; // VanillaOffsetSystemUtil::_clientTick - there's supposed to be an offset here but all paths seem to produce zero
        player.vanillaOffset.vanillaOffsetY += (targetOffsetY - player.vanillaOffset.vanillaOffsetY) * 0.5F;
    }

    // The vector the client's sprint test reads. An immobile client still holds its keys, and that test reads them (SetMoveSystem::setPlayerInputRequest 104c53040 and
    // SprintTriggerSystem::doIntentTick 104c98224 have no immobile check), while Boar's move vector of an immobile player is zero.
    private static Vec3 sprintVector(final BoarPlayer player) {
        if (player.doingInventoryAction) {
            return Vec3.ZERO.clone();
        }
        return player.isImmobile() ? InputUtil.heldMoveVector(player.input.rawMoveVector()) : player.input.moveVector();
    }

    // SprintTriggerSystem::doIntentTick keeps a sprint while the vector is at least 0.7071 long, forward, and at most 0.7071 to the side.
    private static boolean keepsSprint(final Vec3 vector) {
        return vector.horizontalLength() >= 0.70710677F && vector.z > 0 && Math.abs(vector.x) <= 0.70710677F;
    }

    // SprintTriggerSystem: no sprint start with 6 food or less without MayFly (doSetRequestTick), or while the used item slows the player (doIntentTick).
    private static boolean canStartSprinting(final BoarPlayer player) {
        return (player.hunger > 6 || player.abilities.abilities.contains(Ability.MAY_FLY))
                && !(player.actorDataFlag.has(EntityFlag.USING_ITEM) && player.getItemInUse().getSlowdownFactor() != 1.0F);
    }

    // Returns true if the client is slowed by item use this tick. That includes a "using" the server's metadata put it in, which we don't track, so go by the client's own vector (raw 1.0 -> 0.1225 by default) and the START_USING_ITEM it echoes back.
    // The client won't start sprinting while this is true.
    private static boolean isClientItemSlowed(final BoarPlayer player, final ClientClaim claim, final Set<PlayerAuthInputData> refused) {
        if (player.input.has(PlayerAuthInputData.START_USING_ITEM) && !refused.contains(PlayerAuthInputData.START_USING_ITEM)) {
            return true;
        }
        final float rawLen = player.input.moveVector().horizontalLength();
        final float mx = claim.motion().getX(), my = claim.motion().getY();
        return rawLen > 1.0E-4F && (float) Math.sqrt(mx * mx + my * my) < rawLen * 0.5F;
    }

    // Removes the refused flags from packetInputData, so the server does not get them.
    public static void processInputData(final BoarPlayer player, final ClientClaim claim, final Set<PlayerAuthInputData> packetInputData) {
        final Set<PlayerAuthInputData> refused = EnumSet.noneOf(PlayerAuthInputData.class);
        player.abilities.startInput();
        player.tickRain();
        if (!player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
            player.sinceTridentUse = 0;
        }

        // ViewT<StrictEntityContext, Include<InterpolateMovementNeededComponent>, SwimAmountComponent, ActorDataFlagComponent const>::each<void (*)(StrictEntityContext const&, SwimAmountComponent&, ActorDataFlagComponent const&)>
        // and registerActorMovementTickSystems
        final boolean swimmingAtTickStart = flagAtTickStart(player, EntityFlag.SWIMMING, PlayerAuthInputData.START_SWIMMING, PlayerAuthInputData.STOP_SWIMMING);
        final boolean crawlingAtTickStart = flagAtTickStart(player, EntityFlag.CRAWLING, PlayerAuthInputData.START_CRAWLING, PlayerAuthInputData.STOP_CRAWLING);
        player.swimAmount.swimAmount = swimmingAtTickStart || crawlingAtTickStart ? Math.min(player.swimAmount.swimAmount + 0.1F, 1.0F) : Math.max(player.swimAmount.swimAmount - 0.1F, 0.0F);

        // PlayerMovement::calculateMoveVector (105c32640) reads the flags before the triggers of the tick change them.
        final boolean sneaksOrCrawls = player.actorDataFlag.has(EntityFlag.SNEAKING) || player.actorDataFlag.has(EntityFlag.CRAWLING);
        final boolean holdsSneak = player.input.has(PlayerAuthInputData.SNEAK_DOWN) || player.input.has(PlayerAuthInputData.DESCEND);
        final boolean slowsInput = (sneaksOrCrawls || holdsSneak) && !player.abilities.travelsFlying() && !player.actorDataFlag.has(EntityFlag.SWIMMING);
        player.sneaking.startInput(slowsInput, sneaksOrCrawls ? player.swiftSneakLevel : 0);

        final Vec3 moveVector = player.input.moveVector();
        final Vec3 sprintVector = sprintVector(player);
        for (final PlayerAuthInputData input : player.input.inputData()) {
            switch (input) {
                case START_GLIDING -> {
                    final boolean canGlide = player.canGlide();
                    player.actorDataFlag.set(EntityFlag.GLIDING, canGlide);
                    if (!canGlide && !player.disableMitigations()) {
                        refused.add(input);
                    }
                }
                case STOP_GLIDING -> player.actorDataFlag.set(EntityFlag.GLIDING, false);

                case START_SPRINTING -> {
                    // An immobile player gets the client's start test, at least 0.7071 forward.
                    final boolean canSprint = (player.isImmobile() ? sprintVector.getZ() >= 0.70710677F : moveVector.getZ() > 0) && canStartSprinting(player);
                    player.setSprinting(canSprint);
                    player.clientSprintIntent = true;
                    player.serverClearedSprint = false;

                    // Don't let player send an START_SPRINTING to force server to send back a sprinting attribute or allow the
                    // client to trick the server into letting it get sprinting speed while not moving forward.
                    if (!canSprint && !player.disableMitigations()) {
                        refused.add(input);
                    }
                }
                case STOP_SPRINTING -> {
                    player.setSprinting(false);
                    player.clientSprintIntent = false;
                    player.serverClearedSprint = false;
                }

                case START_SWIMMING -> player.actorDataFlag.set(EntityFlag.SWIMMING, true);
                case STOP_SWIMMING -> player.actorDataFlag.set(EntityFlag.SWIMMING, false);

                case START_SNEAKING -> player.actorDataFlag.set(EntityFlag.SNEAKING, true);
                case STOP_SNEAKING -> player.actorDataFlag.set(EntityFlag.SNEAKING, false);

                case START_FLYING -> {
                    if (canStartFlight(player)) {
                        player.abilities.toggleFlight(true);
                        player.abilities.setBase(Ability.FLYING, true);
                        // FlyTriggerSystem::doActionTick (1051a6934). The travel is a flight only from the next input on.
                        player.fallDistance.fallDistance = 0;
                    } else if (!player.disableMitigations()) {
                        refused.add(input);
                    }
                }
                case STOP_FLYING -> {
                    // FlyTriggerSystem::doActionTick (1051a6934) takes a start that is allowed over a stop of the same input.
                    if (!player.input.has(PlayerAuthInputData.START_FLYING) || !canStartFlight(player)) {
                        player.abilities.toggleFlight(false);
                        player.abilities.setBase(Ability.FLYING, false);
                    }
                }

                case START_SPIN_ATTACK -> {
                    player.falseSpinAttack = !player.startsSpinAttack();
                    if (player.falseSpinAttack && !player.disableMitigations()) {
                        refused.add(input);
                    } else {
                        player.serverSpinAttack = true;
                    }
                }
                case STOP_SPIN_ATTACK -> {
                    if (!player.serverSpinAttack && !player.actorDataFlag.has(EntityFlag.DAMAGE_NEARBY_MOBS) && !player.disableMitigations()) {
                        refused.add(input);
                    }
                    player.serverSpinAttack = false;
                }

                case START_USING_ITEM -> {
                    // We prefer to obtain the item use state only from transactions now (click-air starts, release/finish stops)
                    // This input can arrive after the client already let go (since PAI is end-of-tick), so it must not turn "using" back on
                    final PlayerItemInUse use = player.getItemInUse();
                    final boolean usesASlot = player.actorDataFlag.has(EntityFlag.USING_ITEM) && use.getSlot() >= 0;
                    // The first input after a click comes before the MobEquipment of the clicked slot, so it is checked against that slot.
                    final boolean waitsForMobEquipment = usesASlot && use.getSlot() != player.compensatedInventory.heldItemSlot && !use.isSelectedSinceStart()
                            && player.tick <= use.getTransactionStartTick() + 1;
                    final ItemData itemData = player.compensatedInventory.inventoryContainer.get(waitsForMobEquipment ? use.getSlot() : player.compensatedInventory.heldItemSlot).getData();
                    if (usesASlot && !waitsForMobEquipment && !use.isFromClaim() && !player.disableMitigations()
                            && (itemData.getDefinition() == null || itemData.getDefinition().getRuntimeId() != use.getStack().getDefinition().getRuntimeId())) {
                        refused.add(input);
                        continue;
                    }
                    BoarItemStack itemStack = player.gameContent.items().stack(itemData);

                    // TODO: Try and debug inventory issues further.
                    if (itemStack.isEmpty()) {
                        continue;
                    }

                    // Still keep the server from starting a use with an item that can't be used
                    if (!player.getItemInUse().canBeUsed(itemData, itemStack.item()) && !player.disableMitigations()) {
                        refused.add(input);
                        continue;
                    }

                    if (!player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
                        Boar.debug(player.getSession().name() + ": [item-use-debug] tick=" + player.tick + " START_USING_ITEM input ignored, no use transaction (not using)", Boar.DebugMessage.INFO);
                    }
                }

                // Should we really validate crawling, I mean sure 1 block gap, but it's that big of advantage if they lose speed
                // in the process? It's not *that* big of an advantage since it's not really hard to get into crawling mode anyway.
                // But maybe we should still validate it in case some parkour server start complaining.
                case START_CRAWLING -> player.actorDataFlag.set(EntityFlag.CRAWLING, true);
                case STOP_CRAWLING -> player.actorDataFlag.set(EntityFlag.CRAWLING, false);
            }
        }

        // StopGlidingIntentSystem (104c7a7fc), also for a glide that the server gives (measured on 1.26.51). An item that Boar does not know may be an elytra.
        if (player.actorDataFlag.has(EntityFlag.GLIDING) && (player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) || player.isPassenger()
                || !player.canGlide() && !UnknownItem.is(player.compensatedInventory.armorContainer.getBacking(1).getData()))) {
            player.getMovementTrace().log("glide: stopped, player is on ground, rides or has no elytra");
            player.actorDataFlag.set(EntityFlag.GLIDING, false);
        }

        if (player.getItemInUse().isServerOnlyUse()) {
            // Shit hack, I know I'm too lazy to properly check for when the item is actually usable eg: riptide trident in water.
            // Also, there are bugs in bedrock where the player can still use even tho they're not supposed to so what we get will never
            // be reliable (https://bugs.mojang.com/browse/MCPE/issues/MCPE-178647), call me out for being lazy but blame bugrock.
            if (!player.actorDataFlag.has(EntityFlag.USING_ITEM)) {
                player.getInventoryAccessor().releaseItem();
            }

            player.actorDataFlag.set(EntityFlag.USING_ITEM, false);
            player.getItemInUse().setServerOnlyUse(false);
        }
        // The server stopped a sprint the client started itself. Its value lasts one tick (there's another comment about this
        // somewhere else pls read that) after that the client turns sprint back on by itself if the sprint key is still held and it
        // can sprint, and doesn't send START_SPRINTING
        if (player.serverClearedSprint) {
            if (player.actorDataFlag.has(EntityFlag.SPRINTING)) {
                player.serverClearedSprint = false;
            } else if (player.tick >= player.serverClearedSprintTick + 2
                    && player.input.has(PlayerAuthInputData.SPRINT_DOWN)
                    && sprintVector.getZ() >= 0.7071F
                    && canStartSprinting(player)
                    && !isClientItemSlowed(player, claim, refused)) {
                player.setSprinting(true);
                player.serverClearedSprint = false;
                Boar.debug(player.getSession().name() + ": [sprint-debug] tick=" + player.tick + " silent re-sprint after server stop", Boar.DebugMessage.INFO);
            }
        }

        packetInputData.removeAll(refused);
    }
}
