package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity in lava (entt::type_info<WasInLavaFlagComponent> 104a7b604)
public final class WasInLavaFlagComponent {
    public static final TypeInfo<WasInLavaFlagComponent> TYPE = TypeInfo.flag(new WasInLavaFlagComponent());

    private WasInLavaFlagComponent() {
    }
}
