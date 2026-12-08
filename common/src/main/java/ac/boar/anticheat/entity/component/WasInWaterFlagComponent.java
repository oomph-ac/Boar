package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity in water (entt::type_info<WasInWaterFlagComponent> 101f2c814)
public final class WasInWaterFlagComponent {
    public static final TypeInfo<WasInWaterFlagComponent> TYPE = TypeInfo.flag(new WasInWaterFlagComponent());

    private WasInWaterFlagComponent() {
    }
}
