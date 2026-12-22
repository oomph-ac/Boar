package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.EntityContext;
import ac.boar.anticheat.entity.TypeInfo;

// An entity whose last move was cut short on x or z (entt::type_info<HorizontalCollisionFlagComponent> 104c07150).
public final class HorizontalCollisionFlagComponent implements CopyableComponent<HorizontalCollisionFlagComponent> {
    public static final TypeInfo<HorizontalCollisionFlagComponent> TYPE = TypeInfo.of(HorizontalCollisionFlagComponent.class);

    public boolean x, z;

    // Sets x and z, and removes the component when neither holds, as FinalizeMoveSystemImpl::tickFinalizeMoveSystem (1051a3204) does.
    // component: the one instance this entity uses.
    public static void set(final EntityContext entity, final HorizontalCollisionFlagComponent component, final boolean x, final boolean z) {
        if (!x && !z) {
            entity.removeComponent(TYPE);
            return;
        }
        if (!entity.hasComponent(TYPE)) {
            entity.addComponent(TYPE, component);
        }
        component.x = x;
        component.z = z;
    }

    @Override
    public HorizontalCollisionFlagComponent copy() {
        final HorizontalCollisionFlagComponent copy = new HorizontalCollisionFlagComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final HorizontalCollisionFlagComponent source) {
        this.x = source.x;
        this.z = source.z;
    }
}
