package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The movement effects of the entity from MovementEffectPacket, of which Boar simulates the glide boost (entt::type_info<MovementEffectsComponent> 10311f428)
public final class MovementEffectsComponent {
    public static final TypeInfo<MovementEffectsComponent> TYPE = TypeInfo.of(MovementEffectsComponent.class);

    public int glideBoostTicks;
}
