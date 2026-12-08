package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// How far the entity is into the swimming or crawling pose, from 0 to 1 (entt::type_info<SwimAmountComponent> 104b1d7a4)
public final class SwimAmountComponent {
    public static final TypeInfo<SwimAmountComponent> TYPE = TypeInfo.of(SwimAmountComponent.class);

    public float swimAmount;
}
