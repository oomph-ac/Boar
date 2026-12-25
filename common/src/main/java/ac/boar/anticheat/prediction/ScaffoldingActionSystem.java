package ac.boar.anticheat.prediction;

import ac.boar.anticheat.player.BoarPlayer;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// The way down through scaffolding and powder snow with the key of the input mode (ScaffoldingActionSystemImpl::doScaffoldingActionSystem 104bf508c)
public final class ScaffoldingActionSystem {
    private ScaffoldingActionSystem() {
    }

    public static void tick(final BoarPlayer player) {
        final boolean descends = player.actorDataFlag.has(EntityFlag.OVER_DESCENDABLE_BLOCK) && switch (player.inputMode) {
            case MOUSE -> player.input.has(PlayerAuthInputData.SNEAKING);
            case TOUCH -> player.input.has(PlayerAuthInputData.DESCEND_BLOCK);
            case GAMEPAD -> player.input.has(PlayerAuthInputData.SNEAKING) && player.input.has(PlayerAuthInputData.SNEAK_DOWN) && player.input.has(PlayerAuthInputData.SNEAK_TOGGLE_DOWN);
            default -> false;
        };
        player.actorDataFlag.set(EntityFlag.DESCEND_THROUGH_BLOCK, descends);
        if (descends) {
            player.getMovementTrace().log("descend: y velocity set to -0.15");
            player.stateVector.velocity.y = -0.15F;
            player.fallDistance.fallDistance = 0;
        }
    }
}
