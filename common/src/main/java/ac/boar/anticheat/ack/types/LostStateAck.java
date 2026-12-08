package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;

// The answer to a packet about the player that went on after one of Boar's steps on it threw.
public record LostStateAck() implements Acknowledgment {
    // An exempt input lets the client put the player anywhere, so a run of throws gives one every 5 seconds at most.
    private static final long EXEMPTION_INTERVAL_MS = 5000;

    @Override
    public void apply(BoarPlayer player) {
        final long now = System.currentTimeMillis();
        if (now - player.lostStateExemptionMs < EXEMPTION_INTERVAL_MS) {
            return;
        }
        player.lostStateExemptionMs = now;
        player.lostStateInput = true;
    }
}
