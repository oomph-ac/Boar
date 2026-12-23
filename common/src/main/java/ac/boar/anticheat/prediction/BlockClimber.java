package ac.boar.anticheat.prediction;

import ac.boar.anticheat.collision.BedrockCollision;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.block.specific.PowderSnowBlock;
import ac.boar.anticheat.util.math.Box;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.function.BiPredicate;

// The flags of the blocks at and under the feet that the player can go up and down in
public final class BlockClimber {
    // BlockClimberSystemImpl::_tick (1050bf59c), at the end of a tick for the next one
    public static void tick(final BoarPlayer player) {
        final float minY = player.aabbShape.boundingBox.minY, y = minY + BedrockCollision.claimedFeetError(player, minY);
        final int feet = GenericMath.floor(y), under = GenericMath.floor(y - 1);
        final BoarBlockState descendable = blockAt(player, under, BlockClimber::canClimb);
        player.actorDataFlag.set(EntityFlag.IN_SCAFFOLDING, blockAt(player, feet, BlockClimber::isScaffolding) != null);
        player.actorDataFlag.set(EntityFlag.OVER_SCAFFOLDING, blockAt(player, under, BlockClimber::isScaffolding) != null);
        player.actorDataFlag.set(EntityFlag.IN_ASCENDABLE_BLOCK, blockAt(player, feet, BlockClimber::canClimb) != null);
        player.actorDataFlag.set(EntityFlag.OVER_DESCENDABLE_BLOCK, descendable != null);
        // A fall onto powder snow goes on.
        if ((descendable == null || !descendable.is(Blocks.POWDER_SNOW)) && (descendable != null || player.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING)
                || player.actorDataFlag.has(EntityFlag.OVER_SCAFFOLDING) || player.actorDataFlag.has(EntityFlag.IN_ASCENDABLE_BLOCK))) {
            player.fallDistance.fallDistance = 0;
        }
    }

    // The first block at this height under the player's box that passes the test, or null
    private static BoarBlockState blockAt(final BoarPlayer player, final int y, final BiPredicate<BoarPlayer, Vector3i> test) {
        final Box box = player.aabbShape.boundingBox;
        for (int x = GenericMath.floor(box.minX); x <= GenericMath.floor(box.maxX); x++) {
            for (int z = GenericMath.floor(box.minZ); z <= GenericMath.floor(box.maxZ); z++) {
                final Vector3i pos = Vector3i.from(x, y, z);
                if (test.test(player, pos)) {
                    return player.compensatedWorld.getBlockState(pos, 0);
                }
            }
        }
        return null;
    }

    private static boolean isScaffolding(final BoarPlayer player, final Vector3i pos) {
        return player.compensatedWorld.getBlockState(pos, 0).is(Blocks.SCAFFOLDING);
    }

    // Powder snow the player can walk on, or scaffolding with a block under it
    private static boolean canClimb(final BoarPlayer player, final Vector3i pos) {
        if (player.compensatedWorld.getBlockState(pos, 0).is(Blocks.POWDER_SNOW)) {
            return PowderSnowBlock.canEntityWalkOnPowderSnow(player);
        }
        final BoarBlockState under = player.compensatedWorld.getBlockState(pos.down(), 0);
        return isScaffolding(player, pos) && !under.isAir() && !under.is(Blocks.WATER);
    }
}
