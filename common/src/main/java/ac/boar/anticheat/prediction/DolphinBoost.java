package ac.boar.anticheat.prediction;

import ac.boar.anticheat.entity.component.MovementEffectsComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// The faster swim near a dolphin (DolphinBoostSystem::registerSystems 105147e6c).
// The client looks for a dolphin within 5 blocks only in every 60th tick that it swims, and swims faster for the 60 ticks after it found one. Boar does not know which ticks those are, so within that time it goes on as in the last tick, and tries the other way when that does not fit the claim.
public final class DolphinBoost {
    private static final int TICKS = 60;
    // The client's 5 blocks, and 1 for a move of the dolphin that the client has not answered yet
    private static final float REACH = 6;

    private DolphinBoost() {
    }

    public static void tick(final BoarPlayer player) {
        final MovementEffectsComponent effects = player.movementEffects;
        if (effects.dolphinBoostTicks < TICKS && player.actorDataFlag.has(EntityFlag.SWIMMING) && nearDolphin(player)) {
            effects.dolphinBoostTicks = TICKS;
        }
        effects.dolphinBoost &= effects.dolphinBoostTicks > 0;
    }

    private static boolean nearDolphin(final BoarPlayer player) {
        final Box reach = player.aabbShape.boundingBox.expand(REACH);
        return player.compensatedWorld.getEntities().values().stream().anyMatch(entity -> entity.getDefinition().runtimeIdentifier().equals("minecraft:dolphin")
                && entity.getCurrent() != null && entity.getCurrent().getBoundingBox().intersects(reach));
    }

    // Runs the tick again without the boost if the first run had it, or with it if not, when the first run does not fit the claim. The second run is kept only if it does.
    public static void retry(final BoarPlayer player, final MovementSnapshotComponent start, final Runnable rerun) {
        final MovementEffectsComponent effects = player.movementEffects;
        if (effects.dolphinBoostTicks <= 0 || !player.actorDataFlag.has(EntityFlag.SWIMMING) || CollisionRetry.fits(player)) {
            return;
        }

        final TickRerun<MovementSnapshotComponent> retry = TickRerun.of(player, start);
        retry.restart();
        effects.dolphinBoost = !effects.dolphinBoost;
        rerun.run();
        final boolean keep = CollisionRetry.fits(player);
        player.getMovementTrace().log("dolphin boost retry: boost=" + effects.dolphinBoost + " pos=" + player.stateVector.position + " kept=" + keep);
        if (!keep) {
            retry.drop();
            effects.dolphinBoost = !effects.dolphinBoost;
        }
    }
}
