package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;

public record RainAck(float level) implements Acknowledgment {
    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applyRain(player, this);
    }
}
