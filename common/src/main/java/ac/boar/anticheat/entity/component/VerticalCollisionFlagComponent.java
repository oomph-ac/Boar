package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity whose last move hit a floor or a ceiling (entt::type_info<VerticalCollisionFlagComponent> 104c093fc)
public final class VerticalCollisionFlagComponent {
    public static final TypeInfo<VerticalCollisionFlagComponent> TYPE = TypeInfo.flag(new VerticalCollisionFlagComponent());

    private VerticalCollisionFlagComponent() {
    }
}
