package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;

// An entity whose last move was cut short on x or z (entt::type_info<HorizontalCollisionFlagComponent> 104c07150).
public final class HorizontalCollisionFlagComponent implements CopyableComponent<HorizontalCollisionFlagComponent> {
    public static final TypeInfo<HorizontalCollisionFlagComponent> TYPE = TypeInfo.of(HorizontalCollisionFlagComponent.class);

    public boolean x, z;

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
