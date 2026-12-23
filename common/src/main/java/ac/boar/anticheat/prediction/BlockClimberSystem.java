package ac.boar.anticheat.prediction;

import ac.boar.anticheat.collision.BedrockCollision;
import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.block.specific.PowderSnowBlock;
import ac.boar.anticheat.util.math.Box;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.function.BiPredicate;

// Sets the flags of the blocks at and under the feet that the player can go up and down in, for the next tick (BlockClimberSystemImpl::_tick 1050bf59c)
public final class BlockClimberSystem {
    private BlockClimberSystem() {
    }

    public static void tick(final BoarPlayer player) {
        // On the ground, the height Boar took from the claimed eyes can be under the top of the block the client stands on.
        final float minY = player.aabbShape.boundingBox.minY, y = player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) ? minY + BedrockCollision.claimedFeetError(player, minY) : minY;
        final int feet = GenericMath.floor(y), under = GenericMath.floor(y - 1);
        final BoarBlockState descendable = blockAt(player, under, BlockClimberSystem::canClimb);
        player.actorDataFlag.set(EntityFlag.IN_SCAFFOLDING, blockAt(player, feet, BlockClimberSystem::isScaffolding) != null);
        player.actorDataFlag.set(EntityFlag.OVER_SCAFFOLDING, blockAt(player, under, BlockClimberSystem::isScaffolding) != null);
        player.actorDataFlag.set(EntityFlag.IN_ASCENDABLE_BLOCK, blockAt(player, feet, BlockClimberSystem::canClimb) != null);
        player.actorDataFlag.set(EntityFlag.OVER_DESCENDABLE_BLOCK, descendable != null);
        // Powder snow under the feet does not end the fall.
        if (descendable != null ? !descendable.is(Blocks.POWDER_SNOW) : player.actorDataFlag.has(EntityFlag.IN_SCAFFOLDING)
                || player.actorDataFlag.has(EntityFlag.OVER_SCAFFOLDING) || player.actorDataFlag.has(EntityFlag.IN_ASCENDABLE_BLOCK)) {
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

    // Powder snow the player can walk on, or scaffolding over a block that is not air or water
    private static boolean canClimb(final BoarPlayer player, final Vector3i pos) {
        final BoarBlockState state = player.compensatedWorld.getBlockState(pos, 0);
        if (!state.is(Blocks.SCAFFOLDING)) {
            return state.is(Blocks.POWDER_SNOW) && PowderSnowBlock.canEntityWalkOnPowderSnow(player);
        }
        final BoarBlockState under = player.compensatedWorld.getBlockState(pos.down(), 0);
        return !under.isAir() && !under.is(Blocks.WATER);
    }
}
