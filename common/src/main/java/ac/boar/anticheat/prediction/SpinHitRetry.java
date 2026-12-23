package ac.boar.anticheat.prediction;

import ac.boar.anticheat.player.BoarPlayer;

// Retry for the end of a riptide spin. Boar's entities can be a little away from where the client has them, so the client can hit fewer than Boar sees in reach.
public final class SpinHitRetry {
    // More hits than this leave no velocity.
    private static final int MOST_HITS = 7;

    private SpinHitRetry() {
    }

    // Runs the tick again with one hit less each time, until a run fits the claim. No run is kept if none does.
    public static void attempt(final BoarPlayer player, final MovementSnapshotComponent start, final Runnable rerun) {
        final int all = player.spinHits;
        if (all <= 0 || CollisionRetry.fits(player)) {
            return;
        }

        final TickRerun<MovementSnapshotComponent> retry = TickRerun.of(player, start);
        for (int hits = Math.min(all - 1, MOST_HITS); hits >= 0; hits--) {
            retry.restart();
            player.spinHits = hits;
            rerun.run();
            if (CollisionRetry.fits(player)) {
                player.getMovementTrace().log("spin hit retry: hits=" + hits + " of " + all + " pos=" + player.stateVector.position + ", kept");
                return;
            }
        }
        retry.drop();
        player.spinHits = all;
        player.getMovementTrace().log("spin hit retry: no number of hits up to " + all + " fits");
    }
}
