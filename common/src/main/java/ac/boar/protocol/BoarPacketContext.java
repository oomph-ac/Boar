package ac.boar.protocol;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.api.CloudburstPacketEvent;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.List;

// One packet on its way through Boar.
public final class BoarPacketContext {
    final CloudburstPacketEvent event;

    public BoarPacketContext(BoarPlayer player, BedrockPacket packet) {
        this.event = new CloudburstPacketEvent(player, packet);
    }

    public BoarPlayer player() {
        return this.event.getPlayer();
    }

    public BedrockPacket packet() {
        return this.event.getPacket();
    }

    public boolean cancelled() {
        return this.event.isCancelled();
    }

    // The work to run once the packet is let through.
    public List<Runnable> postTasks() {
        return this.event.getPostTasks();
    }
}
