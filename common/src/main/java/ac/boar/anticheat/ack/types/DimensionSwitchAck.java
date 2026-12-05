package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.input.AuthInputPackets;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.Dimension;

public record DimensionSwitchAck(Dimension dimension, Integer loadingScreenId) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        AuthInputPackets.applyDimensionSwitch(player, this);
    }
}
