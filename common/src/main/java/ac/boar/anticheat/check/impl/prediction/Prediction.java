package ac.boar.anticheat.check.impl.prediction;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.check.api.BaseCheck;
import ac.boar.anticheat.check.api.Check;
import ac.boar.api.anticheat.annotations.CheckInfo;
import ac.boar.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.boar.anticheat.data.EntityDimensions;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.PredictedMovementComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.player.data.MovingBody;
import ac.boar.anticheat.player.data.VehicleData;
import ac.boar.anticheat.prediction.engine.data.VectorType;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

@CheckInfo(name = "Prediction")
public class Prediction extends BaseCheck implements OffsetHandlerCheck {

    private static final float DRIFT_CONTACT_EPSILON = 1.0E-4F;
    private static final float UNLOADED_CLAIM_MARGIN = 1.0F;
    private static final float FROZEN_TOLERANCE = 1.0E-3F;

    private final Check correction;

    private long lastFlagTick = Long.MIN_VALUE;
    private int suppressedFails;
    private float suppressedMaxPosDiff;

    // The tick of the last input whose offset Boar checked, or that it flagged
    private long checkedTick = Long.MIN_VALUE;

    public Prediction(BoarPlayer player) {
        super(player);

        this.correction = new BaseCheck(player, "MovementCorrection", "", false);
    }

