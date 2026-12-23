package ac.boar.anticheat.player.data;

import ac.boar.anticheat.entity.component.StateVectorComponent;
import ac.boar.anticheat.util.math.Vec3;

// The body of a vehicle, on the vehicle's own entity.
public final class VehicleBody implements MovingBody {
    private final VehicleData vehicle;
    private final StateVectorComponent stateVector;
    // The Y the client holds and sends, with the vehicle's Y offset.
    private float nativeOriginY;

    public VehicleBody(final VehicleData vehicle) {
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

    // Starts the simulation of this body here, with no earlier move.
    public void start(final Vec3 position, final Vec3 velocity) {
        this.vehicle.boarSimulatesRide = true;
        this.setPosition(position, false);
        this.stateVector.prevPosition = position.clone();
        this.stateVector.velocity = velocity;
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

    public Snapshot snapshot() {
        return new Snapshot(this.stateVector.copy(), this.nativeOriginY);
    }

    // The same snapshot can be put back more than once.
    public void restore(final Snapshot snapshot) {
        this.stateVector.copyFrom(snapshot.stateVector);
        this.nativeOriginY = snapshot.nativeOriginY;
    }

    public record Snapshot(StateVectorComponent stateVector, float nativeOriginY) {}
}
