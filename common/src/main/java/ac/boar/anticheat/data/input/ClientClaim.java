package ac.boar.anticheat.data.input;

import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector2f;

// The result of its tick that the client reports in PlayerAuthInput. The feet position, the origin Y of the packet and the delta are those of the vehicle it drives when vehicle is true, else its own player's, and the feet height is Boar's when it gives the same origin Y. The move vector, after its own slowdowns, and the collision flags are always its player's.
// No client class matches this one: the client sends these values in the packet and keeps no record of them.
public record ClientClaim(boolean vehicle, Vec3 position, float nativeOriginY, Vec3 delta, Vector2f motion, boolean horizontalCollision, boolean verticalCollision) {
    public static final ClientClaim NONE = new ClientClaim(false, Vec3.ZERO, 0, Vec3.ZERO, Vector2f.ZERO, false, false);

    public ClientClaim withPosition(final Vec3 position) {
        return new ClientClaim(false, position, this.nativeOriginY, this.delta, this.motion, this.horizontalCollision, this.verticalCollision);
    }

    public ClientClaim withPosition(final Vec3 position, final float nativeOriginY) {
        return new ClientClaim(false, position, nativeOriginY, this.delta, this.motion, this.horizontalCollision, this.verticalCollision);
    }

    public ClientClaim copy() {
        return new ClientClaim(this.vehicle, this.position.clone(), this.nativeOriginY, this.delta.clone(), this.motion, this.horizontalCollision, this.verticalCollision);
    }
}
