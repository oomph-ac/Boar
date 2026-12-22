package ac.boar.anticheat.player.data;

import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.StateVectorComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;

// The body of a vehicle.
public final class VehicleBody implements MovingBody {
    private final BoarPlayer player;
    private final VehicleData vehicle;

    public VehicleBody(final BoarPlayer player, final VehicleData vehicle) {
        this.player = player;
        this.vehicle = vehicle;
    }

    @Override
    public Vec3 position() {
        return this.player.stateVector.position;
    }

    @Override
    public Vec3 prevPosition() {
        return this.player.stateVector.prevPosition;
    }

    public void setPosition(final Vec3 position) {
        this.player.setPos(position);
    }

    @Override
    public void setPosition(final Vec3 position, final boolean prev) {
        this.player.setPos(position, prev);
    }

    @Override
    public void setRawPosition(final Vec3 position) {
        this.player.stateVector.position = position;
    }

    @Override
    public Vec3 velocity() {
        return this.player.stateVector.velocity;
    }

    @Override
    public void setVelocity(final Vec3 velocity) {
        this.player.stateVector.velocity = velocity;
    }

    // The Y the client holds and sends, with the vehicle's Y offset.
    @Override
    public float nativeOriginY() {
        return this.player.nativeOriginY;
    }

    @Override
    public void setNativeOriginY(final float y) {
        this.player.nativeOriginY = y;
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
        return this.player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE);
    }

    @Override
    public void setHorizontalCollision(final boolean x, final boolean z) {
        this.player.setHorizontalCollision(x, z);
    }

    @Override
    public boolean hasVerticalCollision() {
        return this.player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE);
    }

    @Override
    public void setVerticalCollision(final boolean collided) {
        this.player.entityContext.addOrRemoveComponent(VerticalCollisionFlagComponent.TYPE, collided);
    }

    public Snapshot snapshot() {
        final HorizontalCollisionFlagComponent horizontalCollision = this.player.entityContext.tryGetComponent(HorizontalCollisionFlagComponent.TYPE);
        return new Snapshot(this.player.stateVector.copy(), this.nativeOriginY(), horizontalCollision != null && horizontalCollision.x, horizontalCollision != null && horizontalCollision.z, this.hasVerticalCollision());
    }

    // The same snapshot can be put back more than once.
    public void restore(final Snapshot snapshot) {
        this.player.stateVector.copyFrom(snapshot.stateVector);
        this.setNativeOriginY(snapshot.nativeOriginY);
        this.setHorizontalCollision(snapshot.horizontalCollisionX, snapshot.horizontalCollisionZ);
        this.setVerticalCollision(snapshot.verticalCollision);
    }

    public record Snapshot(StateVectorComponent stateVector, float nativeOriginY, boolean horizontalCollisionX, boolean horizontalCollisionZ, boolean verticalCollision) {}
}
