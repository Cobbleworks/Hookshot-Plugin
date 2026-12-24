package com.hookshot.grapple;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Per-player grapple state. Kept until the player quits, so gas is not refilled by re-equipping. */
final class GrappleState {

    enum Mode {
        /** Vanilla movement. */
        IDLE,
        /** At least one hook is anchored; the rope simulation drives velocity. */
        HOOKED,
        /** Just let go or burst; momentum is carried for a short time. */
        FREE_FLIGHT
    }

    final List<Hook> hooks = new ArrayList<>();
    Mode mode = Mode.IDLE;

    double gas;
    int gasRegenDelay;

    /** Velocity the server last sent while it was in control. */
    Vector simulatedVelocity = new Vector();
    /** Whether the server sent the player's velocity last tick. */
    boolean commanding;

    Vector measuredVelocity = new Vector();
    Vector previousMeasuredVelocity = new Vector();
    Vector lastPosition;
    UUID lastWorld;
    long lastTick = Long.MIN_VALUE;

    int groundTicks;
    /** Ticks spent idle on the ground while hooked; drives auto-retract. Reset by every new attach. */
    int groundedHookTicks;
    int freeFlightTicks;
    int fireCooldown;
    int burstCooldown;
    int wallKickCooldown;
    /** Ticks left in the current spinning slash; 0 when not spinning. */
    int spinTicks;
    int spinCooldown;
    /** The spinning slash is dealing damage right now, so its multiplier applies. */
    boolean spinStriking;
    /** The riptide pose was turned on by this spin and has to be turned off again. */
    boolean spinAnimating;
    final Set<UUID> spinHits = new HashSet<>();
    /** Feet position at the previous spin tick; the blades sweep from there. */
    Vector lastSpinPosition;
    /** Hip that fired last: -1 left, 1 right. */
    int lastSide = -1;
    /** Highest recent speed, so braking on arrival does not weaken the hit. */
    double strikeSpeed;
    int strikeSpeedAge;
    int hudTicks;
    int effectTicker;

    boolean managedFlight;
    boolean lastJumpInput;
    boolean lastSneakInput;
    /** Sneak was held while a hook was anchored, so letting go of Sneak lets go of the hooks. */
    boolean sneakArmed;
    boolean outOfGasWarned;
    /** The reel drove the previous tick, so a swing resumes at the current rope length. */
    boolean reeling;

    /**
     * The spool pays out freely: true on the ground and for a short drop after stepping off it,
     * so walking over steps and stairs never turns into a rope yank.
     */
    boolean ropeSlack;
    /** Feet height where the player last stood while the rope was slack. */
    double slackTakeoffY;

    GrappleState(double gas) {
        this.gas = gas;
    }

    /** Average of the last two measured position changes, which reduces packet-timing jitter. */
    Vector smoothedVelocity() {
        return measuredVelocity.clone().add(previousMeasuredVelocity).multiply(0.5);
    }

    /** Best estimate of the player's current velocity. */
    Vector currentVelocity() {
        return commanding ? simulatedVelocity.clone() : smoothedVelocity();
    }

    /** Remembers the best speed of the last few ticks for {@link #strikeSpeed}. */
    void trackStrikeSpeed(int memoryTicks) {
        double speed = currentVelocity().length();
        if (speed >= strikeSpeed || ++strikeSpeedAge > memoryTicks) {
            strikeSpeed = speed;
            strikeSpeedAge = 0;
        }
    }

    /** Position jumped (teleport, respawn): the next position change is not real movement. */
    void forgetMovement() {
        lastPosition = null;
        measuredVelocity = new Vector();
        previousMeasuredVelocity = new Vector();
        strikeSpeed = 0.0;
        strikeSpeedAge = 0;
    }

    /** The hip with fewer hooks, alternating when both are equal. */
    int nextSide() {
        int balance = 0;
        for (Hook hook : hooks) {
            if (!hook.isMiss()) {
                balance += hook.side;
            }
        }
        return balance == 0 ? -lastSide : -Integer.signum(balance);
    }

    int hookCount() {
        int count = 0;
        for (Hook hook : hooks) {
            if (!hook.isMiss()) {
                count++;
            }
        }
        return count;
    }

    boolean hasHooks() {
        return hookCount() > 0;
    }

    boolean hasAttachedHook() {
        for (Hook hook : hooks) {
            if (hook.isAttached()) {
                return true;
            }
        }
        return false;
    }

    Hook oldestHook() {
        for (Hook hook : hooks) {
            if (!hook.isMiss()) {
                return hook;
            }
        }
        return null;
    }
}
