package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.entity.TypeInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// The status effects of the entity (entt::type_info<MobEffectsComponent> 101f29bb4)
public final class MobEffectsComponent {
    public static final TypeInfo<MobEffectsComponent> TYPE = TypeInfo.of(MobEffectsComponent.class);

    public final Map<Effect, StatusEffect> activeEffects = new ConcurrentHashMap<>();
}
