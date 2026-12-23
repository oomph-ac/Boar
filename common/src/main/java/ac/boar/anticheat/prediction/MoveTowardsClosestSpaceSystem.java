package ac.boar.anticheat.prediction;

import ac.boar.anticheat.collision.CollisionRecord;
import ac.boar.anticheat.entity.component.MoveTowardsClosestSpaceFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.MathUtil;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.ArrayList;
import java.util.List;

// Speeds a player whose box is in blocks up to 0.1 sideways, away from the middle of those blocks (MoveTowardsClosestSpaceSystemImpl::doTick 104b4b10c)
public final class MoveTowardsClosestSpaceSystem {
    private static final float FLT_EPSILON = 1.1920929E-7F;
    private static final float SPEED = 0.1F;
    private static final float MIN_LENGTH = 1.0E-4F;

    private MoveTowardsClosestSpaceSystem() {
    }

    public static void tick(final BoarPlayer player) {
        if (!player.entityContext.hasComponent(MoveTowardsClosestSpaceFlagComponent.TYPE)) {
            return;
        }
        player.entityContext.removeComponent(MoveTowardsClosestSpaceFlagComponent.TYPE);
        if (!player.actorDataFlag.has(EntityFlag.HAS_COLLISION)) {
            return;
        }

        final Box box = player.aabbShape.boundingBox;
        final List<Box> oneWayBoxes = player.depenetration.oneWayBoxes();
        final List<Box> inside = new ArrayList<>(), around = new ArrayList<>();
        for (final CollisionRecord record : player.compensatedWorld.collectMovementColliders(box.expand(1, 0, 1))) {
            final Box shape = record.shape();
            // The client asks for the shapes of blocks and of the chunk columns it does not have, so not for a boat or a shulker.
            if (record.blockState() == null && !record.missingColumn() || oneWayBoxes.stream().anyMatch(oneWay -> contains(oneWay, shape))) {
                continue;
            }
            (shape.intersects(box) ? inside : around).add(shape);
        }
        if (inside.isEmpty()) {
            return;
        }

        float sumX = 0, sumZ = 0;
        for (final Box shape : inside) {
            sumX += shape.minX + (shape.maxX - shape.minX) * 0.5F;
            sumZ += shape.minZ + (shape.maxZ - shape.minZ) * 0.5F;
        }
        final float share = 1.0F / inside.size(), middleX = share * sumX, middleZ = share * sumZ;
        final float halfX = (box.maxX - box.minX) * 0.5F, halfZ = (box.maxZ - box.minZ) * 0.5F;
        final Box middle = new Box(middleX - halfX, box.minY, middleZ - halfZ, middleX + halfX, box.maxY, middleZ + halfZ);

        float x = box.minX + halfX - middleX, z = box.minZ + halfZ - middleZ;
        if (Math.abs(x) < FLT_EPSILON && Math.abs(z) < FLT_EPSILON) {
            x = 1;
            z = 1;
        }
        if (isTaken(around, middle.stretch(Math.signum(x), 0, 0))) {
            x = isTaken(around, middle.stretch(-Math.signum(x), 0, 0)) ? 0 : -x;
        }
        if (isTaken(around, middle.stretch(0, 0, Math.signum(z)))) {
            z = isTaken(around, middle.stretch(0, 0, -Math.signum(z))) ? 0 : -z;
        }
        final float length = (float) Math.sqrt(x * x + z * z);
        if (length < MIN_LENGTH) {
            return;
        }

        final Vec3 velocity = player.stateVector.velocity;
        player.stateVector.velocity = new Vec3(speedUp(velocity.x, x / length * SPEED), velocity.y, speedUp(velocity.z, z / length * SPEED));
        player.getMovementTrace().log("in a block: way out=(" + x + "," + z + ") inside=" + inside + ", vel=" + player.stateVector.velocity);
    }

    private static boolean contains(final Box outer, final Box inner) {
        return outer.minX <= inner.minX && inner.maxX <= outer.maxX && outer.minY <= inner.minY && inner.maxY <= outer.maxY && outer.minZ <= inner.minZ && inner.maxZ <= outer.maxZ;
    }

    private static boolean isTaken(final List<Box> shapes, final Box box) {
        return shapes.stream().anyMatch(box::intersects);
    }

    private static float speedUp(final float velocity, final float push) {
        final float limit = Math.abs(push);
        return Math.abs(velocity) < limit ? MathUtil.clamp(velocity + push, -limit, limit) : velocity;
    }
}
