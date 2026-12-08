package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.util.math.Box;

// The collision box of the entity (entt::type_info<AABBShapeComponent> 100772b18)
public final class AABBShapeComponent implements CopyableComponent<AABBShapeComponent> {
    public static final TypeInfo<AABBShapeComponent> TYPE = TypeInfo.of(AABBShapeComponent.class);

    public Box boundingBox = Box.EMPTY;

    @Override
    public AABBShapeComponent copy() {
        final AABBShapeComponent copy = new AABBShapeComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final AABBShapeComponent source) {
        this.boundingBox = source.boundingBox.clone();
    }
}
