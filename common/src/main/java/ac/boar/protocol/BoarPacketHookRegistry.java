package ac.boar.protocol;

import java.util.Arrays;

public final class BoarPacketHookRegistry {
    // Replaced whole at each change, so that the pipeline reads it without a lock.
    private volatile Hook[] hooks = new Hook[0];

    public synchronized void register(BoarPacketHook hook) {
        final Hook[] hooks = Arrays.copyOf(this.hooks, this.hooks.length + 1);
        hooks[hooks.length - 1] = new Hook(hook, "hook " + name(hook));
        this.hooks = hooks;
    }

    public synchronized void unregister(BoarPacketHook hook) {
        this.hooks = Arrays.stream(this.hooks).filter(registered -> registered.hook() != hook).toArray(Hook[]::new);
    }

    boolean isEmpty() {
        return this.hooks.length == 0;
    }

    // A hook that throws is reported as a fault, and the hooks after it still run.
    void run(BoarPacketContext context, boolean before, boolean fromClient) {
        for (final Hook hook : this.hooks) {
            context.step = hook.step();
            try {
                if (!hook.hook().readsOnly()) {
                    context.setModified();
                }
                if (before) {
                    hook.hook().before(context, fromClient);
                } else {
                    hook.hook().after(context, fromClient);
                }
            } catch (Throwable t) {
                context.player().fault(hook.step() + (before ? " before " : " after ") + context.packet().getClass().getSimpleName() + BoarPipeline.direction(fromClient), t);
            }
        }
        context.step = null;
    }

    // An anonymous class has no simple name.
    private static String name(BoarPacketHook hook) {
        final String name = hook.getClass().getSimpleName();
        return name.isEmpty() ? hook.getClass().getName() : name;
    }

    private record Hook(BoarPacketHook hook, String step) {
    }
}
