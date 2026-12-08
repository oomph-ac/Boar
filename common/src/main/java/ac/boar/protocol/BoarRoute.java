package ac.boar.protocol;

import ac.boar.anticheat.fault.Fault;
import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.util.Arrays;

// The named steps that Boar runs, in this order, for one packet type in one direction.
public final class BoarRoute<P extends BedrockPacket> {
    private final boolean fromClient;
    @SuppressWarnings("unchecked")
    private Step<P>[] steps = new Step[0];
    private boolean modifies;
    // What a step that throws does to the packet, with mitigations on.
    private Fault.Action onThrow = Fault.Action.DROPPED;

    BoarRoute(boolean fromClient) {
        this.fromClient = fromClient;
    }

    // Says that steps of this route write to the packet, so that each packet of the route counts as modified.
    public BoarRoute<P> modifies() {
        this.modifies = true;
        return this;
    }

    // Says that the client cannot go on without packets of this route, so a step that throws lets the packet go on.
    public BoarRoute<P> mustPass() {
        this.onThrow = Fault.Action.STATE_LOST;
        return this;
    }

    // Says that this route keeps no state of Boar's, so dropping a packet for a step that throws would protect nothing.
    BoarRoute<P> keepsNoState() {
        this.onThrow = Fault.Action.NONE;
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

    // A step that throws is reported as a fault. With mitigations on it cancels the packet, unless its route keeps no state or must pass or the platform cannot drop it.
    // With them off, or for such a packet, the packet goes on, and Boar's model may then miss that step's change.
    void run(BoarPacketContext context) {
        final BoarPlayer player = context.player();
        @SuppressWarnings("unchecked") final P packet = (P) context.packet();
        if (this.modifies) {
            context.setModified();
        }
        context.inRoute = true;
        for (final Step<P> step : this.steps) {
            if (context.cancelled() && !step.always()) {
                continue;
            }
            context.step = step.name();
            try {
                step.work().run(player, context, packet);
            } catch (Throwable t) {
                Fault.Action action = context.mitigationsOff ? Fault.Action.NONE : this.onThrow;
                if (action == Fault.Action.DROPPED && context.undroppable()) {
                    action = Fault.Action.STATE_LOST;
                }
                if (action == Fault.Action.DROPPED) {
                    context.drop(step.name());
                }
                player.fault("step " + step.name() + " on " + packet.getClass().getSimpleName() + BoarPipeline.direction(this.fromClient), context.faultDetail, t, action, !this.fromClient);
            }
        }
        context.step = null;
        context.inRoute = false;
        context.finished = true;
    }

    @FunctionalInterface
    public interface Work<P extends BedrockPacket> {
        void run(BoarPlayer player, BoarPacketContext context, P packet);
    }

    private record Step<P extends BedrockPacket>(String name, boolean always, Work<P> work) {
    }
}
