package com.hookshot.grapple;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Server-independent rope math. All values are in blocks and blocks per tick.
 */
public final class RopePhysics {

    /** Vanilla living-entity gravity per tick. */
    public static final double GRAVITY = 0.08;
    /** Vanilla vertical air drag per tick. */
    public static final double VERTICAL_DRAG = 0.98;
    /** Largest velocity change a single rope correction may apply per tick. */
    public static final double MAX_CORRECTION = 1.0;
    private static final double REEL_STOP_DISTANCE = 0.05;
    private static final double AIR_STEERING_SPEED = 0.30;
    /** How much of the sideways motion a reel turns toward its goal each tick. */
    private static final double REEL_TURN_RATE = 0.25;
    /** Part of the reel's speed always goes toward the anchor, so every reel closes in. */
    private static final double MAX_SIDEWAYS_SHARE = 0.95;

    private RopePhysics() {
    }

    /** Applies one tick of gravity plus the given horizontal drag. */
    public static void applyGravityAndDrag(Vector velocity, double airDrag) {
        velocity.setX(velocity.getX() * airDrag);
        velocity.setY((velocity.getY() - GRAVITY) * VERTICAL_DRAG);
        velocity.setZ(velocity.getZ() * airDrag);
    }

    /**
     * Keeps a point within {@code length} of {@code anchor}. If moving by {@code velocity}
     * would overstretch the rope, the predicted position is projected back onto the rope
     * sphere and the velocity is adjusted to reach it. Motion around the anchor is kept,
     * which is what produces a pendulum swing.
     *
     * @return true when the rope was taut and changed the velocity
     */
    public static boolean constrain(Vector position, Vector anchor, double length, Vector velocity,
                                    double maxCorrection) {
        Vector offset = position.clone().add(velocity).subtract(anchor);
        double distance = offset.length();
        if (distance <= length || distance < 1.0E-6) {
            return false;
        }
        Vector corrected = anchor.clone().add(offset.multiply(length / distance));
        Vector delta = corrected.subtract(position).subtract(velocity);
        double deltaLength = delta.length();
        if (deltaLength > maxCorrection) {
            delta.multiply(maxCorrection / deltaLength);
        }
        velocity.add(delta);
        return true;
    }

    /** Displacement toward an anchor, stopping at the minimum rope length. */
    static Vector reelDisplacement(Vector position, Vector anchor, double minLength) {
        Vector offset = anchor.clone().subtract(position);
        double distance = offset.length();
        return distance <= minLength ? offset.zero() : offset.multiply(1.0 - minLength / distance);
    }

    /**
     * One tick of gas thrust toward the average anchor displacement. The reel adds speed up to
     * {@code reelSpeed} and never takes any away: a faster swing keeps its speed and is bent
     * toward the anchor. Only motion away from the anchor is dropped. Near the anchor the
     * whole motion brakes, so the player arrives without hitting the wall.
     *
     * @param steering the movement keys; pressing across the rope curves the path around the anchor
     * @param orbit    largest share of the speed that may go sideways while steering (0-1)
     */
    static Vector reelVelocity(Vector displacement, Vector currentVelocity, Vector steering,
                               double reelSpeed, double acceleration, double orbit) {
        double distance = displacement.length();
        if (distance <= REEL_STOP_DISTANCE) {
            return new Vector();
        }

        Vector direction = displacement.clone().multiply(1.0 / distance);
        double radial = currentVelocity.dot(direction);
        Vector sideways = currentVelocity.clone().subtract(direction.clone().multiply(radial));
        double speed = Math.hypot(Math.max(0.0, radial), sideways.length());
        if (speed < reelSpeed) {
            speed = acceleration > 0.0 ? Math.min(reelSpeed, speed + acceleration) : reelSpeed;
        }
        // Cover at most half the remaining distance per tick, even when starting from a fast swing.
        speed = Math.min(speed, distance * 0.5);

        Vector orbiting = new Vector();
        double steeringLength = steering.length();
        if (steeringLength > 0.0) {
            orbiting = steering.clone().subtract(direction.clone().multiply(steering.dot(direction)))
                    .multiply(orbit * speed / steeringLength);
        }
        sideways.add(orbiting.subtract(sideways).multiply(REEL_TURN_RATE));
        clampSpeed(sideways, speed * MAX_SIDEWAYS_SHARE);
        double forward = Math.sqrt(Math.max(0.0, speed * speed - sideways.lengthSquared()));
        return direction.multiply(forward).add(sideways);
    }

