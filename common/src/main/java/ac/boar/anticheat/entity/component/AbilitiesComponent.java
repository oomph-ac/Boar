package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import org.cloudburstmc.protocol.bedrock.data.Ability;

import java.util.HashSet;
import java.util.Set;

// The abilities of the player from UpdateAbilitiesPacket (entt::type_info<AbilitiesComponent> 10098ea0c)
public final class AbilitiesComponent {
    public static final TypeInfo<AbilitiesComponent> TYPE = TypeInfo.of(AbilitiesComponent.class);

    public final Set<Ability> abilities = new HashSet<>();
}
