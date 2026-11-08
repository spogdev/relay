package dev.spog.teamlocator.client.path;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pathfinder on small made-up worlds: a stone floor at y=0 with walls, holes and drops built on
 * it, and nothing loaded outside a 41-block square.
 */
class PathFinderTest {
    private static final int SIZE = 20;
    private static final Cell BOTTOM_SLAB = new Cell(new double[] {0, 0, 0, 1, 0.5, 1}, false, false, false, false);
    /**
     * Iron bars joined to the wall on both sides: a thin sheet right across the hole. (A lone post
     * leaves room for a pearl beside it, as a fence post does.)
     */
    private static final Cell BARS = new Cell(new double[] {0.4375, 0, 0, 0.5625, 1, 1}, false, false, false, false);
    /** A thin panel along the -X face, like a closed door or an open trapdoor across the way. */
    private static final Cell PANEL_ACROSS_X = new Cell(new double[] {0, 0, 0, 0.1875, 1, 0.75}, false, false, false, false);
    /** A thin panel along the -Z face, running the same way as someone walking along X. */
    private static final Cell PANEL_ALONG_X = new Cell(new double[] {0, 0, 0, 1, 1, 0.1875}, false, false, false, false);
    private static final Cell LADDER = new Cell(new double[] {0, 0, 0, 0.1875, 1, 1}, false, true, false, false);
    private static final Cell CARPET = new Cell(new double[] {0, 0, 0, 1, 0.0625, 1}, false, false, false, false);
    /** A stair going up towards +X: the low half on the -X side, the high half on the +X side. */
    private static final Cell STAIR = new Cell(new double[] {0, 0, 0, 1, 0.5, 1, 0.5, 0.5, 0, 1, 1, 1}, false, false, false, false);
    private static final Cell WATER = new Cell(null, true, false, false, false);

    private static final class Grid implements Terrain {
        final Map<Long, Cell> cells = new HashMap<>();

        @Override
        public boolean loaded(int x, int z) {
            return Math.abs(x) <= SIZE && Math.abs(z) <= SIZE;
        }

        @Override
        public Cell cell(int x, int y, int z) {
            if (!loaded(x, z) || y < -40) {
                return Cell.VOID;
            }
            Cell c = cells.get(PathFinder.key(x, y, z));
            if (c != null) {
                return c;
            }
            return y <= 0 ? Cell.SOLID : Cell.AIR;
        }

        Grid set(int x, int y, int z, Cell c) {
            cells.put(PathFinder.key(x, y, z), c);
            return this;
        }

