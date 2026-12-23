package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;

// The client got a packet of the server that holds the player's item use flag.
public record ServerFlagsAck() implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        player.getItemInUse().onServerFlagsAnswered();
    }

    @Override
    public void discard(BoarPlayer player) {
        player.getItemInUse().onServerFlagsAnswered();
    }
}
