package dev.spog.teamlocator.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EscapeTunnelsTest {
    @Test
    void aFallIsMeasuredFromItsHighestPoint() {
        double top = Double.NaN;
        top = EscapeTunnels.fallTop(top, 70, false); // jumped off
        top = EscapeTunnels.fallTop(top, 71.2, false); // still rising
        top = EscapeTunnels.fallTop(top, 52, false);
        assertEquals(71.2, top);
        assertTrue(top - 51 >= EscapeTunnels.FALL_BLOCKS);
    }

    @Test
    void restingEndsTheFall() {
        double top = EscapeTunnels.fallTop(Double.NaN, 90, false);
        top = EscapeTunnels.fallTop(top, 80, true); // landed, or caught by water or a ladder
        assertTrue(Double.isNaN(top));
        top = EscapeTunnels.fallTop(top, 80, false);
        assertEquals(80, top, "the next fall starts again from where it began");
    }

    @Test
    void countsOnlyWithinTheThreeByThreeChunksAroundTheTunnel() {
        // Tunnel in chunk (0, 0): the area runs from block -16 to 31 on each axis.
        assertTrue(EscapeTunnels.near(8, 8, 8, 8));
        assertTrue(EscapeTunnels.near(-16, 31.9, 8, 8));
        assertFalse(EscapeTunnels.near(-16.1, 8, 8, 8));
        assertFalse(EscapeTunnels.near(8, 32, 8, 8));
        // Negative chunks round down, not towards zero.
        assertTrue(EscapeTunnels.near(-40, -40, -20, -20));
        assertFalse(EscapeTunnels.near(-49, -20, -20, -20));
    }
}
