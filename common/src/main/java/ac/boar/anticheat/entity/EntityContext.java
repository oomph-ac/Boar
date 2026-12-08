package ac.boar.anticheat.entity;

import java.util.Objects;

// One entity of an EntityRegistry, as in the client (EntityContext::tryGetComponent<SensingComponent> 10180fe88).
// The client keeps the components in the registry and finds their storage by the hash of the type. Boar keeps them in the entity, in an array by type index, since a player has only a few entities.
public final class EntityContext {
    private final EntityRegistry registry;
    private Object[] components = new Object[TypeInfo.MAX_COUNT];
    // Bit i is set when the entity has the component with type index i.
    private long mask;

    EntityContext(final EntityRegistry registry) {
        this.registry = registry;
    }

    public EntityRegistry getRegistry() {
        return this.registry;
    }

    @SuppressWarnings("unchecked")
    public <T> T tryGetComponent(final TypeInfo<T> type) {
        return (T) this.components()[type.index()];
    }

    public <T> T getComponent(final TypeInfo<T> type) {
        final T component = this.tryGetComponent(type);
        if (component == null) {
            throw new IllegalStateException("The entity has no " + type);
        }
        return component;
    }

    public boolean hasComponent(final TypeInfo<?> type) {
        this.components();
        return (this.mask & type.bit()) != 0;
    }

    public <T> T addComponent(final TypeInfo<T> type, final T component) {
        if (type.isFlag()) {
            throw new IllegalArgumentException(type + " has no fields: use addOrRemoveComponent");
        }
        if (this.hasComponent(type)) {
            throw new IllegalStateException("The entity has a " + type + " already");
        }
        this.set(type, Objects.requireNonNull(component));
        return component;
    }

    public void removeComponent(final TypeInfo<?> type) {
        this.components()[type.index()] = null;
        this.mask &= ~type.bit();
    }

    // As ActorEntityAccess::addOrRemoveComponent<OnGroundFlagComponent> (1029d8464) sets a flag component in the client.
    public void addOrRemoveComponent(final TypeInfo<?> flag, final boolean add) {
        if (!flag.isFlag()) {
            throw new IllegalArgumentException(flag + " has fields: use addComponent or removeComponent");
        }
        if (add) {
            this.set(flag, flag.singleEmptyInstance);
        } else {
            this.removeComponent(flag);
        }
    }

    public long mask() {
        this.components();
        return this.mask;
    }

    void destroy() {
        this.components = null;
        this.mask = 0;
    }

    private void set(final TypeInfo<?> type, final Object component) {
        this.components()[type.index()] = component;
        this.mask |= type.bit();
    }

    private Object[] components() {
        final Object[] components = this.components;
        if (components == null) {
            throw new IllegalStateException("The entity was destroyed");
        }
        return components;
    }
}
