package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.util.math.Vec3;

// The slowdown of a block the entity is stuck in, such as cobweb or powder snow (entt::type_info<BlockMovementSlowdownMultiplierComponent> 104a95a6c)
public final class BlockMovementSlowdownMultiplierComponent implements CopyableComponent<BlockMovementSlowdownMultiplierComponent> {
    public static final TypeInfo<BlockMovementSlowdownMultiplierComponent> TYPE = TypeInfo.of(BlockMovementSlowdownMultiplierComponent.class);

    public Vec3 stuckSpeedMultiplier = Vec3.ZERO;

    @Override
    public BlockMovementSlowdownMultiplierComponent copy() {
        final BlockMovementSlowdownMultiplierComponent copy = new BlockMovementSlowdownMultiplierComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final BlockMovementSlowdownMultiplierComponent source) {
        this.stuckSpeedMultiplier = source.stuckSpeedMultiplier.clone();
    }
}
