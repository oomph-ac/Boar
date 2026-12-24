package ac.boar.anticheat.packets.input;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.check.api.Check;
import ac.boar.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.packets.input.teleport.TeleportHandler;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.player.data.VehicleType;
import ac.boar.anticheat.prediction.UncertainRunner;
import ac.boar.anticheat.prediction.vehicle.VehicleTicker;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

import java.util.Map;

// Compares what the client claims of its tick with Boar's own, and puts Boar's result into the packet for the server.
public final class MovementJudge {
    private static final float MAX_CLIENT_DELTA = 16.0F;

    public static ClientClaim claimOf(final BoarPlayer player, final PlayerAuthInputPacket packet) {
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

    public static void takeClaim(final BoarPlayer player, final ClientClaim claim) {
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

    public static void judge(final BoarPlayer player, final PlayerAuthInputPacket packet) {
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

    // The eyes the client sends can be the same for two feet heights one float step apart, so keep Boar's height where it gives the same eyes.
    private static void keepOwnHeight(final BoarPlayer player) {
        final MovingBody body = player.judged();
        if (player.claimInStateForm() && player.claim.nativeOriginY() == body.nativeOriginY()) {
            player.claim.position().y = body.position().y;
        }
    }
}
