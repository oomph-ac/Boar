package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity with PUSH_TOWARDS_CLOSEST_SPACE whose move in this tick found its box in a block (entt::type_info<MoveTowardsClosestSpaceFlagComponent> 104b4d6a8)
public final class MoveTowardsClosestSpaceFlagComponent {
    public static final TypeInfo<MoveTowardsClosestSpaceFlagComponent> TYPE = TypeInfo.flag(new MoveTowardsClosestSpaceFlagComponent());

    private MoveTowardsClosestSpaceFlagComponent() {
    }
}
