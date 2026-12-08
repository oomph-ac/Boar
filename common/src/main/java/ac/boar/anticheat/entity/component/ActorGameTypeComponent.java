package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import org.cloudburstmc.protocol.bedrock.data.GameType;

// The game mode of the player (entt::type_info<ActorGameTypeComponent> 1007782ec)
public final class ActorGameTypeComponent {
    public static final TypeInfo<ActorGameTypeComponent> TYPE = TypeInfo.of(ActorGameTypeComponent.class);

    public GameType gameType = GameType.DEFAULT;
}
