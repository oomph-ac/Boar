package ac.boar.anticheat.prediction;

import ac.boar.anticheat.ack.types.VelocityAck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.prediction.engine.data.Vector;
import ac.boar.anticheat.prediction.engine.data.VectorType;

// Retry for a knock-back that the client moved with before it answered the batch the knock-back came in.
// The client handles received packets in rounds that end after 1 ms, and can run a tick between two rounds (NetworkSystem::runEvents 1052238c0). Its answer is to the last packet of the batch.
public final class EarlyVelocityRetry {
    private EarlyVelocityRetry() {
    }

    // Runs the tick again with the velocity of the oldest batch without an answer, when the first run does not fit the claim. The second run is kept only if it does. Says whether it was.
    public static boolean attempt(final BoarPlayer player, final MovementSnapshotComponent start, final Runnable rerun) {
        final VelocityAck early = player.getLatencyUtil().unansweredVelocity();
        if (early == null || CollisionRetry.fits(player)) {
            return false;
        }
        final Prediction prediction = (Prediction) player.getCheckHolder().get(Prediction.class);
        if (prediction == null || !prediction.shouldDoFail()) {
            return false;
        }

        final TickRerun<MovementSnapshotComponent> retry = TickRerun.of(player, start);
        retry.restart();
        player.certainVelocity = new Vector(VectorType.VELOCITY, early.motion());
        rerun.run();
        final boolean keep = CollisionRetry.fits(player);
        player.getMovementTrace().log("early velocity retry: vel=" + early.motion() + " pos=" + player.stateVector.position + " kept=" + keep);
        if (keep) {
            player.getLatencyUtil().dropUnansweredVelocities();
        } else {
            retry.drop();
        }
        return keep;
    }
}