        /** A wall across the whole world at {@code x}, from the floor up to {@code height}. */
        Grid wall(int x, int height) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= height; y++) {
                    set(x, y, z, Cell.SOLID);
                }
            }
            return this;
        }
    }

    private static PathFinder run(Grid grid, int sx, int sz, int gx, int gz) {
        return run(grid, sx, 1, sz, gx, 1, gz, true);
    }

    private static PathFinder run(Grid grid, int sx, int sy, int sz, int gx, int gy, int gz,
                                  boolean pearls) {
        PathFinder search = new PathFinder(grid, sx, sy, sz, gx, gy, gz, 50_000, 1.0, pearls);
        while (search.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        return search;
    }

    private static long pearls(List<PathFinder.Point> path) {
        return path.stream().filter(PathFinder.Point::pearl).count();
    }

    @Test
    void walksStraightAcrossOpenGround() {
        PathFinder search = run(new Grid(), 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        List<PathFinder.Point> path = search.path();
        assertEquals(0, pearls(path));
        assertEquals(10, path.size(), "one point a block, ending next to the goal");
        assertEquals(1.0, path.get(0).y(), 1e-9, "standing on top of the floor");
    }

    private static PathFinder runToEdge(Grid grid, int sx, int sz, int gx, int gz, double range) {
        PathFinder search = new PathFinder(grid, sx, 1, sz, gx, 1, gz, sx, sz, range, 50_000, 1.0, true);
        while (search.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        return search;
    }

    @Test
    void stopsAtTheRangeOnTheWayToAFarGoal() {
        PathFinder search = runToEdge(new Grid(), 0, 0, 500, 0, 12);
        assertEquals(PathFinder.State.FOUND, search.state());
        PathFinder.Point end = search.path().get(search.path().size() - 1);
        assertEquals(12.5, end.x(), 1e-9, "as far as the range, heading straight at the goal");
        assertEquals(0.5, end.z(), 1e-9);
    }

    @Test
    void stopsWhereTheLoadedWorldRunsOut() {
        PathFinder search = runToEdge(new Grid(), 0, 0, 500, 0, 1000);
        assertEquals(PathFinder.State.FOUND, search.state());
        PathFinder.Point end = search.path().get(search.path().size() - 1);
        assertEquals(SIZE + 0.5, end.x(), 1e-9, "at the last loaded block towards the goal");
    }

    @Test
    void goesRoundToReachTheEdgeWhereTheStraightWayIsBlocked() {
        // A wall too tall to pearl up, right across but for a doorway off to one side.
        Grid grid = new Grid().wall(5, 40);
        grid.set(5, 1, 12, Cell.AIR).set(5, 2, 12, Cell.AIR);
        PathFinder search = runToEdge(grid, 0, 0, 500, 0, 1000);
        assertEquals(PathFinder.State.FOUND, search.state());
        PathFinder.Point end = search.path().get(search.path().size() - 1);
        assertTrue(end.x() > 5, () -> "gets past the wall, got " + end);
    }

    @Test
    void failsWithNoWayToTheEdge() {
        Grid grid = new Grid();
        for (int i = -3; i <= 3; i++) {
            for (int y = 1; y <= 40; y++) {
                grid.set(i, y, -3, Cell.SOLID).set(i, y, 3, Cell.SOLID).set(-3, y, i, Cell.SOLID).set(3, y, i, Cell.SOLID);
            }
        }
        assertEquals(PathFinder.State.FAILED, runToEdge(grid, 0, 0, 500, 0, 1000).state());
    }

    /** A cliff across the whole world, at {@code x >= 5} a long way below the rest. */
    private static Grid cliff(int height) {
        Grid grid = new Grid();
        for (int x = -SIZE; x < 5; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= height; y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
            }
        }
        return grid;
    }

    @Test
    void takesAFallThatMayKillOnlyWhenToldTo() {
        Grid grid = cliff(30);
        PathFinder usual = new PathFinder(grid, 0, 31, 0, 10, 1, 0, 0, 0, Double.POSITIVE_INFINITY,
                50_000, 1.0, false);
        while (usual.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        assertEquals(PathFinder.State.FAILED, usual.state());
        assertFalse(usual.gaveUp(), "it looked everywhere it could reach");

        PathFinder lastResort = new PathFinder(grid, 0, 31, 0, 10, 1, 0, 0, 0, Double.POSITIVE_INFINITY,
                50_000, 1.0, false, PathFinder.MAX_WATER_FALL);
        while (lastResort.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        assertEquals(PathFinder.State.FOUND, lastResort.state());
        assertEquals(1.0, lastResort.path().get(lastResort.path().size() - 1).y(), 1e-9, "down at the bottom");
    }

    @Test
    void takesASurvivableLongFall() {
        PathFinder search = run(cliff(PathFinder.MAX_FALL), 0, PathFinder.MAX_FALL + 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1.0, search.path().get(search.path().size() - 1).y(), 1e-9);
    }

    @Test
    void routesFromTheGroundUnderSomeoneHighInTheAir() {
        PathFinder search = run(new Grid(), 0, 16, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1.0, search.path().get(0).y(), 1e-9, "starts where they will land");
    }

    @Test
    void routesToTheGroundUnderSomeoneHighInTheAir() {
        PathFinder search = run(new Grid(), 0, 1, 0, 10, 16, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1.0, search.path().get(search.path().size() - 1).y(), 1e-9, "ends where they will land");
    }

    @Test
    void noRouteFromAboveLavaThroughTheLava() {
        Cell lava = new Cell(null, false, false, true, false);
        Grid grid = new Grid();
        for (int y = 1; y <= 2; y++) {
            grid.set(0, y, 0, lava);
        }
        // Nothing to land on but the lava: whatever is below it does not count.
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                grid.set(x, 1, z, lava);
            }
        }
        assertEquals(PathFinder.State.FAILED, run(grid, 0, 16, 0, 10, 1, 0, false).state());
    }

    /**
     * Deep open water, a long way across: the search that goes through it all gives up, which says
     * it should go again trusting the distance more, and that finds the way straight off.
     */
    @Test
    void crossesOpenWaterWhenTrustingTheDistanceMore() {
        Terrain ocean = new Terrain() {
            @Override
            public boolean loaded(int x, int z) {
                return Math.abs(x) <= 160 && Math.abs(z) <= 160;
            }

            @Override
            public Cell cell(int x, int y, int z) {
                return !loaded(x, z) ? Cell.VOID : y <= 30 ? Cell.SOLID : y <= 62 ? WATER : Cell.AIR;
            }
        };
        PathFinder careful = new PathFinder(ocean, 0, 62, 0, 120, 62, 40, 8_000, 1.25, false);
        while (careful.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        assertEquals(PathFinder.State.FAILED, careful.state());
        assertTrue(careful.gaveUp());

        PathFinder sure = new PathFinder(ocean, 0, 62, 0, 120, 62, 40, 8_000, 2.5, false);
        while (sure.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        assertEquals(PathFinder.State.FOUND, sure.state());
    }

    @Test
    void pearlsThroughAOneBlockHole() {
        // A wall the player cannot get past, with a hole only a block high at their feet.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, pearls(search.path()));
        PathFinder.Point landed = search.path().stream().filter(PathFinder.Point::pearl).findFirst().orElseThrow();
        assertEquals(6.5, landed.x(), 1e-9, "lands just past the wall, not further on");
        // The arc is drawn through the gap: the middle of the hole, which is at the player's feet.
        assertEquals(5.5, landed.gapX(), 1e-9, "the gap is in the wall");
        assertEquals(0.5, landed.gapZ(), 1e-9);
        assertEquals(1.5, landed.gapY(), 1e-9, "half way up the hole");
    }

    @Test
    void pearlsThroughAGapSmallerThanABlock() {
        // A slab with a full block above leaves half a block between them: a pearl fits, nobody else.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, BOTTOM_SLAB);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, pearls(search.path()));
    }

    @Test
    void noRouteWhenTheHoleIsBarred() {
        // Too tall to pearl up onto, as well.
        Grid grid = new Grid().wall(5, PathFinder.CLIMB_HEIGHT + 4).set(5, 1, 0, BARS);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FAILED, search.state(), () -> "found " + search.path());
    }

    @Test
    void walksThroughADoorwayRatherThanPearling() {
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR).set(5, 2, 0, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()));
    }

    @Test
    void walksRoundWhenThatIsQuickerThanAPearl() {
        // A doorway two blocks to the side is a short detour; the pearl hole is straight ahead.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR)
                .set(5, 1, 2, Cell.AIR).set(5, 2, 2, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()));
    }

    @Test
    void pearlsWhenWalkingRoundIsFar() {
        // The only doorway is at the far edge, so the pearl through the hole wins.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR)
                .set(5, 1, 18, Cell.AIR).set(5, 2, 18, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, pearls(search.path()));
    }

    @Test
    void dropsDownLongFallsButNotDeadlyOnes() {
        // A pit dug into the floor, with the goal at its bottom and no other way down.
        for (int depth : new int[] {5, 15, 30}) {
            Grid grid = new Grid();
            for (int x = 3; x <= 8; x++) {
                for (int z = -2; z <= 2; z++) {
                    for (int y = 0; y > -depth; y--) {
                        grid.set(x, y, z, Cell.AIR);
                    }
                }
            }
            PathFinder search = run(grid, 0, 1, 0, 6, 1 - depth, 0, true);
            if (depth < PathFinder.MAX_FALL) {
                assertEquals(PathFinder.State.FOUND, search.state(), "a " + depth + "-block fall is taken");
            } else {
                assertEquals(PathFinder.State.FAILED, search.state(), "a " + depth + "-block fall would kill");
            }
        }
    }

    @Test
    void dropsAnyDistanceIntoWater() {
        Grid grid = new Grid();
        Cell water = new Cell(null, true, false, false, false);
        for (int x = 3; x <= 8; x++) {
            for (int z = -2; z <= 2; z++) {
                for (int y = 0; y > -30; y--) {
                    grid.set(x, y, z, y > -28 ? Cell.AIR : water);
                }
            }
        }
        assertEquals(PathFinder.State.FOUND, run(grid, 0, 1, 0, 6, -28, 0, true).state());
    }

    @Test
    void pearlsThroughASlitBesideAPartialBlock() {
        // The hole holds a panel across the way that covers three quarters of it, leaving a slit a
        // quarter of a block wide down one side: room for a pearl, not a player.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, PANEL_ACROSS_X).set(5, 2, 0, PANEL_ACROSS_X);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        PathFinder.Point landed = search.path().stream().filter(PathFinder.Point::pearl).findFirst().orElseThrow();
        assertEquals(0.875, landed.gapZ(), 1e-9, "through the slit, not the middle of the block");
    }

    @Test
    void walksAlongsideAThinPanelButNotThroughOne() {
        // The same panel turned to run along the way: there is room beside it to walk past.
        Grid alongside = new Grid().wall(5, 4).set(5, 1, 0, PANEL_ALONG_X).set(5, 2, 0, PANEL_ALONG_X);
        PathFinder search = run(alongside, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()));

        // Turned across the way and covering it all, it stops the player, and with pearls off,
        // there is no route.
        Cell across = new Cell(new double[] {0, 0, 0, 0.1875, 1, 1}, false, false, false, false);
        Grid blocked = new Grid().wall(5, 4).set(5, 1, 0, across).set(5, 2, 0, across);
        assertEquals(PathFinder.State.FAILED, run(blocked, 0, 1, 0, 10, 1, 0, false).state());
    }

    @Test
    void neverPearlsWhenPearlsAreOff() {
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR);
        assertEquals(PathFinder.State.FAILED, run(grid, 0, 1, 0, 10, 1, 0, false).state());
    }

    @Test
    void pearlsUpOntoAWallTooTallToJump() {
        Grid grid = new Grid().wall(5, 6);
        PathFinder search = run(grid, 0, 1, 0, 5, 7, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        PathFinder.Point landed = search.path().stream().filter(PathFinder.Point::pearl).findFirst().orElseThrow();
        assertEquals(7.0, landed.y(), 1e-9, "lands on top of the wall");
        assertEquals(5.0, landed.gapX(), 1e-9, "the arc goes over the face of the wall");
        assertEquals(8.0, landed.gapY(), 1e-9, "a block above the lip");
    }

    @Test
    void climbsATallWallALedgeAtATime() {
        // A cliff 40 blocks high, too tall for one throw, with a ledge half way up.
        Grid grid = new Grid();
        for (int x = 5; x <= 12; x++) {
            int height = x <= 6 ? 20 : 40;
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= height; y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, 41, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "found " + search.path());
        assertEquals(2, pearls(search.path()), "one throw to the ledge, one to the top");
    }

    @Test
    void cannotPearlUpAWallTooTallWithNoLedge() {
        Grid grid = new Grid();
        for (int x = 5; x <= 12; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= 36; y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
            }
        }
        assertEquals(PathFinder.State.FAILED, run(grid, 0, 1, 0, 10, 37, 0, true).state());
    }

    @Test
    void noClimbWithARoofOverhead() {
        // The same wall, but the player stands under an overhang: there is nowhere to throw up.
        Grid grid = new Grid().wall(5, 6);
        for (int x = -SIZE; x <= 4; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 4, z, Cell.SOLID);
            }
        }
        assertEquals(PathFinder.State.FAILED, run(grid, 0, 1, 0, 5, 7, 0, true).state());
    }

    @Test
    void pearlsUpAsHighAsAPearlGoes() {
        int height = PathFinder.CLIMB_HEIGHT - 1;
        PathFinder search = run(new Grid().wall(5, height), 0, 1, 0, 5, height + 1, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "found " + search.path());
        assertEquals(1, pearls(search.path()));
    }

    @Test
    void throwsOverAWallWithNoGap() {
        Grid grid = new Grid().wall(5, 10);
        PathFinder search = run(grid, 0, 1, 0, 12, 1, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "found " + search.path());
        PathFinder.Point landed = search.path().stream().filter(PathFinder.Point::pearl).findFirst().orElseThrow();
        assertTrue(landed.x() > 6 || landed.y() > 10, () -> "gets over it, got " + landed);
        assertTrue(landed.gapY() > 11, () -> "the arc clears the top of the wall, got " + landed);
    }

    @Test
    void throwsAcrossARavine() {
        // A gap across the whole world, 25 blocks wide and too deep to climb out of.
        Grid grid = new Grid();
        for (int x = -8; x <= 16; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 0; y >= -39; y--) {
                    grid.set(x, y, z, Cell.AIR);
                }
            }
        }
        PathFinder search = run(grid, -12, 1, 0, 19, 1, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "found " + search.path());
        assertEquals(1, pearls(search.path()), "one long throw");
        PathFinder.Point landed = search.path().stream().filter(PathFinder.Point::pearl).findFirst().orElseThrow();
        assertTrue(landed.x() > 16 && landed.y() == 1.0, () -> "lands on the far side, got " + landed);
        assertTrue(landed.gapY() < 8, () -> "thrown flat rather than way up in the air, got " + landed);
    }

    @Test
    void throwsAcrossALakeRatherThanSwimming() {
        Grid grid = new Grid();
        for (int x = -10; x <= 15; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 0, z, WATER);
            }
        }
        PathFinder search = run(grid, -13, 1, 0, 18, 1, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, pearls(search.path()));
        assertFalse(search.path().stream().anyMatch(p -> p.y() < 1), "never gets wet");
    }

    @Test
    void neverThrowsAcrossOpenGround() {
        assertEquals(0, pearls(run(new Grid(), -18, 1, 0, 18, 1, 10, true).path()));
    }

    @Test
    void walksOverCarpetInADoorwayRatherThanPearling() {
        // Two blocks of room over the carpet: plenty, however it looks to a pearl.
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, CARPET).set(5, 2, 0, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()), () -> "got " + search.path());
    }

    @Test
    void walksOverCarpetAtTheEdgeOfADropRatherThanPearling() {
        // A carpet with a short drop past it. A pearl over it used to land at the bottom for free.
        Grid grid = new Grid();
        for (int z = -SIZE; z <= SIZE; z++) {
            grid.set(4, 1, z, CARPET);
            for (int x = 5; x <= SIZE; x++) {
                for (int y = 0; y >= -4; y--) {
                    grid.set(x, y, z, Cell.AIR);
                }
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, -4, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()), () -> "got " + search.path());
    }

    @Test
    void cutsCornersOverCarpet() {
        // A carpet beside the way is no corner to snag on: the diagonal costs the same as bare floor.
        Grid grid = new Grid();
        for (int x = -SIZE; x <= SIZE; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 1, z, CARPET);
            }
        }
        double carpeted = run(grid, 0, 1, 0, 10, 1, 10, true).pathCost();
        double bare = run(new Grid(), 0, 1, 0, 10, 1, 10, true).pathCost();
        assertEquals(bare, carpeted, 1e-9);
    }

    /** Stairs up towards +X across the world's width, to a platform level with the last of them. */
    private static Grid stairs(int firstX, int steps) {
        Grid grid = new Grid();
        for (int z = -SIZE; z <= SIZE; z++) {
            for (int x = firstX; x <= SIZE; x++) {
                int i = x - firstX;
                for (int y = 1; y <= Math.min(i, steps); y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
                if (i < steps) {
                    grid.set(x, 1 + i, z, STAIR);
                }
            }
        }
        return grid;
    }

    @Test
    void walksUpStairsRatherThanPearling() {
        Grid grid = stairs(2, 10);
        PathFinder search = run(grid, 0, 1, 0, 15, 11, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()), () -> "got " + search.path());
        // Each stair is one walked block and no more: nobody jumps up stairs.
        assertEquals(search.path().size() - 1, search.pathCost(), 1e-9);
    }

    @Test
    void walksUpStairsUnderARoofRatherThanPearling() {
        // Three blocks of room over every stair and no more, as in a stairwell.
        Grid grid = stairs(2, 10);
        for (int z = -SIZE; z <= SIZE; z++) {
            for (int x = -SIZE; x <= SIZE; x++) {
                int floor = x < 2 ? 1 : Math.min(x, 11);
                grid.set(x, floor + 3, z, Cell.SOLID);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 15, 11, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()), () -> "got " + search.path());
    }

    @Test
    void jumpsOntoAStairFromBehind() {
        // Coming at its high side there is no low half to step on, so it takes a jump.
        Grid grid = new Grid().wall(5, 0);
        for (int z = -SIZE; z <= SIZE; z++) {
            grid.set(5, 1, z, STAIR);
        }
        double behind = run(grid, 10, 1, 0, 3, 1, 0, true).pathCost();
        double front = run(grid, 3, 1, 0, 10, 1, 0, true).pathCost();
        assertTrue(behind > front, () -> "from behind " + behind + ", from the front " + front);
    }

    @Test
    void anEstimateNeverCostsTheBestRoute() {
        // Terraces with drops and pearls to choose from: what an estimate that is too high gets wrong.
        Grid grid = new Grid();
        for (int x = -SIZE; x <= SIZE; x++) {
            int height = Math.max(0, x / 4) * 3;
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= height; y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
            }
        }
        for (int[] ends : new int[][] {{18, 13, 0, -10, 1, 5}, {-10, 1, 5, 18, 13, 0}, {8, 7, 3, -18, 1, -15}}) {
            double best = search(grid, ends, 1.0).pathCost();
            for (double weight : new double[] {1.1, 1.25, 1.5, 2.0}) {
                double cost = search(grid, ends, weight).pathCost();
                assertTrue(best <= cost + 1e-9, () -> "weight " + weight + " beat the best: " + cost + " against " + best);
                assertTrue(cost <= best * weight + 1e-9, () -> "weight " + weight + " went past its bound: " + cost + " against " + best);
            }
        }
    }

    private static PathFinder search(Grid grid, int[] e, double weight) {
        PathFinder search = new PathFinder(grid, e[0], e[1], e[2], e[3], e[4], e[5], 50_000, weight, true);
        while (search.step(1000) == PathFinder.State.RUNNING) {
            // keep going
        }
        assertEquals(PathFinder.State.FOUND, search.state());
        return search;
    }

    @Test
    void aRouteAddsUpToWhatItCosts() {
        Grid grid = new Grid().wall(5, 4).set(5, 1, 0, Cell.AIR);
        PathFinder search = run(grid, 0, 0, 10, 0);
        double total = search.path().stream().mapToDouble(PathFinder.Point::cost).sum();
        assertEquals(search.pathCost(), total, 1e-9);
    }

    @Test
    void climbsALadder() {
        // A raised platform four blocks up, reached only by a ladder on its side.
        Grid grid = new Grid();
        for (int x = 5; x <= 10; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = 1; y <= 4; y++) {
                    grid.set(x, y, z, Cell.SOLID);
                }
            }
        }
        for (int y = 1; y <= 4; y++) {
            grid.set(4, y, 0, LADDER);
        }
        PathFinder search = run(grid, 0, 1, 0, 8, 5, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertTrue(search.path().stream().anyMatch(p -> p.x() == 4.5 && p.y() >= 3), "goes up the ladder");
        assertFalse(search.path().stream().anyMatch(PathFinder.Point::pearl));
    }

    /** A chasm across the whole world from {@code x0} to {@code x1}, deeper than any safe fall. */
    private static Grid chasm(Grid grid, int x0, int x1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                for (int y = -39; y <= 0; y++) {
                    grid.set(x, y, z, Cell.AIR);
                }
            }
        }
        return grid;
    }

    /** Raises the ground a block from {@code x} on, across the whole world. */
    private static Grid raised(Grid grid, int x) {
        for (int bx = x; bx <= SIZE; bx++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(bx, 1, z, Cell.SOLID);
            }
        }
        return grid;
    }

    private static List<PathFinder.Point> jumps(List<PathFinder.Point> path) {
        return path.stream().filter(PathFinder.Point::jump).toList();
    }

    @Test
    void jumpsAThreeBlockGapRatherThanPearlOverIt() {
        PathFinder search = run(chasm(new Grid(), 3, 5), 0, 0, 10, 0);
        assertEquals(PathFinder.State.FOUND, search.state());
        List<PathFinder.Point> path = search.path();
        assertEquals(0, pearls(path), () -> "no pearl over a gap that can be jumped, got " + path);
        List<PathFinder.Point> jumped = jumps(path);
        assertEquals(1, jumped.size(), () -> "one jump, got " + path);
        assertEquals(6.5, jumped.get(0).x(), 1e-9, "from the near edge to the far one");
        assertEquals(4.5, jumped.get(0).gapX(), 1e-9, "the top of the jump is over the middle of the gap");
        assertEquals(2.0, jumped.get(0).gapY(), 1e-9, "a block above where they stand");
    }

    @Test
    void jumpsATwoBlockGapUpABlock() {
        Grid grid = raised(chasm(new Grid(), 3, 4), 5);
        PathFinder search = run(grid, 0, 1, 0, 10, 2, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        List<PathFinder.Point> path = search.path();
        assertEquals(0, pearls(path));
        List<PathFinder.Point> jumped = jumps(path);
        assertEquals(1, jumped.size(), () -> "one jump, got " + path);
        assertEquals(5.5, jumped.get(0).x(), 1e-9);
        assertEquals(2.0, jumped.get(0).y(), 1e-9, "landing on the higher side");
    }

    @Test
    void jumpsDownAcrossAGap() {
        Grid grid = chasm(new Grid(), 3, 5);
        // The far side two blocks lower.
        for (int x = 6; x <= SIZE; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 0, z, Cell.AIR).set(x, -1, z, Cell.AIR);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, -1, 0, true);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(0, pearls(search.path()));
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void doesNotJumpAGapTooWideToMakeReliably() {
        Grid grid = chasm(new Grid(), 3, 7);
        assertEquals(PathFinder.State.FAILED, run(grid, 0, 1, 0, 10, 1, 0, false).state(),
                "five blocks is too far to jump, and with no pearls there is no way over");
        List<PathFinder.Point> path = run(grid, 0, 0, 10, 0).path();
        assertTrue(pearls(path) > 0, () -> "pearled instead, got " + path);
        assertTrue(jumps(path).isEmpty());
    }

    @Test
    void doesNotJumpFourBlocksWhileGoingUpABlock() {
        Grid grid = raised(chasm(new Grid(), 3, 6), 7);
        PathFinder search = run(grid, 0, 1, 0, 10, 2, 0, false);
        assertEquals(PathFinder.State.FAILED, search.state());
    }

    @Test
    void walksThroughADipRatherThanJumpingIt() {
        // Three blocks wide and one deep: down, across and a jump back out.
        Grid grid = new Grid();
        for (int x = 3; x <= 5; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 0, z, Cell.AIR);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertTrue(jumps(search.path()).isEmpty(), () -> "no jump, got " + search.path());
    }

    @Test
    void jumpsBetweenStonesAboveGroundTooLowToClimbBackFrom() {
        // A step up onto a stone, then a two-block gap up to one too high to reach from the ground.
        Grid grid = new Grid();
        grid.set(3, 1, 0, Cell.SOLID).set(6, 1, 0, Cell.SOLID).set(6, 2, 0, Cell.SOLID);
        PathFinder search = run(grid, 0, 1, 0, 6, 3, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "got " + search.path());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void aResumedSearchFindsTheRouteAndKeepsWhatItHad() {
        Grid grid = chasm(new Grid(), 3, 5);
        PathFinder search = new PathFinder(grid, -15, 1, 0, 15, 1, 0, 10, 1.0, false);
        while (search.step(1000) == PathFinder.State.RUNNING) {
            // up to its limit
        }
        assertEquals(PathFinder.State.FAILED, search.state());
        assertTrue(search.gaveUp());
        int had = search.visited();
        search.resume(50_000, 2.0);
        while (search.step(1000) == PathFinder.State.RUNNING) {
            // to the end
        }
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
        assertTrue(search.visited() >= had);
    }

    @Test
    void jumpsAFourBlockGap() {
        PathFinder search = run(chasm(new Grid(), 3, 6), 0, 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void jumpsAThreeBlockGapUpABlock() {
        PathFinder search = run(raised(chasm(new Grid(), 3, 5), 6), 0, 1, 0, 10, 2, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "got " + search.path());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void jumpsInAThreeHighTunnel() {
        Grid grid = chasm(new Grid(), 3, 5);
        for (int x = 0; x <= 8; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 4, z, Cell.SOLID);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "got " + search.path());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void hopsAOneBlockGapInATwoHighTunnel() {
        Grid grid = chasm(new Grid(), 3, 3);
        for (int x = 0; x <= 8; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 3, z, Cell.SOLID);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FOUND, search.state(), () -> "got " + search.path());
        assertEquals(1, jumps(search.path()).size(), () -> "one jump, got " + search.path());
    }

    @Test
    void aLowCeilingLeavesNoRoomToJump() {
        Grid grid = chasm(new Grid(), 3, 5);
        for (int x = 0; x <= 8; x++) {
            for (int z = -SIZE; z <= SIZE; z++) {
                grid.set(x, 3, z, Cell.SOLID);
            }
        }
        PathFinder search = run(grid, 0, 1, 0, 10, 1, 0, false);
        assertEquals(PathFinder.State.FAILED, search.state(), () -> "got " + search.path());
    }

    @Test
    void walksRoundRatherThanJumpWhenThatIsJustAsQuick() {
        // A one-block hole in the floor right in front, with ground either side of it.
        Grid grid = new Grid();
        for (int y = -39; y <= 0; y++) {
            grid.set(3, y, 0, Cell.AIR);
        }
        List<PathFinder.Point> path = run(grid, 0, 0, 10, 0).path();
        assertEquals(0, pearls(path));
    }
}
