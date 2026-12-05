package ac.boar.protocol;

import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.Arrays;

// The named steps that Boar runs, in this order, for one packet type in one direction.
public final class BoarRoute<P extends BedrockPacket> {
    private final String direction;
    @SuppressWarnings("unchecked")
    private Step<P>[] steps = new Step[0];
    private boolean modifies;

    BoarRoute(String direction) {
        this.direction = direction;
    }

    // Says that steps of this route write to the packet, so that each packet of the route counts as modified.
    public BoarRoute<P> modifies() {
        this.modifies = true;
        return this;
    }

    // A step that the pipeline skips once the packet is cancelled.
    public BoarRoute<P> step(String name, Work<P> work) {
        return this.add(new Step<>(name, false, work));
    }

    // A step that runs also for a cancelled packet.
    public BoarRoute<P> always(String name, Work<P> work) {
        return this.add(new Step<>(name, true, work));
    }

    private BoarRoute<P> add(Step<P> step) {
        this.steps = Arrays.copyOf(this.steps, this.steps.length + 1);
        this.steps[this.steps.length - 1] = step;
        return this;
    }

    // A step that throws is reported as a fault, and the steps after it still run.
    void run(BoarPacketContext context) {
        final BoarPlayer player = context.player();
        @SuppressWarnings("unchecked") final P packet = (P) context.packet();
        if (this.modifies) {
            context.setModified();
        }
        for (final Step<P> step : this.steps) {
            if (context.cancelled() && !step.always()) {
                continue;
            }
            context.step = step.name();
            try {
                step.work().run(player, context, packet);
            } catch (Throwable t) {
                player.fault("step " + step.name() + " on " + packet.getClass().getSimpleName() + " " + this.direction, t);
            }
        }
        context.step = null;
        context.finished = true;
    }

    @FunctionalInterface
    public interface Work<P extends BedrockPacket> {
        void run(BoarPlayer player, BoarPacketContext context, P packet);
    }

    private record Step<P extends BedrockPacket>(String name, boolean always, Work<P> work) {
    }
}
