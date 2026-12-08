package ac.boar.anticheat.prediction;

import ac.boar.anticheat.player.BoarPlayer;

import java.util.function.Consumer;

// A retry of the tick from a start state, whose result is kept or dropped.
// The tick runs on the player itself, so drop puts back the state from before the retry.
public final class TickRerun<S> {
    private final S start, before;
    private final Consumer<S> unpack;

    public TickRerun(final S start, final S before, final Consumer<S> unpack) {
        this.start = start;
        this.before = before;
        this.unpack = unpack;
    }

    public static TickRerun<MovementSnapshotComponent> of(final BoarPlayer player, final MovementSnapshotComponent start) {
        return new TickRerun<>(start, MovementSnapshotComponent.extract(player), snapshot -> snapshot.unpack(player));
    }

    public S start() {
        return this.start;
    }

    // Puts the start state back, for the tick to run again from it. Each call starts from the same values.
    public void restart() {
        this.unpack.accept(this.start);
    }

    public void drop() {
        this.unpack.accept(this.before);
    }
}
