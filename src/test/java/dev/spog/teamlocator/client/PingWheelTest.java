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
        wheel.move(0, -20, SNAP);
        wheel.move(0, -19, SNAP);
        assertNull(wheel.selected());
        wheel.move(0, -1, SNAP);
        assertEquals(PingKind.PING, wheel.selected());
    }

    @Test
    void snapsToTheKindTheMouseMovesTowards() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(3, 60, SNAP); // down, a little right
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.selected());
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.close());
    }

    @Test
    void movesFromOneKindToAnotherWithoutGoingBackThroughTheCentre() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(0, -100, SNAP);
        assertEquals(PingKind.PING, wheel.selected());
        // Halfway back towards the centre keeps the selection.
        wheel.move(0, 20, SNAP);
        assertEquals(PingKind.PING, wheel.selected());
        // Across to the far edge picks the other kind.
        wheel.move(0, 100, SNAP);
        assertEquals(PingKind.ESCAPE_TUNNEL, wheel.selected());
    }

    @Test
    void reopeningStartsOnTheCentreAgain() {
        PingWheel wheel = new PingWheel();
        wheel.open();
        wheel.move(0, -100, SNAP);
        wheel.close();
        wheel.open();
        assertNull(wheel.selected());
        wheel.move(0, 39, SNAP);
        assertNull(wheel.selected(), "no movement is carried over from last time");
    }

    @Test
    void movementWhileClosedIsIgnored() {
        PingWheel wheel = new PingWheel();
        wheel.move(0, -100, SNAP);
        assertNull(wheel.close());
    }

    @Test
    void slotsRunClockwiseFromTheTop() {
        assertEquals(0, PingWheel.nearest(0, -1, 4));
        assertEquals(1, PingWheel.nearest(1, 0, 4));
        assertEquals(2, PingWheel.nearest(0, 1, 4));
        assertEquals(3, PingWheel.nearest(-1, 0, 4));
        assertEquals(0, PingWheel.nearest(-0.1, -1, 4));
    }
}
