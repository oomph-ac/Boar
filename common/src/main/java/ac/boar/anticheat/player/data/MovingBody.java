package ac.boar.anticheat.player.data;

import ac.boar.anticheat.data.input.ClientClaim;
import ac.boar.anticheat.util.math.Vec3;

// A body Boar moves and checks against what the client sent.
public interface MovingBody {
    Vec3 position();

    Vec3 prevPosition();

    void setPosition(Vec3 position, boolean prev);

    // Sets the position alone and leaves the box where it was.
    void setRawPosition(Vec3 position);

    Vec3 velocity();

    void setVelocity(Vec3 velocity);

    // The position as the client holds it and sends it.
    Vec3 nativePosition();

    float nativeOriginY();

    void setNativeOriginY(float y);

    // The distance from this body's feet to the Y the client sends.
    float yOffset();

    ClientClaim claim();

    ClientClaim prevClaim();

    boolean hasHorizontalCollision();

    void setHorizontalCollision(boolean x, boolean z);

    boolean hasVerticalCollision();

    void setVerticalCollision(boolean collided);
}
