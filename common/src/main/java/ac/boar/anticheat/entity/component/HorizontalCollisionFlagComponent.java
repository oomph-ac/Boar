package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// An entity whose last move was cut short on x or z (entt::type_info<HorizontalCollisionFlagComponent> 104c07150).
public final class HorizontalCollisionFlagComponent {
    public static final TypeInfo<HorizontalCollisionFlagComponent> TYPE = TypeInfo.of(HorizontalCollisionFlagComponent.class);

    public boolean x, z;
}
