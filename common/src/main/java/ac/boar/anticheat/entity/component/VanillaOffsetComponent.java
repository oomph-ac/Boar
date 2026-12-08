package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The eye offset that moves toward the pose's eye height, and its value of the last tick (entt::type_info<VanillaOffsetComponent> 100771aa0)
public final class VanillaOffsetComponent {
    public static final TypeInfo<VanillaOffsetComponent> TYPE = TypeInfo.of(VanillaOffsetComponent.class);

    public float vanillaOffsetY, previousVanillaOffsetY;
}
