package ac.boar.anticheat.entity;

import java.util.HashSet;
import java.util.Set;

// A component class and the index it gets one time, as entt::type_info gives one in the client (entt::type_info<OnGroundFlagComponent> 1029d8954).
public final class TypeInfo<T> {
    // An entity keeps the indexes of its components in the bits of a long.
    public static final int MAX_COUNT = Long.SIZE;

    private static final Set<Class<?>> REGISTERED = new HashSet<>();
    private static int count;

    private final Class<T> type;
    private final int index;
    // The one instance of a component with no fields, which each entity with that component shares. Null for a component with fields.
    final T singleEmptyInstance;

    private TypeInfo(final Class<T> type, final int index, final T singleEmptyInstance) {
        this.type = type;
        this.index = index;
        this.singleEmptyInstance = singleEmptyInstance;
    }

    public static <T> TypeInfo<T> of(final Class<T> type) {
        return register(type, null);
    }

    @SuppressWarnings("unchecked")
    public static <T> TypeInfo<T> flag(final T singleEmptyInstance) {
        return register((Class<T>) singleEmptyInstance.getClass(), singleEmptyInstance);
    }

    private static synchronized <T> TypeInfo<T> register(final Class<T> type, final T singleEmptyInstance) {
        if (count == MAX_COUNT) {
            throw new IllegalStateException("No type index is left for " + type.getName() + ": an entity holds at most " + MAX_COUNT + " component classes");
        }
        if (!REGISTERED.add(type)) {
            throw new IllegalStateException(type.getName() + " has a type index already");
        }
        return new TypeInfo<>(type, count++, singleEmptyInstance);
    }

    public int index() {
        return this.index;
    }

    public long bit() {
        return 1L << this.index;
    }

    public boolean isFlag() {
        return this.singleEmptyInstance != null;
    }

    @Override
    public String toString() {
        return this.type.getSimpleName();
    }
}
