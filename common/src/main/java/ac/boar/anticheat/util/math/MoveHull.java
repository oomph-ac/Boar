package ac.boar.anticheat.util.math;

import java.util.List;

/**
 * An actor's box anywhere in the convex hull of some of its places. A client that only blends its shown position towards targets among those places
 * shows the box inside it.
 * <p>
 * A distance is measured with Frank-Wolfe steps, and only a plane that no point of the hull is past counts, so it is never more than the true distance.
 */
public final class MoveHull {
    private static final int MAX_STEPS = 64;

    private final List<float[]> places;
    // The box around a place: x and z within halfWidth, y from place + below to place + above.
    private final float halfWidth, below, above;

    public MoveHull(final List<float[]> places, final float halfWidth, final float below, final float above) {
        this.places = places;
        this.halfWidth = halfWidth;
        this.below = below;
        this.above = above;
    }

    // A distance from the eye that the hull, every box grown by grow, is at least. The steps stop once it is past reach, or once the hull may be
    // within reach; then the result is at most reach.
    public float distanceAtLeast(final Vec3 eye, final float reach, final float grow) {
        final double qx = eye.x, qy = eye.y, qz = eye.z;
        final double width = this.halfWidth + grow, low = this.below - grow, high = this.above + grow;
        final float[] first = this.places.getFirst();
        double x = Math.clamp(qx, first[0] - width, first[0] + width);
        double y = Math.clamp(qy, first[1] + low, first[1] + high);
        double z = Math.clamp(qz, first[2] - width, first[2] + width);
        double best = 0;
        for (int step = 0; step < MAX_STEPS; step++) {
            final double gx = x - qx, gy = y - qy, gz = z - qz;
            final double length = Math.sqrt(gx * gx + gy * gy + gz * gz);
            if (length <= reach) {
                return (float) Math.min(best, reach);
            }
            // The plane through x that faces the eye. Every point of the hull lies at most support along its normal.
            final double nx = -gx / length, ny = -gy / length, nz = -gz / length;
            best = Math.max(best, nx * qx + ny * qy + nz * qz - this.support(nx, ny, nz, width, low, high));
            if (best > reach) {
                return (float) best;
            }
            // The hull point furthest along -g, then the closest point to the eye on the way to it.
            double lowest = Double.MAX_VALUE;
            float[] corner = first;
            for (final float[] place : this.places) {
                final double along = gx * place[0] + gy * place[1] + gz * place[2];
                if (along < lowest) {
                    lowest = along;
                    corner = place;
                }
            }
            final double dx = corner[0] + (gx > 0 ? -width : width) - x;
            final double dy = corner[1] + (gy > 0 ? low : high) - y;
            final double dz = corner[2] + (gz > 0 ? -width : width) - z;
            final double gap = -(gx * dx + gy * dy + gz * dz);
            final double span = dx * dx + dy * dy + dz * dz;
            if (gap <= 1.0E-9 || span == 0) {
                break;
            }
            final double t = Math.min(1.0, gap / span);
            x += t * dx;
            y += t * dy;
            z += t * dz;
        }
        return (float) best;
    }

    private double support(final double nx, final double ny, final double nz, final double width, final double low, final double high) {
        double most = -Double.MAX_VALUE;
        for (final float[] place : this.places) {
            most = Math.max(most, nx * place[0] + ny * place[1] + nz * place[2]);
        }
        return most + width * (Math.abs(nx) + Math.abs(nz)) + Math.max(ny * low, ny * high);
    }
}
