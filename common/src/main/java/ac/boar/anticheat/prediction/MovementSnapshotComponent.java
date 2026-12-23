package ac.boar.anticheat.prediction;

import ac.boar.anticheat.entity.EntityContext;
import ac.boar.anticheat.entity.TypeInfo;
import ac.boar.anticheat.entity.component.AABBShapeComponent;
import ac.boar.anticheat.entity.component.ActorDataFlagComponent;
import ac.boar.anticheat.entity.component.ActorHeadInWaterFlagComponent;
import ac.boar.anticheat.entity.component.BlockMovementSlowdownMultiplierComponent;
import ac.boar.anticheat.entity.component.DepenetrationComponent;
import ac.boar.anticheat.entity.component.FallDistanceComponent;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.OnGroundFlagComponent;
import ac.boar.anticheat.entity.component.StateVectorComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.WasInWaterFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Box;
import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.EnumSet;
import java.util.List;

// A copy of the player's movement state, as the client's MovementDataExtractionUtility::MovementSnapshotComponent: extractPackedSnapshot (105bc76f8) makes it and unpackSnapshot (105bcb890) puts it back.
// The client packs a fixed list of components into a second registry. Boar keeps the copy as a plain object, of the components that the tick writes, plus the player's fields that no component holds yet (PlayerFieldSnapshot).
public final class MovementSnapshotComponent {
    private static final List<TypeInfo<?>> FLAGS = List.of(OnGroundFlagComponent.TYPE, VerticalCollisionFlagComponent.TYPE, WasInWaterFlagComponent.TYPE,
            ActorHeadInWaterFlagComponent.TYPE);
    private static final long FLAG_MASK = mask(FLAGS);

    // The entity's component mask, limited to FLAGS.
    private final long flags;
    private final StateVectorComponent stateVector;
    private final AABBShapeComponent aabbShape;
    // Null when the entity has no HorizontalCollisionFlagComponent.
    private final HorizontalCollisionFlagComponent horizontalCollision;
    private final DepenetrationComponent depenetration;
    private final BlockMovementSlowdownMultiplierComponent blockMovementSlowdownMultiplier;
    private final FallDistanceComponent fallDistance;
    private final ActorDataFlagComponent actorDataFlag;
    private final PlayerFieldSnapshot fields;

    private MovementSnapshotComponent(final BoarPlayer player) {
        final EntityContext entity = player.entityContext;
        this.flags = entity.mask() & FLAG_MASK;
        this.stateVector = player.stateVector.copy();
        this.aabbShape = player.aabbShape.copy();
        final HorizontalCollisionFlagComponent horizontalCollision = entity.tryGetComponent(HorizontalCollisionFlagComponent.TYPE);
        this.horizontalCollision = horizontalCollision == null ? null : horizontalCollision.copy();
        this.depenetration = player.depenetration.copy();
        this.blockMovementSlowdownMultiplier = player.blockMovementSlowdownMultiplier.copy();
        this.fallDistance = player.fallDistance.copy();
        this.actorDataFlag = player.actorDataFlag.copy();
        this.fields = new PlayerFieldSnapshot(player);
    }

    public static MovementSnapshotComponent extract(final BoarPlayer player) {
        return new MovementSnapshotComponent(player);
    }

    // Copies the values into the player's own component instances, which code keeps final references to. The same snapshot can be put back more than once.
    public void unpack(final BoarPlayer player) {
        final EntityContext entity = player.entityContext;
        for (final TypeInfo<?> flag : FLAGS) {
            entity.addOrRemoveComponent(flag, (this.flags & flag.bit()) != 0);
        }
        player.stateVector.copyFrom(this.stateVector);
        player.aabbShape.copyFrom(this.aabbShape);
        // Not copyFrom: the component is absent when neither axis collides.
        player.setHorizontalCollision(this.horizontalCollision != null && this.horizontalCollision.x, this.horizontalCollision != null && this.horizontalCollision.z);
        player.depenetration.copyFrom(this.depenetration);
        player.blockMovementSlowdownMultiplier.copyFrom(this.blockMovementSlowdownMultiplier);
        player.fallDistance.copyFrom(this.fallDistance);
        player.actorDataFlag.copyFrom(this.actorDataFlag);
        this.fields.unpack(player);
    }

    public Vec3 position() {
        return this.stateVector.position.clone();
    }

    // The readers below return copies or values that never change, so the snapshot stays as it was taken.
    public Box boundingBox() {
        return this.aabbShape.boundingBox;
    }

    public boolean hasFlag(final TypeInfo<?> flag) {
        return (this.flags & flag.bit()) != 0;
    }

    public boolean hasHorizontalCollision() {
        return this.horizontalCollision != null;
    }

    public Vec3 stuckSpeedMultiplier() {
        return this.blockMovementSlowdownMultiplier.stuckSpeedMultiplier.clone();
    }

    public boolean consecutivelyPenetrated() {
        return this.depenetration.consecutivelyPenetrated();
    }

    public EnumSet<EntityFlag> actorFlags() {
        return this.actorDataFlag.cloneFlags();
    }

    public PlayerFieldSnapshot fields() {
        return this.fields;
    }

    private static long mask(final List<TypeInfo<?>> types) {
        long mask = 0;
        for (final TypeInfo<?> type : types) {
            mask |= type.bit();
        }
        return mask;
    }
}
