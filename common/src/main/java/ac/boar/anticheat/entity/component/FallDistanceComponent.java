package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;

// How far the entity has fallen (entt::type_info<FallDistanceComponent> 101f392f4)
public final class FallDistanceComponent implements CopyableComponent<FallDistanceComponent> {
    public static final TypeInfo<FallDistanceComponent> TYPE = TypeInfo.of(FallDistanceComponent.class);

    public float fallDistance;

    // Adds a move of this height, which ends the fall on the ground or when it does not go down (Actor::checkFallDamage 108cd40ec).
    public void move(final float y, final boolean onGround) {
        this.fallDistance = onGround || y >= 0 ? 0 : this.fallDistance - y;
    }

    @Override
    public FallDistanceComponent copy() {
        final FallDistanceComponent copy = new FallDistanceComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final FallDistanceComponent source) {
        this.fallDistance = source.fallDistance;
    }
}
