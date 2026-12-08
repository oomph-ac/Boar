package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The rotation of the entity this tick and the last (entt::type_info<ActorRotationComponent> 100768730)
public final class ActorRotationComponent {
    public static final TypeInfo<ActorRotationComponent> TYPE = TypeInfo.of(ActorRotationComponent.class);

    public float yaw, pitch, prevYaw, prevPitch;
}
