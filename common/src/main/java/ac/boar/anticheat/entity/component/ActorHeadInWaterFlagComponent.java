package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// Marks an entity whose head is in water (entt::type_info<ActorHeadInWaterFlagComponent> 104addcfc)
public final class ActorHeadInWaterFlagComponent {
    public static final TypeInfo<ActorHeadInWaterFlagComponent> TYPE = TypeInfo.flag(new ActorHeadInWaterFlagComponent());

    private ActorHeadInWaterFlagComponent() {
    }
}
