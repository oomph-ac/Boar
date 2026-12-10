package ac.boar.anticheat.entity.component;

import ac.boar.anticheat.entity.TypeInfo;
import org.cloudburstmc.protocol.bedrock.data.GameType;

// The game mode of the player (entt::type_info<ActorGameTypeComponent> 1007782ec)
public final class ActorGameTypeComponent {
    public static final TypeInfo<ActorGameTypeComponent> TYPE = TypeInfo.of(ActorGameTypeComponent.class);

    // The game type the player plays in: its own, or the world's for DEFAULT
    public GameType gameType = GameType.DEFAULT;
    public GameType own = GameType.DEFAULT;
    public GameType worldDefault = GameType.SURVIVAL;

    // As Player::getPlayerGameType (0x10946559c)
    public void resolve() {
        this.gameType = this.own == GameType.DEFAULT ? this.worldDefault : this.own;
    }
}
