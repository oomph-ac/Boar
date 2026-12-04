package ac.boar.anticheat.fault;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Picks the faults a listener writes a line for: the first of each kind, then at most one a minute for that kind, which counts the faults since the last line.
 */
public final class FaultLimiter {
    private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);

    private final LongSupplier clock;
    private final Map<String, Kind> kinds = new ConcurrentHashMap<>();

    // clock gives the time in nanoseconds.
    public FaultLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * @param player what tells the fault's player from the others, or null when the fault has no player
     * @return null to write no line for this fault, else the faults of its kind since the kind's last line with this one, which is 0 for the first fault of a kind
     */
    public Held pass(String kind, Object player) {
        return this.kinds.computeIfAbsent(kind, key -> new Kind()).pass(player, this.clock.getAsLong());
    }

    /**
     * The faults that no line counted yet, for each kind that has some, so that a burst that ends is still counted.
     *
     * @param all false for only the kinds whose last line is a minute old or more
     */
    public Map<String, Held> held(boolean all) {
        final long now = this.clock.getAsLong();
        final Map<String, Held> held = new LinkedHashMap<>();
        this.kinds.forEach((kind, faults) -> {
            final Held line = faults.held(now, all);
            if (line != null) {
                held.put(kind, line);
            }
        });
        return held;
    }

    // Faults of one kind that got no line of their own, and how many different players they had.
    public record Held(int faults, int players) {
        // "3 more for 2 players", without the players when no fault had one.
        public String text() {
            return this.faults + " more" + (this.players == 0 ? "" : " for " + this.players + (this.players == 1 ? " player" : " players"));
        }
    }

    // The faults of one kind since its last line. Faults come on each player's own thread.
    private static final class Kind {
        private boolean begun;
        private long lastLine;
        private int faults;
        private final Set<Object> players = new HashSet<>();

        synchronized Held pass(Object player, long now) {
            if (!this.begun) {
                this.begun = true;
                this.lastLine = now;
                return new Held(0, 0);
            }
            this.faults++;
            if (player != null) {
                this.players.add(player);
            }
            if (now - this.lastLine < MINUTE) {
                return null;
            }
            return this.line(now);
        }

        synchronized Held held(long now, boolean all) {
            if (this.faults == 0 || (!all && now - this.lastLine < MINUTE)) {
                return null;
            }
            return this.line(now);
        }

        private Held line(long now) {
            final Held held = new Held(this.faults, this.players.size());
            this.lastLine = now;
            this.faults = 0;
            this.players.clear();
            return held;
        }
    }
}
