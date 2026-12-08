package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.util.math.Vec3;

// The slowdown of a block the entity is stuck in, such as cobweb or powder snow (entt::type_info<BlockMovementSlowdownMultiplierComponent> 104a95a6c)
public final class BlockMovementSlowdownMultiplierComponent {
    public static final TypeInfo<BlockMovementSlowdownMultiplierComponent> TYPE = TypeInfo.of(BlockMovementSlowdownMultiplierComponent.class);

    public Vec3 stuckSpeedMultiplier = Vec3.ZERO;
}