    /** Unit vector to the right of a player with the given yaw. */
    static Vector right(float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
    }

    /** Turns a unit look direction sideways by {@code degrees}; positive is to the player's right. */
    static Vector spread(Vector look, float yawDegrees, double degrees) {
        double angle = Math.toRadians(degrees);
        return look.clone().multiply(Math.cos(angle)).add(right(yawDegrees).multiply(Math.sin(angle)));
    }

    /**
     * Velocity after pushing off a wall. Speed along the wall is kept and speed into it is lost.
     * The push goes away from the wall, bent toward where the player looks.
     *
     * @param normal horizontal unit vector pointing away from the wall
     */
    static Vector wallKick(Vector velocity, Vector normal, Vector look, double power, double lift) {
        Vector push = new Vector(look.getX(), 0, look.getZ());
        push.subtract(normal.clone().multiply(Math.min(0.0, push.dot(normal)))).add(normal);
        push.normalize().multiply(power);

        Vector result = velocity.clone();
        result.subtract(normal.clone().multiply(Math.min(0.0, result.dot(normal)))).add(push);
        return result.setY(Math.max(velocity.getY(), lift));
    }

    /**
     * Converts movement keys into a horizontal acceleration relative to the player's yaw.
     * Minecraft yaw 0 faces +Z (south) and yaw 90 faces -X (west).
     */
    public static Vector steering(boolean forward, boolean backward, boolean left, boolean right,
                                  float yawDegrees, double acceleration) {
        double forwardAmount = (forward ? 1 : 0) - (backward ? 1 : 0);
        double rightAmount = (right ? 1 : 0) - (left ? 1 : 0);
        if (forwardAmount == 0 && rightAmount == 0) {
            return new Vector();
        }
        double yaw = Math.toRadians(yawDegrees);
        double sin = Math.sin(yaw);
        double cos = Math.cos(yaw);
        Vector forwardDir = new Vector(-sin, 0, cos);
        Vector rightDir = new Vector(-cos, 0, -sin);
        Vector result = forwardDir.multiply(forwardAmount).add(rightDir.multiply(rightAmount));
        return result.normalize().multiply(acceleration);
    }

    /** Applies horizontal steering, limiting speed gained from the keys to near sprint speed. */
    static void applyAirSteering(Vector velocity, Vector steering) {
        if (steering.lengthSquared() == 0.0) {
            return;
        }

        Vector horizontal = new Vector(velocity.getX(), 0.0, velocity.getZ());
        // At higher speeds the keys can turn or brake the player's existing momentum.
        double speedLimit = Math.max(horizontal.length(), AIR_STEERING_SPEED);
        clampSpeed(horizontal.add(steering), speedLimit);
        velocity.setX(horizontal.getX()).setZ(horizontal.getZ());
    }

    /**
     * Velocity after a gas burst toward {@code direction} (a unit vector). Speed already heading
     * that way is kept; the rest of the motion (sideways, backward, falling) is cancelled by
     * {@code redirect}: 1 cancels it fully, so a burst can overcome a hard swing, and 0 keeps it,
     * which simply adds the burst on top of the current velocity.
     */
    public static Vector burst(Vector velocity, Vector direction, double power, double redirect) {
        Vector along = direction.clone().multiply(Math.max(0.0, velocity.dot(direction)));
        Vector rest = velocity.clone().subtract(along).multiply(1.0 - redirect);
        return along.add(rest).add(direction.clone().multiply(power));
    }

    /** Whether a target box comes within {@code radius} of the path from {@code from} to {@code to}. */
    static boolean pathTouches(BoundingBox target, Vector from, Vector to, double radius) {
        BoundingBox reach = target.clone().expand(radius);
        if (reach.contains(from) || reach.contains(to)) {
            return true;
        }
        Vector path = to.clone().subtract(from);
        double length = path.length();
        return length > 1.0E-6 && reach.rayTrace(from, path, length) != null;
    }

    /** Scales the vector down to {@code maxSpeed} if it is faster. */
    public static void clampSpeed(Vector velocity, double maxSpeed) {
        double speedSquared = velocity.lengthSquared();
        if (speedSquared > maxSpeed * maxSpeed) {
            velocity.multiply(maxSpeed / Math.sqrt(speedSquared));
        }
    }

    /** Unit vector from {@code from} to {@code to}, or zero when they coincide. */
    public static Vector direction(Vector from, Vector to) {
        Vector dir = to.clone().subtract(from);
        double length = dir.length();
        return length < 1.0E-6 ? new Vector() : dir.multiply(1.0 / length);
    }
}
