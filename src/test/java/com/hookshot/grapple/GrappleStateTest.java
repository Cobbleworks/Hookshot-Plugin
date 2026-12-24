package com.hookshot.grapple;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GrappleStateTest {

    @Test
    void strikeSpeedOutlastsBrakingForAFewTicksOnly() {
        GrappleState state = new GrappleState(100.0);
        state.commanding = true;
        state.simulatedVelocity = new Vector(2, 0, 0);
        state.trackStrikeSpeed(3);

        state.simulatedVelocity = new Vector();
        for (int tick = 0; tick < 3; tick++) {
            state.trackStrikeSpeed(3);
            assertEquals(2.0, state.strikeSpeed);
        }
        state.trackStrikeSpeed(3);
        assertEquals(0.0, state.strikeSpeed);
    }

    @Test
    void teleportsDoNotCountAsSpeed() {
        GrappleState state = new GrappleState(100.0);
        state.measuredVelocity = new Vector(50, 0, 0);
        state.trackStrikeSpeed(8);

        state.forgetMovement();
        state.trackStrikeSpeed(8);

        assertEquals(0.0, state.strikeSpeed);
    }

    @Test
    void hooksLeaveFromAlternatingHipsAndFillTheFreeOne() {
        GrappleState state = new GrappleState(100.0);
        assertEquals(1, state.nextSide());
        state.lastSide = 1;
        assertEquals(-1, state.nextSide());

        state.hooks.add(Hook.toBlock(null, new Vector(), new Vector(0, 5, 0), null, -1, null));
        state.lastSide = -1;
        assertEquals(1, state.nextSide());
        state.lastSide = 1;
        assertEquals(1, state.nextSide());
    }
}