    @Override
    public void onPredictionComplete(float posDiff) {
        if (player.tick < 10 || !this.shouldDoFail()) {
            return;
        }
        this.checkedTick = player.tick;

        final float positionUlp = player.getPositionUlp();
        final float acceptanceThreshold = player.getPosAcceptanceThreshold() + positionUlp;
        final float alertThreshold = Boar.getConfig().alertThreshold() + positionUlp;
        final boolean staticSeatMismatch = this.player.staticSeat != null && this.player.staticSeat.mismatchedThisTick(this.player);
        final MovingBody body = player.judged();

        if (!staticSeatMismatch && posDiff < acceptanceThreshold) {
            if (player.claimInStateForm()) {
                body.setRawPosition(player.claim.position().clone());
                body.setNativeOriginY(player.claim.nativeOriginY());
            }
            return;
        }

        if (posDiff > 1e-6) {
            Boar.debug(player.getSession().name() + ": [movement-debug] prediction posDiff tick=" + player.tick + " posDiff=" + posDiff + " acceptance/max=" + acceptanceThreshold + " alert=" + alertThreshold + " type=" + player.bestPossibility.getType() + " predictedPos=" + body.position() + " actualPos=" + player.claim.position() + " predictedDelta=" + body.velocity() + " actualDelta=" + player.claim.delta(), Boar.DebugMessage.WARNING);
        }
        if (!staticSeatMismatch && posDiff < alertThreshold) {
            // The difference is above the acceptance threshold but below the alert threshold.
            if (!player.disableMitigations()) {
                this.driftTowardsClient(body);
            }
            return;
        }

        // Dump the retained movement trace so the failure can be re-created and inspected.
        final boolean claimedHorizontal = player.claim.horizontalCollision();
        final boolean claimedVertical = player.claim.verticalCollision();
        final String failureInfo = "prediction failure tick=" + player.tick
                + " posDiff=" + posDiff + " alertThreshold=" + alertThreshold
                + " acceptance=" + acceptanceThreshold
                + " type=" + player.bestPossibility.getType()
                + " predictedPos=" + body.position() + " actualPos=" + player.claim.position()
                + " predictedDelta=" + body.velocity() + " actualDelta=" + player.claim.delta()
                + " serverCollision=(h=" + player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE) + ",v=" + player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE) + ")"
                + " claimedCollision=(h=" + claimedHorizontal + ",v=" + claimedVertical + ")";
        player.getTeleportUtil().correct();
        this.flag(posDiff, failureInfo);
    }

    // With mitigations off, flag a predicted input whose predicted or claimed chunk is not loaded when the claim is more than a block past the prediction.
    public void onPredictedInput(final Vec3 start) {
        if (player.tick < 10 || !player.disableMitigations()
                || player.compensatedWorld.isLoadedAt(player.nativePosition())
                && player.compensatedWorld.isChunkLoadedAt(player.claim.position().x, player.claim.position().z)
                || !this.canCheckUnloadedChunks()) {
            return;
        }
        final float claimed = start.distanceTo(player.claim.position());
        final float predicted = start.distanceTo(player.stateVector.position);
        if (claimed > predicted + UNLOADED_CLAIM_MARGIN) {
            this.flag(claimed, "claim into an unloaded chunk tick=" + player.tick + " claimedMove=" + claimed + " predictedMove=" + predicted
                    + " start=" + start + " actualPos=" + player.claim.position());
        }
    }

    // With mitigations off, flag a move from a claim in a column the server never sent, or one still unanswered while the client's answers are more than a second late: the client does not move the player there (InitialTickFilterSystem::validChunkFilterTickEntity 0x104a540bc).
    public void onUnloadedChunkInput() {
        final Vec3 from = player.prevClaim.position();
        if (player.tick < 10 || !player.disableMitigations() || player.clientSideGeneration || player.compensatedWorld.wasSentAt(from.x, from.z) && !this.holdsTheAnswerFor(from) || !this.canCheckUnloadedChunks()) {
            return;
        }
        final float moved = from.distanceTo(player.claim.position());
        if (moved > FROZEN_TOLERANCE) {
            this.flag(moved, "moved in a chunk the client does not have tick=" + player.tick + " from=" + from + " actualPos=" + player.claim.position());
        }
    }

    private boolean holdsTheAnswerFor(final Vec3 position) {
        return player.getLatencyUtil().answerWaitNs() > PredictedMovementComponent.HELD_ANSWER_NS && player.ghostBlocks.awaitsChunk(GenericMath.floor(position.x) >> 4, GenericMath.floor(position.z) >> 4);
    }

    private boolean canCheckUnloadedChunks() {
        return player.disableMitigations()
                && player.getVehicleData() == null
                && !player.isDead()
                && !player.getTeleportUtil().correctedWithin(1)
                && this.canFlagOutsideChunks();
    }

    private void flag(final float posDiff, final String failureInfo) {
        this.checkedTick = player.tick;
        final String consoleTrace;
        if (Boar.getConfig().debugMode() && Boar.getInstance().getPlatform().developerDebug()) {
            consoleTrace = player.getMovementTrace().dump(failureInfo);
            Boar.getInstance().getPlatform().logger().warn("[movement-trace] " + player.getSession().name() + ": " + consoleTrace);
        } else {
            consoleTrace = null;
        }

        final int cooldown = Boar.getConfig().correctionFlagCooldownTicks();
        if (this.lastFlagTick != Long.MIN_VALUE && player.tick - this.lastFlagTick < cooldown) {
            this.suppressedFails++;
            if (posDiff > this.suppressedMaxPosDiff) {
                this.suppressedMaxPosDiff = posDiff;
            }
            Boar.debug(player.getSession().name() + ": [movement-debug] correction flag on cooldown tick=" + player.tick
                    + " suppressed=" + this.suppressedFails
                    + " maxPosDiff=" + this.suppressedMaxPosDiff, Boar.DebugMessage.WARNING);
            return;
        }

        String suppressedNote = "";
        if (this.suppressedFails > 0) {
            suppressedNote = " +" + this.suppressedFails + " extra fails since last flag, maxPosDiff="
                    + this.suppressedMaxPosDiff + ")";
            this.suppressedFails = 0;
            this.suppressedMaxPosDiff = 0;
        }
        this.lastFlagTick = player.tick;

        final boolean checkEnabled = !Boar.getConfig().disabledChecks().contains("Correction");
        final String verbose = "o: " + posDiff + suppressedNote;
        if (checkEnabled) {
            if (Boar.getConfig().debugMode()) {
                final String trace = consoleTrace != null ? consoleTrace : player.getMovementTrace().dump(failureInfo + suppressedNote);
                this.correction.fail(verbose + "\n" + trace);
            } else {
                this.correction.fail(verbose);
            }
            return;
        }
        if (Boar.getConfig().debugMode() && consoleTrace == null) {
            player.getMovementTrace().flush(failureInfo + suppressedNote);
        }
    }

    /**
     * Moves the server position a small step towards the client position by a small amount.
     *
     * <p>The client and the server can stay out of sync by a small amount for many ticks if the correction threshold set is high enough.
     * The difference can grow until Boar must send a correction, which the player sees as a sudden rubberband. This
     * drift removes the difference slowly, so no correction is necessary.
     *
     * <p>The drift applies only to the X and Z axes. The Y axis keeps the value that Boar predicts, because a vertical
     * drift can help assist with flight cheats.
     */
    private void driftTowardsClient(final MovingBody body) {
        final float maxDrift = Boar.getConfig().positionDriftAmount();
        if (maxDrift <= 0 || !this.canDriftTowardsClient(body)) {
            return;
        }

        final Vec3 diff = player.claim.position().subtract(body.position());
        final float nativeY = body.nativeOriginY();
        body.setPosition(body.position().add(
                MathUtil.clamp(diff.x, -maxDrift, maxDrift),
                0,
                MathUtil.clamp(diff.z, -maxDrift, maxDrift)
        ), false);
        body.setNativeOriginY(nativeY);

        if (diff.lengthSquared() > 1e-8) {
            Boar.debug(player.getSession().name() + ": [movement-debug] drifted server position tick=" + player.tick + " newPos=" + body.position() + " remaining=" + body.position().subtract(player.claim.position()), Boar.DebugMessage.INFO);
        }
    }

    private boolean canDriftTowardsClient(final MovingBody body) {
        if (player.bestPossibility.getType() == VectorType.VELOCITY) {
            Boar.debug(player.getSession().name() + ": [movement-debug] drift skipped reason=knockback tick=" + player.tick, Boar.DebugMessage.INFO);
            return false;
        }

        // For an input that describes the vehicle, the position and the claim are the vehicle's, so both boxes are its size.
        final VehicleData vehicle = player.claim.vehicle() ? player.getVehicleData() : null;
        final EntityDimensions dimensions = vehicle != null && vehicle.boxDimensions() != null ? vehicle.boxDimensions() : player.dimensions;
        final Box ownBox = vehicle != null ? dimensions.getBoxAt(body.position()) : player.aabbShape.boundingBox;
        final Box serverBox = ownBox.contract(DRIFT_CONTACT_EPSILON, 0, DRIFT_CONTACT_EPSILON);
        final Box clientBox = dimensions.getBoxAt(player.claim.position()).contract(DRIFT_CONTACT_EPSILON, 0, DRIFT_CONTACT_EPSILON);
        final boolean serverFree = player.compensatedWorld.noCollision(serverBox);
        final boolean clientFree = player.compensatedWorld.noCollision(clientBox);
        if (serverFree != clientFree) {
            Boar.debug(player.getSession().name() + ": [movement-debug] drift skipped reason=block-contact-mismatch tick=" + player.tick
                    + " serverFree=" + serverFree + " clientFree=" + clientFree
                    + " serverPos=" + body.position() + " clientPos=" + player.claim.position(), Boar.DebugMessage.INFO);
            return false;
        }
        return true;
    }

    // Whether Boar checked this input's offset, so a claim past its prediction is flagged.
    public boolean checkedThisTick() {
        return this.checkedTick == player.tick;
    }

    public boolean shouldDoFail() {
        return this.canFlagMovement();
    }

    private boolean canFlagMovement() {
        final MovingBody body = player.judged();
        return !player.insideUnloadedChunk
                && this.canFlagOutsideChunks()
                && player.compensatedWorld.isChunkLoadedAt(body.position().x, body.position().z)
                && player.compensatedWorld.isChunkLoadedAt(player.claim.position().x, player.claim.position().z);
    }

    private boolean canFlagOutsideChunks() {
        return !player.getTeleportUtil().isTeleporting()
                && !player.getTeleportUtil().hasPendingCorrection()
                && !player.getTeleportUtil().isCorrectionCooldown()
                && !player.isMovementExempted()
                && !player.inLoadingScreen
                && player.sinceLoadingScreen > 5;
    }
}
