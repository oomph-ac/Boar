package ac.boar.anticheat.ack.types;

import ac.boar.anticheat.ack.Acknowledgment;
import ac.boar.anticheat.packets.server.ServerDataPackets;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.GameType;

// The player's own game type, or with worldDefault the world's
public record GameTypeAck(GameType gameType, boolean worldDefault) implements Acknowledgment {
    public GameTypeAck(GameType gameType) {
        this(gameType, false);
    }

    @Override
    public void apply(BoarPlayer player) {
        ServerDataPackets.applyGameType(player, this);
    }
}
