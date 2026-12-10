package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.player.BoarPlayer;

// The client got a packet of the server with the player's flags. Boar does not apply flags sent while the player rides, so it takes them as not "using".
public record ServerFlagsAck(boolean riding) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        this.answered(player);
    }

    @Override
    public void discard(BoarPlayer player) {
        this.answered(player);
    }

    private void answered(BoarPlayer player) {
        player.getItemInUse().onServerFlagsAnswered();
        if (this.riding) {
            player.getItemInUse().onServerFlagsApplied(false);
        }
    }
}
