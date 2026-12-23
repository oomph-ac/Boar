package ac.boar.anticheat.prediction;

import ac.boar.anticheat.compensated.cache.entity.EntityCache;
import ac.boar.anticheat.entity.component.MovementEffectsComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

// The faster swim near a dolphin (DolphinBoostSystem::registerSystems 105147e6c). The client looks for a dolphin within 5 blocks only in every 60th tick that it swims, and swims faster for the 60 ticks after it found one.
public final class DolphinBoost {
    private static final int TICKS = 60;
    // The client's 5 blocks, and 1 in case it looks before the dolphin's move of this tick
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
                && entity.getCurrent() != null && (entity.getCurrent().getBoundingBox().intersects(reach) || isShownIn(entity, reach)));
    }

    // The client shows the moves of a mob at least 100 ms late, so a dolphin that swims away is nearer there than its current box.
    private static boolean isShownIn(final EntityCache dolphin, final Box reach) {
        final EntityCache.Shown shown = dolphin.shown();
        return shown != null && shown.all() != null && dolphin.shownBoxes(shown.all()).stream().anyMatch(box -> box.intersects(reach));
    }

    // Boar does not know the ticks in which the client looks, so a swim near a dolphin can have the boost or not. When the first run does not fit the claim, the tick runs again the other way, and that run is kept only if it fits.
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
