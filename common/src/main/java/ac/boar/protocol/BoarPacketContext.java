package ac.boar.protocol;

import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.protocol.api.CloudburstPacketEvent;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.List;

// One packet on its way through Boar.
public final class BoarPacketContext {
    final CloudburstPacketEvent event;
    boolean cancelled;
    boolean consumed;
    // The name of the step that runs now.
    String step;
    private String cancelStep;
    private String cancelReason;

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
        return this.cancelled;
    }

    // Drops the packet. No call can take a cancel back.
    public void cancel(String reason) {
        this.cancel(this.step, reason);
    }

    // Drops a packet that was meant for Boar and not for the server, as cancel does, but writes no line to the debug log.
    public void consume(String reason) {
        if (!this.cancelled) {
            this.consumed = true;
        }
        this.cancel(this.step, reason);
    }

    void cancel(String step, String reason) {
        if (this.cancelled) {
            return;
        }
        this.cancelled = true;
        this.cancelStep = step;
        this.cancelReason = reason;
    }

    // The step that cancelled the packet. Null when it is not cancelled, and for a packet type with no route.
    public String cancelStep() {
        return this.cancelStep;
    }

    public String cancelReason() {
        return this.cancelReason;
    }

    // The event that the listeners and the checks share, with the cancel flag of this context. Setting the event's flag does not cancel the packet by itself.
    public CloudburstPacketEvent event() {
        this.event.setCancelled(this.cancelled);
        return this.event;
    }

    // The work to run once the packet is let through.
    public List<Runnable> postTasks() {
        return this.event.getPostTasks();
    }
}
