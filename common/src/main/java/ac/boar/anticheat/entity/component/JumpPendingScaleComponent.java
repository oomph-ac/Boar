package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The power of the jump a ridden horse makes next (entt::type_info<JumpPendingScaleComponent> 104a6dcac)
public final class JumpPendingScaleComponent {
    public static final TypeInfo<JumpPendingScaleComponent> TYPE = TypeInfo.of(JumpPendingScaleComponent.class);

    public float scale;
}
