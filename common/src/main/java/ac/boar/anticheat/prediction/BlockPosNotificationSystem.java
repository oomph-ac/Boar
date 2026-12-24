package ac.boar.anticheat.prediction;

import ac.boar.anticheat.data.block.BoarBlockState;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import ac.boar.mappings.block.Blocks;
import org.cloudburstmc.math.GenericMath;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.Optional;

// Slows the player that stands on honey or slime (BlockPosNotificationSystem::tickNotifierFilter 1050cd658, HoneyBlock::onStandOn 109cdd3e8)
public final class BlockPosNotificationSystem {
    private BlockPosNotificationSystem() {
    }

    public static void tick(final BoarPlayer player) {
        final Vec3 velocity = player.stateVector.velocity;
        final float y = velocity.y;
        if (velocity.x == 0 && velocity.z == 0 || !player.entityContext.hasComponent(OnGroundFlagComponent.TYPE) || player.actorDataFlag.has(EntityFlag.SNEAKING) || y >= 0.1F) {
            return;
        }
        final BoarBlockState block = standsOn(player);
        if (block != null && (block.is(Blocks.HONEY_BLOCK) || block.is(Blocks.SLIME_BLOCK))) {
            final float kept = Math.abs(y) * 0.2F + 0.4F;
            player.stateVector.velocity = velocity.multiply(kept, 1, kept);
        }
    }

    // The block with the highest top of those under the player's whole box, 0.2 below the feet, or null. Of equal tops it is the one whose middle is nearest to the middle of the box at that height.
    // BlockPosTrackerSystemImpl::_tickBlockPosTrackerComponent (1050d57c8), BlockSource::getTallestCollisionShape (109740560)
    private static BoarBlockState standsOn(final BoarPlayer player) {
        final Box box = player.aabbShape.boundingBox;
        // The client takes a chunk it lacks, up to 16 blocks east or south of the box, for the highest block.
        if (!player.compensatedWorld.hasChunksAt((int) box.minX, (int) box.minZ, (int) box.maxX + 16, (int) box.maxZ + 16)) {
            return null;
        }
        final float y = box.minY - 0.2F;
        final Box plane = new Box(box.minX, y, box.minZ, box.maxX, y, box.maxZ);
        BoarBlockState highest = null;
        float top = -Float.MAX_VALUE, nearest = Float.MAX_VALUE;
        for (int x = GenericMath.floor(box.minX); x <= GenericMath.floor(box.maxX); x++) {
            for (int z = GenericMath.floor(box.minZ); z <= GenericMath.floor(box.maxZ); z++) {
                // A fence reaches into the cell over it.
                for (int cell = GenericMath.floor(y); cell >= GenericMath.floor(y) - 1; cell--) {
                    final BoarBlockState state = player.compensatedWorld.getBlockState(x, cell, z, 0);
                    final Optional<Box> shape = state.findCollision(player, Vector3i.from(x, cell, z), null, false).stream().reduce(Box::union);
                    if (shape.isEmpty() || !shape.get().intersects(plane)) {
                        continue;
                    }
                    final float distance = squaredDistance(shape.get(), plane);
                    if (shape.get().maxY > top || shape.get().maxY == top && distance < nearest) {
                        highest = state;
                        top = shape.get().maxY;
                        nearest = distance;
                    }
                }
            }
        }
        return highest;
    }

    private static float squaredDistance(final Box a, final Box b) {
        final float x = middle(a.minX, a.maxX) - middle(b.minX, b.maxX), y = middle(a.minY, a.maxY) - middle(b.minY, b.maxY), z = middle(a.minZ, a.maxZ) - middle(b.minZ, b.maxZ);
        return x * x + y * y + z * z;
    }

    private static float middle(final float min, final float max) {
        return min + (max - min) * 0.5F;
    }
}
