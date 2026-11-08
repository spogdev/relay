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
        assertEquals(20.2, top - 51, 1e-9);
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

    private static final EscapeTunnels.Open DRY = (x, y, z) -> false;

    /** Solid ground up to y 63 with a 1x1 shaft at (shaftX, shaftZ) from y 63 down {@code depth}. */
    private static EscapeTunnels.Open groundWithShaft(int shaftX, int shaftZ, int depth) {
        return (x, y, z) -> y >= 64 || (x == shaftX && z == shaftZ && y > 63 - depth);
    }

    @Test
    void findsTheShaftNearWhereThePlayerIsLooking() {
        int[] shaft = EscapeTunnels.findShaft(groundWithShaft(2, -1, 25), DRY, 0, 63, 0, 20, 5);
        assertTrue(shaft != null);
        assertEquals(2, shaft[0]);
        assertEquals(63, shaft[1], "its top block, just below the ground's surface");
        assertEquals(-1, shaft[2]);
        assertEquals(39, shaft[3], "and its bottom block");
    }

    @Test
    void findsTheShaftWhenLookingDownIt() {
        // Looking down the hole, the hit is on its bottom or a wall far below the top.
        int[] shaft = EscapeTunnels.findShaft(groundWithShaft(0, 0, 25), DRY, 1, 45, 0, 20, 5);
        assertTrue(shaft != null);
        assertEquals(63, shaft[1]);
    }

    @Test
    void aShaftShallowerThanNeededIsNotSnappedTo() {
        assertEquals(null, EscapeTunnels.findShaft(groundWithShaft(1, 0, 19), DRY, 0, 63, 0, 20, 5));
    }

    @Test
    void aWideHoleIsNotAShaft() {
        EscapeTunnels.Open wide = (x, y, z) -> y >= 64 || (x >= 0 && x <= 1 && z == 0 && y > 30);
        assertEquals(null, EscapeTunnels.findShaft(wide, DRY, 0, 63, 0, 20, 5));
    }

    @Test
    void aShaftOutOfRangeIsNotSnappedTo() {
        assertEquals(null, EscapeTunnels.findShaft(groundWithShaft(6, 0, 25), DRY, 0, 63, 0, 20, 5));
        assertEquals(null, EscapeTunnels.findShaft(groundWithShaft(3, 0, 25), DRY, 0, 63, 0, 20, 2));
        assertTrue(EscapeTunnels.findShaft(groundWithShaft(5, 0, 25), DRY, 0, 63, 0, 20, 5) != null,
                "five blocks from the nearest block of it is in range");
    }

    @Test
    void aimedNearTheBottomItSnapsToTheTop() {
        // A shaft 60 deep, from y 63 down to y 4, aimed at beside its bottom.
        int[] shaft = EscapeTunnels.findShaft(groundWithShaft(0, 0, 60), DRY, 2, 5, 1, 20, 5);
        assertTrue(shaft != null);
        assertEquals(63, shaft[1], "the top, however far up it is");
    }

    @Test
    void rangeIsMeasuredToTheNearestBlockOfTheShaft() {
        // Five across and three below the bottom of a shaft that ends at y 39: too far as a whole.
        assertEquals(null, EscapeTunnels.findShaft(groundWithShaft(0, 0, 25), DRY, 5, 36, 0, 20, 5));
        assertTrue(EscapeTunnels.findShaft(groundWithShaft(0, 0, 25), DRY, 4, 37, 0, 20, 5) != null);
    }

    @Test
    void picksTheNearerOfTwoShafts() {
        EscapeTunnels.Open two = (x, y, z) -> y >= 64
                || ((x == 2 || x == -1) && z == 0 && y > 30);
        int[] shaft = EscapeTunnels.findShaft(two, DRY, 0, 63, 0, 20, 5);
        assertEquals(-1, shaft[0]);
    }

    @Test
    void aShaftWithWaterAtTheBottomWinsOverALongerOne() {
        // A long dry shaft beside where they aim, and a shorter one with water under it further off.
        EscapeTunnels.Open open = (x, y, z) -> y >= 64
                || (x == 1 && z == 0 && y > 10) || (x == -3 && z == 0 && y > 40);
        EscapeTunnels.Open water = (x, y, z) -> x == -3 && z == 0 && y == 40;
        int[] shaft = EscapeTunnels.findShaft(open, water, 0, 63, 0, 20, 5);
        assertEquals(-3, shaft[0], "the wet one");
    }

    @Test
    void theLongerShaftWinsWhenNeitherHasWater() {
        EscapeTunnels.Open open = (x, y, z) -> y >= 64
                || (x == 1 && z == 0 && y > 40) || (x == -3 && z == 0 && y > 10);
        int[] shaft = EscapeTunnels.findShaft(open, DRY, 0, 63, 0, 20, 5);
        assertEquals(-3, shaft[0], "the longer, though further away");
    }

    @Test
    void theNearerWinsBetweenShaftsAlike() {
        EscapeTunnels.Open open = (x, y, z) -> y >= 64
                || ((x == 1 || x == -3) && z == 0 && y > 40);
        int[] shaft = EscapeTunnels.findShaft(open, DRY, 0, 63, 0, 20, 5);
        assertEquals(1, shaft[0]);
    }
}
