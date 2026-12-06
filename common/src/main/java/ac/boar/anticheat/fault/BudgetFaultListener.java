package ac.boar.anticheat.fault;

import ac.boar.anticheat.Boar;
import ac.boar.anticheat.config.Config;
import ac.boar.anticheat.player.BoarPlayer;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Removes a player whose faults come too fast, as set in the config, and alerts the staff once of a kind of fault that many players get, which counts for none of them.
 */
public final class BudgetFaultListener implements FaultListener {
    private final LongSupplier clock;
    // Weak, so that a player who left is forgotten.
    private final Map<BoarPlayer, Budgets> players = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<String, Kind> kinds = new ConcurrentHashMap<>();

    public BudgetFaultListener() {
        this(System::nanoTime);
    }

    // clock gives the time in nanoseconds.
    public BudgetFaultListener(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public void onFault(Fault fault) {
        final BoarPlayer player = fault.player();
        if (player == null) {
            return;
        }
        final Config config = Boar.getConfig();
        final long now = this.clock.getAsLong();
        // A player with mitigations off still counts toward a shared fault, but is never removed.
        if (this.shared(fault, player, config, now) || player.disableMitigations() || config.faultRemovalCount() <= 0 || config.faultRemovalWindow() <= 0) {
            return;
        }

        final Budgets budgets = this.players.computeIfAbsent(player, key -> new Budgets());
        final int weight = fault.action() == Fault.Action.STATE_LOST ? config.stateLostFaultWeight() : 1;
        final long window = TimeUnit.MILLISECONDS.toNanos(config.faultRemovalWindow());
        final boolean remove;
        synchronized (budgets) {
            remove = fault.serverPacket()
                    ? budgets.server.add(now, weight, config.faultRemovalCount(), window, TimeUnit.MILLISECONDS.toNanos(config.serverFaultRemovalDuration()))
                    : budgets.player.add(now, weight, config.faultRemovalCount(), window, 0);
        }
        if (remove) {
            player.removeForFaults(fault.kind());
        }
    }

    public void forget(BoarPlayer player) {
        this.players.remove(player);
    }

    // Whether this kind of fault came for enough different players within the window. The first fault that makes it so alerts the staff.
    private boolean shared(Fault fault, BoarPlayer player, Config config, long now) {
        final long window = TimeUnit.MILLISECONDS.toNanos(config.sharedFaultWindow());
        final Kind kind = this.kinds.computeIfAbsent(fault.kind(), key -> new Kind(now));
        synchronized (kind) {
            kind.players.put(player.getSession().uuid(), now);
            // The players who got the kind longer ago than the window go at most once a second, and always before a count that would make the kind shared.
            if (now - kind.pruned >= TimeUnit.SECONDS.toNanos(1) || !kind.shared && kind.players.size() >= config.sharedFaultPlayers()) {
                kind.players.values().removeIf(seen -> now - seen >= window);
                kind.pruned = now;
            }
            if (kind.players.size() < config.sharedFaultPlayers()) {
                kind.shared = false;
                return false;
            }
            if (kind.shared) {
                return true;
            }
            kind.shared = true;
        }
        Boar.getInstance().getFaultRegistry().dispatch(Fault.of(null, fault.kind() + ", for " + config.sharedFaultPlayers() + " players", null, null, fault.action(), fault.serverPacket()));
        return true;
    }

    private record Budgets(Window player, Window server) {
        Budgets() {
            this(new Window(), new Window());
        }
    }

    // The faults of one budget within the window, and since when they have been at the limit.
    private static final class Window {
        private final ArrayDeque<Entry> faults = new ArrayDeque<>();
        private int weight;
        private boolean reached;
        private long reachedSince;

        // Whether the faults have kept the rate of the limit for this long.
        boolean add(long now, int weight, int limit, long window, long duration) {
            this.faults.addLast(new Entry(now, weight));
            this.weight += weight;
            while (!this.faults.isEmpty() && now - this.faults.getFirst().time() >= window) {
                this.weight -= this.faults.removeFirst().weight();
            }
            if (this.weight < limit) {
                this.reached = false;
                return false;
            }
            if (!this.reached) {
                this.reached = true;
                this.reachedSince = this.faults.isEmpty() ? now : this.faults.getFirst().time();
            }
            return now - this.reachedSince >= duration;
        }
    }

    private record Entry(long time, int weight) {
    }

    // The players who got one kind of fault, with when they last got it.
    private static final class Kind {
        private final Map<UUID, Long> players = new HashMap<>();
        private long pruned;
        private boolean shared;

        private Kind(long now) {
            this.pruned = now;
        }
    }
}
