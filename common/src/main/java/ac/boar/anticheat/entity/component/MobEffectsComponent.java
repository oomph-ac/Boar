package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.ack.types.MobEffectAck;
import ac.boar.anticheat.data.effect.Effect;
import ac.boar.anticheat.data.vanilla.StatusEffect;
import ac.boar.anticheat.entity.TypeInfo;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

// The status effects of the entity (entt::type_info<MobEffectsComponent> 101f29bb4)
public final class MobEffectsComponent {
    public static final TypeInfo<MobEffectsComponent> TYPE = TypeInfo.of(MobEffectsComponent.class);

    public final Map<Effect, StatusEffect> activeEffects = new ConcurrentHashMap<>();
    // The changes of the effects that speed up or slow down breaking that went to the client and that it has not acknowledged yet
    public final Queue<MobEffectAck> unacknowledgedBreakEffects = new ConcurrentLinkedQueue<>();
}
