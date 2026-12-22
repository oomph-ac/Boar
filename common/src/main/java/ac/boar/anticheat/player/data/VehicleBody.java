package ac.boar.anticheat.player.data;

import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.entity.EntityContext;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.StateVectorComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;

// The body of a vehicle, on the vehicle's own entity.
public final class VehicleBody implements MovingBody {
    private final BoarPlayer player;
    private final VehicleData vehicle;
    private final StateVectorComponent stateVector;
    private final HorizontalCollisionFlagComponent horizontalCollisionFlag = new HorizontalCollisionFlagComponent();
    // The Y the client holds and sends, with the vehicle's Y offset.
    private float nativeOriginY;

    public VehicleBody(final BoarPlayer player, final VehicleData vehicle) {
        this.player = player;
        this.vehicle = vehicle;
        this.stateVector = vehicle.entity.addComponent(StateVectorComponent.TYPE, new StateVectorComponent());
    }

    @Override
    public Vec3 position() {
        return this.stateVector.position;
    }

    @Override
    public Vec3 prevPosition() {
        return this.stateVector.prevPosition;
    }

    public void setPosition(final Vec3 position) {
        this.setPosition(position, true);
    }

    @Override
    public void setPosition(final Vec3 position, final boolean prev) {
        if (prev) {
            this.stateVector.prevPosition = this.stateVector.position.clone();
        }
        this.stateVector.position = position;
        this.nativeOriginY = this.yOffset() + position.y;
    }

    @Override
    public void setRawPosition(final Vec3 position) {
        this.stateVector.position = position;
    }

    @Override
    public Vec3 velocity() {
        return this.stateVector.velocity;
    }

    @Override
    public void setVelocity(final Vec3 velocity) {
        this.stateVector.velocity = velocity;
    }

    @Override
    public float nativeOriginY() {
        return this.nativeOriginY;
    }

    @Override
    public void setNativeOriginY(final float y) {
        this.nativeOriginY = y;
    }

    @Override
    public Vec3 nativePosition() {
        return new Vec3(this.position().x, this.nativeOriginY(), this.position().z);
    }

    @Override
    public float yOffset() {
        return this.vehicle.bodyYOffset();
    }

    // What the client sent in its last input, in that input's form: the rider's feet, not this body's, for an input without IN_CLIENT_PREDICTED_IN_VEHICLE.
    @Override
    public ClientClaim claim() {
        return this.player.claim;
    }

    @Override
    public ClientClaim prevClaim() {
        return this.player.prevClaim;
    }

    @Override
    public boolean hasHorizontalCollision() {
        return this.vehicle.entity.hasComponent(HorizontalCollisionFlagComponent.TYPE);
    }

    @Override
    public void setHorizontalCollision(final boolean x, final boolean z) {
        HorizontalCollisionFlagComponent.set(this.vehicle.entity, this.horizontalCollisionFlag, x, z);
    }

    @Override
    public boolean hasVerticalCollision() {
        return this.vehicle.entity.hasComponent(VerticalCollisionFlagComponent.TYPE);
    }

    @Override
    public void setVerticalCollision(final boolean collided) {
        this.vehicle.entity.addOrRemoveComponent(VerticalCollisionFlagComponent.TYPE, collided);
    }

    public Snapshot snapshot() {
        return Snapshot.of(this.vehicle.entity, this.nativeOriginY);
    }

    // The same snapshot can be put back more than once.
    public void restore(final Snapshot snapshot) {
        this.stateVector.copyFrom(snapshot.stateVector);
        this.nativeOriginY = snapshot.nativeOriginY;
        this.setHorizontalCollision(snapshot.horizontalCollisionX, snapshot.horizontalCollisionZ);
        this.setVerticalCollision(snapshot.verticalCollision);
    }

    void takeFromPlayer() {
        this.restore(Snapshot.of(this.player.entityContext, this.player.nativeOriginY));
    }

    void giveToPlayer() {
        final Snapshot snapshot = this.snapshot();
        this.player.stateVector.copyFrom(snapshot.stateVector);
        this.player.nativeOriginY = snapshot.nativeOriginY;
        this.player.setHorizontalCollision(snapshot.horizontalCollisionX, snapshot.horizontalCollisionZ);
        this.player.entityContext.addOrRemoveComponent(VerticalCollisionFlagComponent.TYPE, snapshot.verticalCollision);
    }

    public record Snapshot(StateVectorComponent stateVector, float nativeOriginY, boolean horizontalCollisionX, boolean horizontalCollisionZ, boolean verticalCollision) {
        private static Snapshot of(final EntityContext entity, final float nativeOriginY) {
            final HorizontalCollisionFlagComponent horizontalCollision = entity.tryGetComponent(HorizontalCollisionFlagComponent.TYPE);
            return new Snapshot(entity.getComponent(StateVectorComponent.TYPE).copy(), nativeOriginY, horizontalCollision != null && horizontalCollision.x, horizontalCollision != null && horizontalCollision.z, entity.hasComponent(VerticalCollisionFlagComponent.TYPE));
        }
    }
}
