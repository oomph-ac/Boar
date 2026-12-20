package ac.boar.anticheat.player.data;

import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.entity.component.HorizontalCollisionFlagComponent;
import ac.boar.anticheat.entity.component.VerticalCollisionFlagComponent;
import ac.boar.anticheat.player.BoarPlayer;
import ac.boar.anticheat.util.math.Vec3;

public final class PlayerBody implements MovingBody {
    private final BoarPlayer player;

    public PlayerBody(final BoarPlayer player) {
        this.player = player;
    }

    @Override
    public Vec3 position() {
        return this.player.stateVector.position;
    }

    @Override
    public void setPosition(final Vec3 position, final boolean prev) {
        this.player.setPos(position, prev);
    }

    @Override
    public Vec3 velocity() {
        return this.player.stateVector.velocity;
    }

    @Override
    public void setVelocity(final Vec3 velocity) {
        this.player.stateVector.velocity = velocity;
    }

    @Override
    public Vec3 nativePosition() {
        return this.player.nativePosition();
    }

    @Override
    public void setNativeOriginY(final float y) {
        this.player.nativeOriginY = y;
    }

    @Override
    public ClientClaim claim() {
        return this.player.claim;
    }

    @Override
    public boolean hasHorizontalCollision() {
        return this.player.entityContext.hasComponent(HorizontalCollisionFlagComponent.TYPE);
    }

    @Override
    public boolean hasVerticalCollision() {
        return this.player.entityContext.hasComponent(VerticalCollisionFlagComponent.TYPE);
    }
}
