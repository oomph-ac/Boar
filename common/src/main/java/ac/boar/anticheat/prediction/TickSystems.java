package ac.boar.anticheat.prediction;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

// Tick steps in the order they run, each named after the client system it copies or marked as Boar's own, as the client's EntitySystems runs its systems in the order of registerTickingSystem (10514df70).
// T is what one tick works on.
public final class TickSystems<T> {
    public enum Category {
        // The steps that CollisionRetry and BoatTopRetry run again. The retries keep the input of the first run, so this is not the client's UsedInClientMovementCorrections
        // (IEntitySystems::registerTickingSystem<GameSystemCategory, UsedInServerPlayerMovement, UsedInClientMovementCorrections, EditorSystemCategory> 10163fe44),
        // which its correction reruns (RewindSimulation::handleAdvanceAndRewind 105bd5da8) and which has the input systems too.
        RERUN_BY_RETRY
    }

    @FunctionalInterface
    public interface Step<T> {
        // Returns false when the tick ends after this step.
        boolean tick(T tick);
    }

    private record Registration<T>(String name, EnumSet<Category> categories, Step<T> step) {
    }

    private final List<Registration<T>> systems = new ArrayList<>();

    public TickSystems<T> register(final String name, final Step<T> step, final Category... categories) {
        final EnumSet<Category> set = EnumSet.noneOf(Category.class);
        set.addAll(List.of(categories));
        this.systems.add(new Registration<>(name, set, step));
        return this;
    }

    public void tick(final T tick) {
        for (final Registration<T> system : this.systems) {
            if (!system.step.tick(tick)) {
                return;
            }
        }
    }

    // Runs only the systems of this category, in their order.
    public void tick(final T tick, final Category category) {
        for (final Registration<T> system : this.systems) {
            if (system.categories.contains(category) && !system.step.tick(tick)) {
                return;
            }
        }
    }

    public List<String> names() {
        return this.systems.stream().map(Registration::name).toList();
    }

    public List<String> names(final Category category) {
        return this.systems.stream().filter(system -> system.categories.contains(category)).map(Registration::name).toList();
    }
}
