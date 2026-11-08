package dev.spog.teamlocator.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PingWheelTest {
    private static final double SNAP = 40;

    @Test
    void opensOnTheCentre() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        assertTrue(wheel.isOpen());
        assertNull(wheel.selected());
        assertNull(wheel.close(), "releasing on the centre pings nothing");
        assertFalse(wheel.isOpen());
    }

    @Test
    void staysOnTheCentreUntilTheMouseHasMovedTheSnapDistance() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(-20, 0, SNAP, true);
        wheel.move(-19, 0, SNAP, true);
        assertNull(wheel.selected());
        wheel.move(-1, 0, SNAP, true);
        assertEquals(PingKind.PING, wheel.selected());
    }

    @Test
    void pingIsOnTheLeftAndEscapeTunnelOnTheRight() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(60, 3, SNAP, true); // right, a little down
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.selected());
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.close());
        wheel.open();
        wheel.move(-60, -3, SNAP, true);
        assertEquals(PingKind.PING, wheel.selected());
    }

    @Test
    void movingUpOrDownPicksWhicheverHalfItLeansInto() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(5, -60, SNAP, true); // up, a little right
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.selected());
        wheel.move(-30, 0, SNAP, true); // round the top to the left
        assertEquals(PingKind.PING, wheel.selected());
    }

    @Test
    void movesFromOneKindToAnotherAcrossTheWheel() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(-100, 0, SNAP, false);
        assertEquals(PingKind.PING, wheel.selected());
        wheel.move(20, 0, SNAP, false);
        assertEquals(PingKind.PING, wheel.selected(), "halfway back keeps the selection");
        wheel.move(100, 0, SNAP, false);
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.selected());
    }

    @Test
    void centreSnapbackSelectsTheCentreWhenTheMouseComesBack() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(-100, 0, SNAP, true);
        wheel.move(20, 0, SNAP, true);
        assertEquals(PingKind.PING, wheel.selected(), "halfway back is not back yet");
        wheel.move(15, 0, SNAP, true);
        assertNull(wheel.selected(), "most of the way back selects the centre");
        assertNull(wheel.close());
    }

    @Test
    void withoutSnapbackTheSelectionHoldsAtTheMiddle() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(-100, 0, SNAP, false);
        wheel.move(40, 0, SNAP, false);
        assertEquals(PingKind.PING, wheel.selected());
    }

    @Test
    void reopeningStartsOnTheCentreAgain() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(-100, 0, SNAP, true);
        wheel.close();
        wheel.open();
        assertNull(wheel.selected());
        wheel.move(-39, 0, SNAP, true);
        assertNull(wheel.selected(), "no movement is carried over from last time");
    }

    @Test
    void movementWhileClosedIsIgnored() {
        PingWheel wheel = new PingWheel();
        wheel.move(-100, 0, SNAP, true);
        assertNull(wheel.close());
    }

    @Test
    void slotsRunClockwiseFromTheLeft() {
        assertEquals(0, PingWheel.nearest(-1, 0, 4));
        assertEquals(1, PingWheel.nearest(0, -1, 4));
        assertEquals(2, PingWheel.nearest(1, 0, 4));
        assertEquals(3, PingWheel.nearest(0, 1, 4));
        assertEquals(0, PingWheel.nearest(-1, 1, 2), "down and left is the left half");
        assertEquals(1, PingWheel.nearest(0.1, 1, 2), "down and a little right is the right half");
    }
}
