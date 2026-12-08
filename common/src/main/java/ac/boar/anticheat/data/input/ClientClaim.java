package ac.boar.anticheat.data.input;

import ac.boar.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector2f;

// The result of its tick that the client reports in PlayerAuthInput: its feet position, the origin Y of the packet, its delta, its move vector after its own slowdowns, and its collision flags.
// No client class matches this one: the client sends these values in the packet and keeps no record of them.
public record ClientClaim(Vec3 position, float nativeOriginY, Vec3 delta, Vector2f motion, boolean horizontalCollision, boolean verticalCollision) {
    public static final ClientClaim NONE = new ClientClaim(Vec3.ZERO, 0, Vec3.ZERO, Vector2f.ZERO, false, false);

    public ClientClaim withPosition(final Vec3 position) {
        return new ClientClaim(position, this.nativeOriginY, this.delta, this.motion, this.horizontalCollision, this.verticalCollision);
    }

    public ClientClaim withPosition(final Vec3 position, final float nativeOriginY) {
        return new ClientClaim(position, nativeOriginY, this.delta, this.motion, this.horizontalCollision, this.verticalCollision);
    }

    public ClientClaim copy() {
        return new ClientClaim(this.position.clone(), this.nativeOriginY, this.delta.clone(), this.motion, this.horizontalCollision, this.verticalCollision);
    }
}
