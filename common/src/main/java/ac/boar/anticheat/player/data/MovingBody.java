package ac.boar.anticheat.player.data;

import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.util.math.Vec3;

// A body Boar moves and checks against what the client sent.
public interface MovingBody {
    Vec3 position();

    void setPosition(Vec3 position, boolean prev);

    Vec3 velocity();

    void setVelocity(Vec3 velocity);

    // The position as the client holds it and sends it.
    Vec3 nativePosition();

    void setNativeOriginY(float y);

    ClientClaim claim();

    boolean hasHorizontalCollision();

    boolean hasVerticalCollision();
}
