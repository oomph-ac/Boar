package ac.boar.anticheat.fault;

import ac.boar.anticheat.util.OnceLogger;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class BoarFaultRegistry {
    private final List<FaultListener> listeners = new CopyOnWriteArrayList<>();
    private final OnceLogger thrown = new OnceLogger();

    public void register(FaultListener listener) {
        this.listeners.add(listener);
    }

    public void unregister(FaultListener listener) {
        this.listeners.remove(listener);
    }

    public void clear() {
        this.listeners.clear();
    }

    public void dispatch(Fault fault) {
        for (final FaultListener listener : this.listeners) {
            try {
                listener.onFault(fault);
            } catch (Throwable t) {
                this.logListener(listener, fault.playerName(), t);
            }
        }
    }

    // Has each listener write the counts of the faults that got no line yet.
    public void flush(boolean all) {
        for (final FaultListener listener : this.listeners) {
            try {
                listener.flush(all);
            } catch (Throwable t) {
                this.logListener(listener, null, t);
            }
        }
    }

    // Only logged, since a fault for it would come back to the listener that threw, and only once for each error of a listener class, since it may throw at every fault.
    private void logListener(FaultListener listener, String player, Throwable t) {
        this.thrown.error(listener.getClass().getName(), "fault listener " + listener.getClass().getName() + " threw" + (player == null ? "" : " for " + player), t);
    }
}
