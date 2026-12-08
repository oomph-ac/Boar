package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.data.vanilla.AttributeInstance;
import ac.boar.anticheat.entity.TypeInfo;

import java.util.HashMap;
import java.util.Map;

// The attributes of the entity, by identifier (entt::type_info<AttributesComponent> 100959a1c)
public final class AttributesComponent {
    public static final TypeInfo<AttributesComponent> TYPE = TypeInfo.of(AttributesComponent.class);

    public final Map<String, AttributeInstance> attributes = new HashMap<>();
}
