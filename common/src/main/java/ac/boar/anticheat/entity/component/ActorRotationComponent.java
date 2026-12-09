package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.CopyableComponent;
import ac.boar.anticheat.entity.TypeInfo;

// The rotation of the entity this tick and the last (entt::type_info<ActorRotationComponent> 100768730)
public final class ActorRotationComponent implements CopyableComponent<ActorRotationComponent> {
    public static final TypeInfo<ActorRotationComponent> TYPE = TypeInfo.of(ActorRotationComponent.class);

    public float yaw, pitch, prevYaw, prevPitch;

    @Override
    public ActorRotationComponent copy() {
        final ActorRotationComponent copy = new ActorRotationComponent();
        copy.copyFrom(this);
        return copy;
    }

    @Override
    public void copyFrom(final ActorRotationComponent source) {
        this.yaw = source.yaw;
        this.pitch = source.pitch;
        this.prevYaw = source.prevYaw;
        this.prevPitch = source.prevPitch;
    }
}
