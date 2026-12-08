package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity on the ground (entt::type_info<OnGroundFlagComponent> 1029d8954)
public final class OnGroundFlagComponent {
    public static final TypeInfo<OnGroundFlagComponent> TYPE = TypeInfo.flag(new OnGroundFlagComponent());

    private OnGroundFlagComponent() {
    }
}
