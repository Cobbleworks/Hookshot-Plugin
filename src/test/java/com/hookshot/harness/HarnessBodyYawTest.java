package com.hookshot.harness;

import org.junit.jupiter.api.Test;

import static com.hookshot.harness.HarnessRenderer.nextBodyYaw;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HarnessBodyYawTest {

    @Test
    void torsoTurnsTowardMovementWhileHeadLooksElsewhere() {
        float firstTick = nextBodyYaw(0f, 45f, -0.2, 0, false, false);
        assertEquals(27f, firstTick, 0.001f);
        assertEquals(45.9f, nextBodyYaw(firstTick, 45f, -0.2, 0, false, false), 0.001f);
    }

    @Test
    void movingBackwardKeepsTheCanistersFacingForward() {
        assertEquals(0f, nextBodyYaw(0f, 0f, 0, -0.2, false, false), 0.001f);
    }

    @Test
    void standingStillLetsTheHeadTurnBeforeTheTorso() {
        assertEquals(0f, nextBodyYaw(0f, 40f, 0, 0, false, false), 0.001f);
        assertEquals(70f, nextBodyYaw(0f, 120f, 0, 0, false, false), 0.001f);
        assertEquals(25f, nextBodyYaw(0f, 40f, 0, 0, true, false), 0.001f);
    }

    @Test
    void swingingTurnsTowardTheLookDirectionAcrossTheAngleBoundary() {
        assertEquals(-179f, nextBodyYaw(178f, -172f, 0, -0.2, false, true), 0.001f);
    }
}
