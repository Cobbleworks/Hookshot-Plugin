package com.hookshot.grapple;

import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RopePhysicsTest {

    private static final double EPS = 1.0E-9;

    @Test
    void tautRopeHoldsAHangingPlayerAgainstGravity() {
        Vector anchor = new Vector(0, 10, 0);
        Vector position = new Vector(0, 0, 0);
        Vector velocity = new Vector(0, -RopePhysics.GRAVITY, 0);

        assertTrue(RopePhysics.constrain(position, anchor, 10.0, velocity, RopePhysics.MAX_CORRECTION));
        assertEquals(0.0, velocity.length(), EPS);
    }

    @Test
    void slackRopeLeavesVelocityUntouched() {
        Vector velocity = new Vector(0.3, -0.5, 0.1);

        assertFalse(RopePhysics.constrain(new Vector(0, 0, 0), new Vector(0, 10, 0), 20.0, velocity, 1.0));
        assertEquals(new Vector(0.3, -0.5, 0.1), velocity);
    }

    @Test
    void sidewaysMotionAtTheBottomSwingsUpward() {
        Vector anchor = new Vector(0, 10, 0);
        Vector position = new Vector(0, 0, 0);
        Vector velocity = new Vector(1, 0, 0);

        RopePhysics.constrain(position, anchor, 10.0, velocity, RopePhysics.MAX_CORRECTION);

        assertTrue(velocity.getY() > 0, "swing should curve upward around the anchor");
        assertTrue(velocity.length() > 0.99, "a swing should keep almost all of its speed");
        assertEquals(10.0, position.clone().add(velocity).distance(anchor), 1.0E-6);
    }

    @Test
    void correctionIsCapped() {
        Vector anchor = new Vector(0, 0, 0);
        Vector position = new Vector(30, 0, 0);
        Vector velocity = new Vector();

        RopePhysics.constrain(position, anchor, 10.0, velocity, 0.5);

        assertEquals(0.5, velocity.length(), EPS);
        assertTrue(velocity.getX() < 0, "correction pulls toward the anchor");
    }

    @Test
    void fastReelArrivalSlowsToAStopOutsideTheMinimumLength() {
        Vector anchor = new Vector(0, 10, 0);
        Vector position = new Vector(0, 8, 0);
        Vector velocity = new Vector(0, 3, 0);
        Vector steering = new Vector(0.04, 0, 0);
        double minLength = 1.5;

        for (int tick = 0; tick < 10; tick++) {
            double distance = position.distance(anchor);
            Vector remaining = RopePhysics.reelDisplacement(position, anchor, minLength);
            Vector nextVelocity = RopePhysics.reelVelocity(remaining, velocity, steering, 0.8, 0.3, 0.85);
            assertTrue(nextVelocity.length() <= velocity.length() + EPS);
            position.add(nextVelocity);
            assertTrue(position.distance(anchor) >= minLength);
            assertTrue(position.distance(anchor) <= distance);
            velocity = nextVelocity;
        }

        assertEquals(0.0, velocity.length(), EPS);
        assertTrue(position.distance(anchor) <= minLength + 0.05);
    }

    @Test
    void reelBuildsSpeedTowardTheAnchorWithoutCarryingAwaywardMomentum() {
        Vector remaining = new Vector(10, 0, 0);
        Vector velocity = new Vector(-3, 0, 0);

        for (double expectedSpeed : new double[]{0.3, 0.6, 0.8, 0.8}) {
            velocity = RopePhysics.reelVelocity(remaining, velocity, new Vector(), 0.8, 0.3, 0.85);
            assertEquals(expectedSpeed, velocity.getX(), EPS);
        }
    }

    @Test
    void oppositeAnchorsCanSettleBetweenThemEvenWhenBothAreOutOfReach() {
        Vector position = new Vector(1, 0, 0);
        Vector left = new Vector(-5, 0, 0);
        Vector right = new Vector(5, 0, 0);
        Vector velocity = new Vector();

        for (int tick = 0; tick < 10; tick++) {
            Vector remaining = RopePhysics.reelDisplacement(position, left, 1.5)
                    .add(RopePhysics.reelDisplacement(position, right, 1.5)).multiply(0.5);
            velocity = RopePhysics.reelVelocity(remaining, velocity, new Vector(), 0.8, 0.3, 0.85);
            position.add(velocity);
        }

        assertEquals(0.0, velocity.length(), EPS);
        assertTrue(position.length() <= 0.05);
    }

    @Test
    void steeringFollowsMinecraftYaw() {
        // yaw 0 faces +Z (south); right-hand side is -X (west)
        Vector forward = RopePhysics.steering(true, false, false, false, 0f, 1.0);
        assertEquals(0.0, forward.getX(), EPS);
        assertEquals(1.0, forward.getZ(), EPS);

        Vector right = RopePhysics.steering(false, false, false, true, 0f, 1.0);
        assertEquals(-1.0, right.getX(), EPS);
        assertEquals(0.0, right.getZ(), EPS);

        // yaw 90 faces -X (west)
        Vector west = RopePhysics.steering(true, false, false, false, 90f, 1.0);
        assertEquals(-1.0, west.getX(), EPS);
        assertEquals(0.0, west.getZ(), 1.0E-9);
    }

    @Test
    void diagonalSteeringIsNotFaster() {
        Vector diagonal = RopePhysics.steering(true, false, true, false, 37f, 0.04);
        assertEquals(0.04, diagonal.length(), EPS);
        assertEquals(0.0, diagonal.getY(), EPS);
    }

    @Test
    void opposingKeysCancel() {
        assertEquals(0.0, RopePhysics.steering(true, true, true, true, 12f, 1.0).length(), EPS);
    }

    @Test
    void holdingForwardAfterReleaseDoesNotBuildSpeed() {
        Vector velocity = new Vector(0, 0.4, 0.8);
        Vector forward = RopePhysics.steering(true, false, false, false, 0f, 0.25);
        double airDrag = 0.995;

        for (int tick = 0; tick < 40; tick++) {
            RopePhysics.applyGravityAndDrag(velocity, airDrag);
            RopePhysics.applyAirSteering(velocity, forward);
        }

        assertEquals(0.8 * Math.pow(airDrag, 40), velocity.getZ(), EPS);
    }

    @Test
    void sidewaysAirSteeringTurnsMomentumAtConstantSpeed() {
        Vector velocity = new Vector(0, -0.6, 0.8);
        Vector right = RopePhysics.steering(false, false, false, true, 0f, 0.04);

        for (int tick = 0; tick < 20; tick++) {
            RopePhysics.applyAirSteering(velocity, right);
        }

        assertTrue(velocity.getX() < -0.5);
        assertEquals(0.8, Math.hypot(velocity.getX(), velocity.getZ()), EPS);
        assertEquals(-0.6, velocity.getY(), EPS);
    }

    @Test
    void lowSpeedAirControlIsCappedAndCanReverseDirection() {
        Vector velocity = new Vector();
        Vector forward = new Vector(0, 0, 0.2);
        RopePhysics.applyAirSteering(velocity, forward);
        RopePhysics.applyAirSteering(velocity, forward);
        assertEquals(0.3, velocity.getZ(), EPS);

        Vector backward = new Vector(0, 0, -0.2);
        RopePhysics.applyAirSteering(velocity, backward);
        assertEquals(0.1, velocity.getZ(), EPS);
        RopePhysics.applyAirSteering(velocity, backward);
        assertEquals(-0.1, velocity.getZ(), EPS);
    }

    @Test
    void clampSpeedOnlyReducesFastVectors() {
        Vector fast = new Vector(3, 4, 0);
        RopePhysics.clampSpeed(fast, 2.5);
        assertEquals(2.5, fast.length(), EPS);

        Vector slow = new Vector(0.1, 0, 0);
        RopePhysics.clampSpeed(slow, 2.5);
        assertEquals(0.1, slow.length(), EPS);
    }

    @Test
    void gravityAndDragMatchVanillaVertically() {
        Vector velocity = new Vector(1, 0, 1);
        RopePhysics.applyGravityAndDrag(velocity, 0.99);
        assertEquals(0.99, velocity.getX(), EPS);
        assertEquals(-RopePhysics.GRAVITY * RopePhysics.VERTICAL_DRAG, velocity.getY(), EPS);
    }

    @Test
    void directionIsZeroForCoincidentPoints() {
        assertEquals(0.0, RopePhysics.direction(new Vector(1, 2, 3), new Vector(1, 2, 3)).length(), EPS);
        assertEquals(1.0, RopePhysics.direction(new Vector(), new Vector(0, 5, 0)).length(), EPS);
    }

    @Test
    void fullRedirectBurstOverpowersASwingGoingTheOtherWay() {
        Vector swing = new Vector(-2.5, -0.4, 0.8);
        Vector look = new Vector(1, 0, 0);

        Vector result = RopePhysics.burst(swing, look, 1.1, 1.0);

        assertEquals(new Vector(1.1, 0, 0), result);
    }

    @Test
    void burstKeepsSpeedAlreadyHeadingWhereYouLook() {
        Vector flying = new Vector(2.0, 0, 0.5);
        Vector look = new Vector(1, 0, 0);

        Vector result = RopePhysics.burst(flying, look, 1.1, 1.0);

        assertEquals(3.1, result.getX(), EPS);
        assertEquals(0.0, result.getZ(), EPS);
    }

    @Test
    void zeroRedirectBurstAddsOnTopLikeBefore() {
        Vector velocity = new Vector(-2.5, -0.4, 0.8);
        Vector look = new Vector(0, 1, 0);

        Vector result = RopePhysics.burst(velocity, look, 1.1, 0.0);

        assertEquals(-2.5, result.getX(), EPS);
        assertEquals(0.7, result.getY(), EPS);
        assertEquals(0.8, result.getZ(), EPS);
    }

    @Test
    void reelKeepsAFastSwingsSpeedAndBendsItTowardTheAnchor() {
        Vector position = new Vector(0, 0, 0);
        Vector anchor = new Vector(0, 0, 30);
        Vector velocity = new Vector(2.0, 0, 0);

        for (int tick = 0; tick < 10; tick++) {
            Vector remaining = RopePhysics.reelDisplacement(position, anchor, 1.5);
            velocity = RopePhysics.reelVelocity(remaining, velocity, new Vector(), 1.2, 0.3, 0.85);
            assertEquals(2.0, velocity.length(), 1.0E-6);
            position.add(velocity);
        }

        assertTrue(velocity.dot(RopePhysics.direction(position, anchor)) > 1.7, "most speed should head for the anchor");
    }

    @Test
    void steeringAcrossTheRopeCurvesBehindTheTargetAndStillArrives() {
        Vector anchor = new Vector(0, 0, 0);
        Vector position = new Vector(0, 0, -20);
        Vector velocity = new Vector();
        double turned = 0.0;
        int ticks = 0;

        while (position.length() > 1.6 && ticks++ < 200) {
            Vector before = position.clone();
            Vector toAnchor = RopePhysics.direction(position, anchor);
            Vector right = new Vector(-toAnchor.getZ(), 0, toAnchor.getX()).multiply(0.04);
            velocity = RopePhysics.reelVelocity(RopePhysics.reelDisplacement(position, anchor, 1.5), velocity,
                    right, 1.2, 0.3, 0.85);
            position.add(velocity);
            if (position.length() > 3.0) {
                turned += before.angle(position);
            }
        }

        assertTrue(ticks < 200, "an orbit has to close in on the anchor");
        assertTrue(Math.toDegrees(turned) > 120.0, "turned only " + Math.toDegrees(turned) + " degrees");
    }

    @Test
    void zeroOrbitReelsStraight() {
        Vector velocity = RopePhysics.reelVelocity(new Vector(0, 0, 20), new Vector(), new Vector(0.04, 0, 0),
                1.2, 0.3, 0.0);
        assertEquals(0.0, velocity.getX(), EPS);
        assertEquals(0.3, velocity.getZ(), EPS);
    }

    @Test
    void spreadTurnsTowardThePlayersRight() {
        // yaw 0 faces +Z; the player's right is -X
        Vector right = RopePhysics.spread(new Vector(0, 0, 1), 0f, 30.0);
        assertEquals(-0.5, right.getX(), EPS);
        assertEquals(1.0, right.length(), EPS);
        assertEquals(0.5, RopePhysics.spread(new Vector(0, 0, 1), 0f, -30.0).getX(), EPS);
    }

    @Test
    void wallKickPushesOffAndKeepsSpeedAlongTheWall() {
        Vector awayFromWall = new Vector(-1, 0, 0);
        Vector lookIntoWall = new Vector(1, 0, 0);

        Vector result = RopePhysics.wallKick(new Vector(0.9, -0.5, 1.2), awayFromWall, lookIntoWall, 0.8, 0.5);

        assertEquals(-0.8, result.getX(), EPS);
        assertEquals(0.5, result.getY(), EPS);
        assertEquals(1.2, result.getZ(), EPS);
    }

    @Test
    void wallKickBendsTowardTheLookAndKeepsAFastClimb() {
        Vector result = RopePhysics.wallKick(new Vector(0, 1.4, 0), new Vector(-1, 0, 0), new Vector(0, 0, 1), 0.8, 0.5);

        assertTrue(result.getX() < -0.5);
        assertTrue(result.getZ() > 0.5);
        assertEquals(0.8, Math.hypot(result.getX(), result.getZ()), EPS);
        assertEquals(1.4, result.getY(), EPS);
    }

    @Test
    void spinHitsWhatThePathPassesButNotWhatItMisses() {
        Vector from = new Vector(0, 1, 0);
        Vector to = new Vector(3, 1, 3);

        assertTrue(RopePhysics.pathTouches(new BoundingBox(1.2, 0, 1.2, 1.8, 2, 1.8), from, to, 0.5));
        assertFalse(RopePhysics.pathTouches(new BoundingBox(2.7, 0, 0, 3.3, 2, 0.6), from, to, 0.5));
        assertFalse(RopePhysics.pathTouches(new BoundingBox(5, 0, 5, 6, 2, 6), from, to, 0.5));
        assertTrue(RopePhysics.pathTouches(new BoundingBox(-0.3, 0, -0.3, 0.3, 2, 0.3), from, from, 0.5));
    }
}
