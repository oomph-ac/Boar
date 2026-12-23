package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;

// The ticks left of the movement effects of the entity (entt::type_info<MovementEffectsComponent> 10311f428)
public final class MovementEffectsComponent {
    public static final TypeInfo<MovementEffectsComponent> TYPE = TypeInfo.of(MovementEffectsComponent.class);

    public int glideBoostTicks, geyserBoostTicks;
    // The ticks in which the client can still have the dolphin boost, and whether Boar moves a swim with it
    public int dolphinBoostTicks;
    public boolean dolphinBoost;
}
