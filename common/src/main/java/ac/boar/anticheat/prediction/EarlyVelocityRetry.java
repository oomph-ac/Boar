package ac.boar.anticheat.prediction;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.ack.types.VelocityAck;
import ac.boar.anticheat.check.impl.prediction.Prediction;
import ac.boar.anticheat.player.BoarPlayer;

// Retry for a knock-back that the client moved with before it answered the batch the knock-back came in.
// Boar applies a batch when the client answers the latency packet at its end. The client handles received packets in rounds that end after 1 ms, and can run a tick between two rounds (NetworkSystem::runEvents 1052238c0).
public final class EarlyVelocityRetry {
    private EarlyVelocityRetry() {
    }

    // Runs the tick again with the velocity of the oldest batch without an answer, when the first run does not fit the claim. The second run is kept only if it does.
    public static void attempt(final BoarPlayer player, final MovementSnapshotComponent start, final Runnable rerun) {
        final VelocityAck early = player.getLatencyUtil().unansweredVelocity();
        if (early == null || CollisionRetry.fits(player)) {
            return;
        }
        final Prediction prediction = (Prediction) player.getCheckHolder().get(Prediction.class);
        if (prediction == null || !prediction.shouldDoFail()) {
            return;
        }

        final TickRerun<MovementSnapshotComponent> retry = TickRerun.of(player, start);
        retry.restart();
        early.apply(player);
        rerun.run();
        final boolean keep = CollisionRetry.fits(player);
        final String line = "early velocity retry: vel=" + early.motion() + " pos=" + player.stateVector.position + " kept=" + keep;
        player.getMovementTrace().log(line);
        Boar.debug(player.getSession().name() + ": [movement-debug] " + line, Boar.DebugMessage.INFO);
        if (keep) {
            player.getLatencyUtil().dropUnansweredVelocities();
        } else {
            retry.drop();
        }
    }
}
