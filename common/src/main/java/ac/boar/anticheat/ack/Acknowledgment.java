package ac.boar.anticheat.ack;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.player.BoarPlayer;

/**
 * An acknowledgment payload — typed data describing what should happen when the client confirms a server-side change.
 */
public interface Acknowledgment {
    default void apply(BoarPlayer player) {
        Boar.getInstance().getAcknowledgmentRegistry().dispatch(player, this);
    }
}
