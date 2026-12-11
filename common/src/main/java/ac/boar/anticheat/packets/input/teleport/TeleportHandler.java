package ac.boar.anticheat.packets.input.teleport;

import ac.boar.anticheat.data.input.PredictionData;
import ac.boar.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.prediction.ticker.base.EntityTicker;
import ac.boar.anticheat.prediction.ticker.impl.PlayerTicker;
import ac.boar.anticheat.teleport.TeleportUtil;
import ac.boar.anticheat.teleport.data.TeleportData;
import ac.boar.anticheat.util.reach.PositionInterpolator;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

public class TeleportHandler {
    private static final float EXEMPT_VELOCITY_MARGIN = 0.5F;
    protected boolean processTeleport(final BoarPlayer player) {
        final TeleportUtil teleports = player.getTeleportUtil();
        final TeleportData data = teleports.takeAcceptedTeleport();
        if (data != null) {
            player.staticSeat = null;
            teleports.markCorrected();
            player.getMovementTrace().log("teleport: accepted source=" + data.getSource()
                    + " target=" + data.getPosition() + " onGround=" + data.isOnGround());
        }

        final int steps = teleports.getInterpolationTicks();
        if (steps > 0) {
            // MovementInterpolatorSystemImpl::_tickSystem clears velocity before each interpolation step
            final Vec3 target = teleports.getInterpolationTarget();
            final Vec3 origin = new Vec3(player.stateVector.position.x, player.nativeOriginY, player.stateVector.position.z);
            final Vec3 next = PositionInterpolator.step(origin, target, steps);
            teleports.setPacketPosition(next);
            player.stateVector.velocity = Vec3.ZERO.clone();
            player.certainVelocity = null;
            teleports.tickInterpolation();
            player.getMovementTrace().log("teleport: interpolation remaining=" + teleports.getInterpolationTicks() + " origin=" + next);
        }
        final boolean skipTravel = teleports.takeSkipTravel();
        final boolean applyWaterInput = teleports.takeApplyTeleportWaterInput();
        if (skipTravel) {
            if (player.certainVelocity != null) {
                player.stateVector.velocity = player.certainVelocity.getVelocity().clone();
                player.certainVelocity = null;
            }
            if (applyWaterInput && new EntityTicker(player).applyWaterPushAfterTeleport()) {
                new PlayerTicker(player).applyWaterInputAfterTeleport();
            }
            player.bestPossibility = Vector.NONE;
            player.predictionResult = new PredictionData(Vec3.ZERO, Vec3.ZERO, player.stateVector.velocity.clone());
            player.lastTickFinalVelocity = player.stateVector.velocity.clone();
            teleports.updateLastKnownValid(new Vec3(player.stateVector.position.x, player.nativeOriginY, player.stateVector.position.z));
        }
        return skipTravel;
    }

    protected void processImmobile(BoarPlayer player) {
        player.clearMovementForImmobileInput();
    }

    // The client does not move the player in a column it lacks, and keeps its velocity for the tick after the column arrives: InitialTickFilterSystem::validChunkFilterTickEntity
    // (0x104a540bc) only removes the movement tick and copies the position into the previous one, so posDelta stays. A knockback the client took meanwhile is that velocity.
    // With mitigations off Boar takes the claimed position, as on every other input, so a claim that leaves the column is predicted from where it is.
    protected void processUnloaded(BoarPlayer player) {
        if (player.certainVelocity != null) {
            player.stateVector.velocity = player.certainVelocity.getVelocity().clone();
            player.certainVelocity = null;
        }
        player.predictionResult = new PredictionData(Vec3.ZERO, Vec3.ZERO, player.stateVector.velocity.clone());
        player.bestPossibility = Vector.NONE;
        if (player.disableMitigations()) {
            player.setPos(player.claim.position().clone());
            player.nativeOriginY = player.claim.nativeOriginY();
        }
    }

    // An exempt input writes the claimed position into the player's state, and the claimed velocity, which Boar never checked, only up to its own velocity
    // before the input, or the server's velocity of this input, plus about the lift of a jump. So a speed or a lift the client claims here does not carry
    // into the next input Boar predicts.
    protected void processExempted(BoarPlayer player) {
        final Vec3 base = player.certainVelocity != null ? player.certainVelocity.getVelocity() : player.stateVector.velocity;
        final Vec3 velocity = LegacyAuthInputPackets.capped(player.claim.delta(), base, EXEMPT_VELOCITY_MARGIN);
        player.setPos(player.claim.position().clone());
        player.nativeOriginY = player.claim.nativeOriginY();
        // The client moved by itself, so its box no longer comes from a server position.
        // A frozen (NO_AI) client takes this path before the immobile one, but it does not move.
        if (!player.isImmobile()) {
            player.boxFromPosition = false;
        }

        // Clear velocity out manually since we haven't handled em.
        player.certainVelocity = null;

        // This is fine, we only need tick end and use before and after to calculate ground.
        player.predictionResult = new PredictionData(Vec3.ZERO, player.stateVector.velocity.y < 0 && player.claim.verticalCollision() ? new Vec3(0, 1, 0) : Vec3.ZERO, velocity.clone());
        if (velocity.distanceTo(player.claim.delta()) > 0) {
            player.getMovementTrace().log("exempt: capped claimed velocity " + player.claim.delta() + " to " + velocity);
        }
        player.stateVector.velocity = velocity;

        player.bestPossibility = Vector.NONE;
    }
}
