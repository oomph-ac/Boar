package ac.boar.anticheat.prediction;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.player.BoarPlayer;

/**
 * Retry for the input whose flight the client itself changed: Boar does not know where in its tick the client puts a flight toggle or the stop of a flight that landed,
 * so a flight that starts or stops may still be the last tick's flight on the client for this tick.
 * We run the tick again with the last input's flight, and keep the run only if it ends at the claimed position and velocity. The flight after the tick stays Boar's,
 * so the next input can not take the old flight again.
 */
public final class FlightRetry {
    private FlightRetry() {
    }

    public static void attempt(final BoarPlayer player, final MovementSnapshotComponent start, final Runnable rerun) {
        if (!player.abilities.flightChanged()) {
            return;
        }
        final float acceptance = player.getPosAcceptanceLimit();
        if (CollisionRetry.offset(player) < acceptance && player.stateVector.velocity.distanceTo(player.claim.delta()) < acceptance) {
            return;
        }

        final boolean flying = player.abilities.previousTravelFlying();
        final TickRerun<MovementSnapshotComponent> retry = TickRerun.of(player, start);
        retry.restart();
        player.abilities.retryFlying(flying);
        final boolean keep;
        try {
            rerun.run();
            keep = CollisionRetry.offset(player) < acceptance && player.stateVector.velocity.distanceTo(player.claim.delta()) < acceptance;
        } finally {
            player.abilities.retryFlying(null);
        }
        final String line = "flight retry: flying=" + flying + " kept=" + keep;
        player.getMovementTrace().log(line);
        Boar.debug(player.getSession().name() + ": [movement-debug] " + line, Boar.DebugMessage.INFO);
        if (!keep) {
            retry.drop();
        }
    }
}
