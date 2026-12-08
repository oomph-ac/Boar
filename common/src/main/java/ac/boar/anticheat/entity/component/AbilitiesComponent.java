package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import lombok.Getter;
import org.cloudburstmc.protocol.bedrock.data.Ability;

import java.util.HashSet;
import java.util.Set;

// The abilities of the player from UpdateAbilitiesPacket (entt::type_info<AbilitiesComponent> 10098ea0c)
public final class AbilitiesComponent {
    public static final TypeInfo<AbilitiesComponent> TYPE = TypeInfo.of(AbilitiesComponent.class);

    public final Set<Ability> abilities = new HashSet<>();
    @Getter
    private boolean flying, wasFlying;
    public void flying(boolean flying) {
        this.flying = this.wasFlying = flying;
    }
    public void setFlying(boolean flying) {
        // Keep it until the end of the tick. The server can send abilities twice in a row (CubeTap does on a gamemode change), and the second one must not wipe the "was flying" from the first.
        this.wasFlying |= this.flying;
        this.flying = flying;
    }

    public void tickFlying() {
        this.wasFlying = this.flying;
    }
}
