package ac.boar.protocol;

import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// One packet on its way through Boar.
public final class BoarPacketContext {
    public enum Sender {
        CLIENT,
        SERVER,
        BOAR
    }

    private final BoarPlayer player;
    private final BedrockPacket packet;
    private final Sender sender;
    // Read once, so that holding back the acknowledgments and dropping the packet for a throw agree when another thread switches it.
    final boolean mitigationsOff;
    private final List<Runnable> postTasks = new ArrayList<>();
    private boolean cancelled;
    private boolean modified;
    private boolean undroppable;
    boolean consumed;
    // Set when the packet was dropped because a step threw.
    boolean dropped;
    String faultDetail;
    // Set when the route has run. A cancel after that would leave Boar's model of the client wrong.
    boolean finished;
    // The name of the step that runs now.
    String step;
    // Set while the steps of the packet's route run, and not while its hooks run.
    boolean inRoute;
    private String cancelStep;
    private String cancelReason;
    private boolean cancelledByStep;

    public BoarPacketContext(BoarPlayer player, BedrockPacket packet, Sender sender) {
        this.player = player;
        this.packet = packet;
        this.sender = Objects.requireNonNull(sender, "sender");
        this.mitigationsOff = player.disableMitigations();
    }

    public BoarPlayer player() {
        return this.player;
    }

    public BedrockPacket packet() {
        return this.packet;
    }

    public Sender sender() {
        return this.sender;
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
        final boolean wasCancelled = this.cancelled;
        this.cancel(this.step, reason);
        if (!wasCancelled) {
            this.consumed = true;
        }
    }

    void drop(String step) {
        this.cancel(step, "the step threw");
        this.dropped = true;
    }

    public boolean mitigationsOff() {
        return this.mitigationsOff;
    }

    // More about this packet for the fault of a step that throws.
    public void setFaultDetail(String detail) {
        this.faultDetail = detail;
    }

    // For a platform that passes this packet on whatever Boar decides, so that a step that throws does not cancel it.
    public void setUndroppable() {
        this.undroppable = true;
    }

    boolean undroppable() {
        return this.undroppable;
    }

    void cancel(String step, String reason) {
        if (this.cancelled) {
            return;
        }
        if (this.finished) {
            throw new IllegalStateException("Boar's work on this " + this.packet.getClass().getSimpleName() + " is done, so it can no longer be cancelled");
        }
        this.cancelled = true;
        this.cancelStep = step;
        this.cancelReason = reason;
        this.cancelledByStep = this.inRoute;
    }

    // Whether the packet may have changed, so that a platform which keeps the packet's bytes must encode it again.
    public boolean modified() {
        return this.modified;
    }

    public void setModified() {
        this.modified = true;
    }

    // The step or the hook that cancelled the packet. Null when it is not cancelled, and when it was cancelled before it went into the pipeline.
    public String cancelStep() {
        return this.cancelStep;
    }

    public String cancelReason() {
        return this.cancelReason;
    }

    // Whether a step of the route cancelled the packet, and not a hook or the platform.
    public boolean cancelledByStep() {
        return this.cancelledByStep;
    }

    // The work to run once the packet is let through.
    public List<Runnable> postTasks() {
        return this.postTasks;
    }

    // A task that throws is reported as a fault, and the tasks after it still run.
    public void runPostTasks() {
        final boolean fromClient = this.sender == Sender.CLIENT;
        for (final Runnable task : this.postTasks) {
            try {
                task.run();
            } catch (Throwable e) {
                this.player.fault("task after " + this.packet.getClass().getSimpleName() + BoarPipeline.direction(fromClient), null, e, Fault.Action.NONE, !fromClient);
            }
        }
    }
}
