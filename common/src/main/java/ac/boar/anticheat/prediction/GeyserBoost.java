package ac.boar.anticheat.prediction;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.mappings.block.Blocks;
import ac.boar.mappings.block.Properties;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;

// A geyser is the water over potent sulfur that erupts, and it pushes a player up
public final class GeyserBoost {
    public static final float PUSH = 0.2F;
    private static final int EFFECT_TICKS = 100;
    private static final int MAX_DEPTH = 24;
    // PotentSulfurConstants::GEYSER_SIZES (10d04395c), by the water sources over the sulfur
    private static final float[] MAX_SPEEDS = {0.4F, 0.5F, 0.6F, 0.7F};

    // GeyserBoostSystem::tick (1051aabb8), after the friction and the climb out of a liquid
    public static void push(final BoarPlayer player, final Box startBox) {
        startEffect(player, startBox);
        if (player.stateVector.velocity.y < maxSpeed(player, player.aabbShape.boundingBox)) {
            player.stateVector.velocity.y += PUSH;
            player.getMovementTrace().log("geyser: pushed up, y velocity=" + player.stateVector.velocity.y);
        }
    }

    // The client's block gives the effect to a player in a geyser's column (PotentSulfurBlockActor::tick 10a2a9410). Boar looks down from the feet, so a block between hides the geyser.
    public static void startEffect(final BoarPlayer player, final Box startBox) {
        for (int x = GenericMath.floor(startBox.minX); x < startBox.maxX; x++) {
            for (int z = GenericMath.floor(startBox.minZ); z < startBox.maxZ; z++) {
                final Geyser geyser = geyserUnder(player, x, GenericMath.floor(startBox.minY), z);
                if (geyser != null && startBox.intersects(x, geyser.y, z, x + 1, geyser.top(), z + 1)) {
                    player.movementEffects.geyserBoostTicks = Math.max(player.movementEffects.geyserBoostTicks, EFFECT_TICKS);
                    return;
                }
            }
        }
    }

    // The upward speed under which the geyser under the middle of the player's box pushes it, or negative infinity when none does
    public static float maxSpeed(final BoarPlayer player, final Box box) {
        if (player.movementEffects.geyserBoostTicks <= 0 || player.abilities.travelsFlying()) {
            return Float.NEGATIVE_INFINITY;
        }
        final Geyser geyser = geyserUnder(player, GenericMath.floor(box.minX + (box.maxX - box.minX) * 0.5F), GenericMath.floor(box.minY), GenericMath.floor(box.minZ + (box.maxZ - box.minZ) * 0.5F));
        return geyser != null && box.minY < geyser.top() + 1 ? MAX_SPEEDS[geyser.water - 1] : Float.NEGATIVE_INFINITY;
    }

    private static Geyser geyserUnder(final BoarPlayer player, final int x, final int feetY, final int z) {
        // Nearly all of these blocks are air or the same water, so their state is made only when the raw ID changes.
        int y = feetY, clear = player.gameContent.blocks().airId();
        for (int i = 0; i < MAX_DEPTH; i++, y--) {
            final int raw = player.compensatedWorld.getRawBlockAt(x, y, z, 0);
            if (raw != clear) {
                if (isObstructed(player, x, y, z)) {
                    break;
                }
                clear = raw;
            }
        }
        final BoarBlockState sulfur = player.compensatedWorld.getBlockState(x, y, z, 0);
        final String state = sulfur.is(Blocks.POTENT_SULFUR) ? sulfur.get(Properties.POTENT_SULFUR_STATE) : null;
        final int water = "erupting".equals(state) || "continuous".equals(state) ? waterOver(player, x, y, z) : 0;
        return water > 0 ? new Geyser(y, water) : null;
    }

    // PotentSulfurUtils::getUnobstructedWaterColumnHeight (109d2e100): the water sources over the sulfur, or 0 with another liquid or a block on them
    private static int waterOver(final BoarPlayer player, final int x, final int y, final int z) {
        int water = 0;
        while (water < MAX_SPEEDS.length && isWaterSource(player, x, y + water + 1, z)) {
            water++;
        }
        final int top = y + water + 1;
        return isLiquid(player.compensatedWorld.getBlockState(x, top, z, 0)) || isLiquid(player.compensatedWorld.getBlockState(x, top, z, 1)) || isObstructed(player, x, top, z) ? 0 : water;
    }

    private static boolean isWaterSource(final BoarPlayer player, final int x, final int y, final int z) {
        return isWaterSource(player.compensatedWorld.getBlockState(x, y, z, 0)) || isWaterSource(player.compensatedWorld.getBlockState(x, y, z, 1)) && !isObstructed(player, x, y, z);
    }

    private static boolean isWaterSource(final BoarBlockState state) {
        return state.is(Blocks.WATER) && state.get(Properties.LEVEL) == 0;
    }

    private static boolean isLiquid(final BoarBlockState state) {
        return state.is(Blocks.WATER) || state.is(Blocks.LAVA) || state.is(Blocks.BUBBLE_COLUMN);
    }

    private static boolean isObstructed(final BoarPlayer player, final int x, final int y, final int z) {
        final BoarBlockState state = player.compensatedWorld.getBlockState(x, y, z, 0);
        // The client asks for the shape without an entity (isEmissionObstructed 109d2d870), and scaffolding and powder snow have none then.
        return !state.is(Blocks.SCAFFOLDING) && !state.is(Blocks.POWDER_SNOW) && !state.findCollision(player, Vector3i.from(x, y, z), Box.EMPTY, false).isEmpty();
    }

    // Potent sulfur that erupts, with this many water sources over it
    private record Geyser(int y, int water) {
        private int top() {
            return this.y + this.water * 6;
        }
    }
}
