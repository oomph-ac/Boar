package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.util.math.Vec3;

// The position of the entity, its position before the last move and its velocity (entt::type_info<StateVectorComponent> 100786480)
// Boar keeps the feet position. The client keeps the position of the actor's origin.
public final class StateVectorComponent {
    public static final TypeInfo<StateVectorComponent> TYPE = TypeInfo.of(StateVectorComponent.class);

    public Vec3 position = Vec3.ZERO, prevPosition = Vec3.ZERO, velocity = Vec3.ZERO;
}
