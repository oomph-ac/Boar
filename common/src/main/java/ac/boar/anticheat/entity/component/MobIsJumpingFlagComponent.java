package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks a mob in a jump (entt::type_info<MobIsJumpingFlagComponent> 104a5fc94)
public final class MobIsJumpingFlagComponent {
    public static final TypeInfo<MobIsJumpingFlagComponent> TYPE = TypeInfo.flag(new MobIsJumpingFlagComponent());

    private MobIsJumpingFlagComponent() {
    }
}
