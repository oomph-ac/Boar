package ac.boar.anticheat.ack;

import ac.boar.anticheat.player.BoarPlayer;

/**
 * An acknowledgment payload — typed data describing what should happen when the client confirms a server-side change.
 */
public interface Acknowledgment {
    void apply(BoarPlayer player);

    // Undoes what the step that queued this wrote at once, for a packet Boar dropped, which the client never gets.
    default void discard(BoarPlayer player) {
    }
}
