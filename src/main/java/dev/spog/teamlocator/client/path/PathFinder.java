package dev.spog.teamlocator.client.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * A* search for the quickest way a player can get from one block to another: walking, jumping up a
 * block, dropping down (a long fall costs more, for the damage), swimming, climbing, and throwing an
 * ender pearl through a gap too small to walk through.
 *
 * <p>The search is incremental: {@link #step} expands a bounded number of positions and returns, so
 * the caller can spread a long search over several ticks instead of stalling a frame. It only reads
 * the world through {@link Terrain}, and never leaves loaded chunks.
 *
 * <p><b>Positions.</b> A node is the block the player's feet are in. Its floor is the height they
 * stand at, which is not always the bottom of that block: a slab or carpet in the block raises it, and
 * standing on a fence lifts it half a block into the one above.
 *
 * <p><b>Partial blocks.</b> Whether the body fits depends on which way the player is going: a door,
 * pane or open trapdoor along one side of a block can be walked past alongside it, but not through.
 * Every collision box in the way is projected across the direction of travel, and the player fits if
 * what is left open is at least as wide as they are.
 *
 * <p><b>Pearl gaps.</b> A pearl is 0.25 blocks across, so it fits through a gap a player cannot: a
 * one-block hole in a wall, the space between a slab and the block above it, the slit beside a door
 * or a pane, and so on. From a position up against a wall the search looks straight into it at feet,
 * head and above-head height, across the whole width of the block, for a gap up to
 * {@value #PEARL_REACH} blocks deep that a pearl can pass through, and links the position to where
 * the player would stand just past it. Pearling costs more than walking the same
 * distance, so a route only uses one when walking round is longer. Only a way the player cannot walk
 * is pearled: a carpet, a slab or a stair in front of them is something to walk over, not a gap.
 *
 * <p><b>Climbing.</b> A wall too tall to jump can be climbed with a pearl thrown up onto it, up to
 * {@value #CLIMB_HEIGHT} blocks, when the pearl has room to go up past the player and over the lip.
 * A taller wall with ledges is climbed a ledge at a time: each throw is its own step of the route.
 *
 * <p><b>Long throws.</b> Where the way ahead is a wall, a long drop or water, real pearl flights are
 * traced out through the blocks at a fan of angles, and wherever one comes down on something to stand
 * on is linked to the position: across a ravine or a lake, over a wall, or up onto a far cliff.
 *
 * <p><b>Pearls are looked at last.</b> Every pearl costs at least {@link #PEARL} more than the
 * estimate, so a position's pearls are put off until the search has run out of anything cheaper. A
 * route that walks straight there never traces a single flight.
 *
 * <p><b>Speed.</b> The estimate of what is left never exceeds the real cost, so an unweighted search
 * finds the best route. The search can be weighted: a weight above 1 trusts the estimate more than the
 * cost so far, which finds a route after looking at a fraction of the positions, and that route never
 * costs more than the weight times the best.
 *
 * <p><b>Out of range.</b> A goal too far off to see is still headed for, and the route ends where it
 * reaches the edge: a set distance from a place, or the last of the loaded world. Of all the places
 * along that edge it picks the one with the least to pay, the way there and a straight line on from
 * it to the goal together, so it never aims for a spot it cannot get to.
 */
public final class PathFinder {
    public enum State { RUNNING, FOUND, FAILED }

    /**
     * A point on the route: the middle of a block, at the height the player stands. {@code pearl}
     * marks a point reached by pearling from the one before it rather than by walking, and the gap
     * is then the middle of the hole the pearl goes through, or of its flight. {@code jump} marks one
     * reached by a running jump across a gap, and the gap is then the top of the jump. {@code cost}
     * is what getting here from the point before costs.
     */
    public record Point(double x, double y, double z, boolean pearl,
                        double gapX, double gapY, double gapZ, double cost, boolean jump) {
        /** A point reached on foot, with no gap to go through. */
        public Point(double x, double y, double z, double cost) {
            this(x, y, z, false, Double.NaN, Double.NaN, Double.NaN, cost, false);
        }
    }

    static final double PLAYER_HEIGHT = 1.8;
    /** Player width; a block part that leaves this much free beside it does not block the body. */
    static final double PLAYER_WIDTH = 0.6;
    /** The height a player walks up without jumping: a slab, a carpet, a path block. */
    static final double STEP_HEIGHT = 0.6;
    static final double JUMP_HEIGHT = 1.25;
    /** The furthest a player falls without taking damage. */
    static final int SAFE_DROP = 3;
    /** The furthest fall onto solid ground a route takes as a rule; much further and it would kill. */
    static final int MAX_FALL = 20;
    /**
     * The furthest fall into water a route takes, which does no damage at any height, and onto solid
     * ground when the search has been told there is no better way down.
     */
    static final int MAX_WATER_FALL = 64;
    /** How far under someone in the air the ground is looked for: the height of the world. */
    private static final int MAX_GROUND_SEARCH = 384;
    /** The deepest wall, in blocks, a pearl is thrown through: about as far as one flies level. */
    static final int PEARL_REACH = 10;
    /**
     * The highest a pearl is thrown up onto a wall, in blocks. A pearl thrown straight up peaks about
     * 30 above the thrower's feet, and it has to get over the lip; a taller wall is climbed in stages,
     * from one ledge to the next.
     */
    static final int CLIMB_HEIGHT = 28;
    /**
     * The widest gap, in blocks, a running jump is taken across on the level or going down. Wider
     * jumps can be made, but not reliably enough to send someone over a drop.
     */
    static final int PARKOUR_GAP = 4;
    /** The widest gap a running jump is taken across while also going up a block. */
    static final int PARKOUR_GAP_UP = 3;
    /**
     * The widest gap crossed with only room to stand above it: under a two-high ceiling the player
     * hits their head as they jump, so only a block's gap, which a sprint carries them over anyway.
     */
    static final int PARKOUR_GAP_LOW = 1;
    /**
     * The room above the floor a full running jump needs: the body on top of a block's rise. A
     * three-high tunnel has it; the very top of the jump grazing the ceiling makes no difference.
     */
    private static final double JUMP_ROOM = 1.0 + PLAYER_HEIGHT;
    /** How far onto the top of a wall, in blocks from its face, a climbing pearl may land. */
    static final int CLIMB_REACH = 3;
    /** Half the pearl's size, used to fit it through a gap. */
    private static final double PEARL_HALF = 0.125;
    /**
     * Where in a block a pearl is tried, as fractions of it: these heights, and the same positions
     * across the block, so a gap is found wherever in the block it is.
     */
    private static final double[] PEARL_STEPS = {0.125, 0.25, 0.375, 0.5, 0.625, 0.75, 0.875};
    private static final int STEPS = PEARL_STEPS.length;
    /** How far above the player's feet a thrown pearl starts. */
    private static final double THROW_HEIGHT = 1.52;
    /** A thrown pearl's speed, in blocks a tick, its gravity, and the drag on it each tick. */
    private static final double THROW_SPEED = 1.5;
    private static final double THROW_GRAVITY = 0.03;
    private static final double THROW_DRAG = 0.99;
    /** How far below where it was thrown a pearl's flight is traced. */
    private static final double THROW_DROP = 64;
    /** The angles long throws are tried at, in degrees above level. */
    private static final double[] THROW_PITCHES = {
            -45, -30, -20, -10, -5, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85};
    /**
     * For each angle in {@link #THROW_PITCHES}, a pearl's flight as distance along and height above
     * where it left the hand, alternating, every {@link #SAMPLES_A_TICK}th of a tick: never much over
     * a block apart.
     */
    private static final double[][] FLIGHTS = flights();
    private static final int SAMPLES_A_TICK = 2;
    /** The most flights one search traces, which keeps a walled-in search from spending its time here. */
    private static final int MAX_FLIGHTS = 150_000;

    /** Costs, in roughly the time it takes to walk one block. */
    private static final double WALK = 1.0;
    private static final double DIAGONAL = Math.sqrt(2.0);
    private static final double JUMP = 0.5;
    private static final double DROP_PER_BLOCK = 0.25;
    /** Extra for each block fallen past a safe drop, for the health it costs. */
    private static final double FALL_DAMAGE = 0.5;
    private static final double SWIM = 2.0;
    private static final double CLIMB = 1.5;
    /**
     * A running jump across a gap, on top of the distance and the jump: a little for the risk, and a
     * little more for each block wider. Far less than a pearl, which no one throws over a gap they
     * could jump.
     */
    private static final double PARKOUR = 1.0;
    private static final double PARKOUR_PER_BLOCK = 0.5;
    /**
     * Throwing, waiting for the pearl to land, the damage and the pearl itself, on top of the distance
     * it covers. Charged as walking that distance too, so a pearl never looks cheaper than a short way
     * round, and throwing from further back saves nothing.
     */
    private static final double PEARL = 8.0;
    /** The extra for a long throw, which takes aim: a gap to pearl through is the surer way. */
    private static final double LONG_THROW = 2.0;
    /**
     * The extra for each tick a long throw is in the air, so of two that land about the same place the
     * flat one is thrown: it gets there seconds sooner and is much the easier to aim.
     */
    private static final double THROW_TICK = 0.05;

    private static final double EPS = 1.0e-4;

    /** Which way the body has to fit through a block: standing in it, or crossing it along X or Z. */
    private static final int ANY = 0;
    private static final int ALONG_X = 1;
    private static final int ALONG_Z = 2;

    private static final int[][] HORIZONTAL = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int ALL_WAYS = (1 << HORIZONTAL.length) - 1;

    private final Terrain terrain;
    private int maxNodes;
    private double weight;
    private final boolean usePearls;
    private final int maxFall;
    private int flightsLeft = MAX_FLIGHTS;
    /** Scratch space for {@link #clear}: the extents of the boxes in the way, across X and Z. */
    private double[] spansX = new double[32];
    private double[] spansZ = new double[32];
    private final LongTable<Void> floors = new LongTable<>(4096);
    private final LongTable<Node> nodes = new LongTable<>(4096);
    private final PriorityQueue<Open> open = new PriorityQueue<>();

    private final int gx;
    private final int gy;
    private final int gz;
    private final double goalFloor;
    /** Where the edge the route stops at is measured from, and how far off it is; see below. */
    private final int edgeX;
    private final int edgeZ;
    private final double edgeRange;

    private State state = State.RUNNING;
    private List<Point> path = List.of();
    private double pathCost = Double.POSITIVE_INFINITY;

    private static final class Node {
        final int x;
        final int y;
        final int z;
        final double floor;
        double cost = Double.POSITIVE_INFINITY;
        Node parent;
        boolean pearl;
        /** Reached by a running jump across a gap. */
        boolean jump;
        /** For a node reached by pearl, the middle of the gap the pearl goes through; by jump, its top. */
        double gapX;
        double gapY;
        double gapZ;
        boolean closed;
        /** The directions, as bits of {@link #HORIZONTAL}, the player can walk on from here. */
        int walks;
        /** Those of them that are plain walking: not a long drop, and not into water. */
        int strolls;

        Node(int x, int y, int z, double floor) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.floor = floor;
        }
    }

    /**
     * A queued position, best first, and among equals the one with the least left to go. The numbers
     * are fixed when it is queued: a cheaper way to a position queues it again, and the older entry
     * is skipped when it comes up. {@code pearls} marks one for the position's pearls rather than the
     * position itself.
     */
    private record Open(double priority, double left, Node node, boolean pearls) implements Comparable<Open> {
        @Override
        public int compareTo(Open o) {
            int c = Double.compare(priority, o.priority);
            return c != 0 ? c : Double.compare(left, o.left);
        }
    }

    /** Traces where a pearl goes at each angle of {@link #THROW_PITCHES}. */
    private static double[][] flights() {
        double[][] out = new double[THROW_PITCHES.length][];
        for (int p = 0; p < out.length; p++) {
            double pitch = Math.toRadians(THROW_PITCHES[p]);
            double along = THROW_SPEED * Math.cos(pitch);
            double up = THROW_SPEED * Math.sin(pitch);
            double x = 0;
            double y = 0;
            List<Double> line = new ArrayList<>();
            while (y > -THROW_DROP) {
                up = (up - THROW_GRAVITY) * THROW_DRAG;
                along *= THROW_DRAG;
                line.add(x + along / 2);
                line.add(y + up / 2);
                x += along;
                y += up;
                line.add(x);
                line.add(y);
            }
            out[p] = line.stream().mapToDouble(Double::doubleValue).toArray();
        }
        return out;
    }

    /**
     * Prepares a search between two block positions, usually where each player's feet are. Either may
     * be a little off a standable spot (mid-jump, or in a block with an odd shape), or high in the air:
     * each is moved to the nearest one in a small area, or else the ground under it, and the search
     * fails at once if there is none.
     *
     * @param maxNodes the most positions to visit before giving up on a route
     * @param weight   how far to trust the distance to the goal: 1 finds the best route, more
     *                 finds a near-best one much sooner
     * @param pearls   whether the route may pearl through gaps
     */
    public PathFinder(Terrain terrain, int sx, int sy, int sz, int gx, int gy, int gz, int maxNodes,
                      double weight, boolean pearls) {
        this(terrain, sx, sy, sz, gx, gy, gz, 0, 0, Double.POSITIVE_INFINITY, maxNodes, weight, pearls);
    }

    /**
     * Prepares a search for the way towards a goal that need not be loaded, which ends at the first
     * position {@code edgeRange} across from {@code edgeX, edgeZ}, or beside what is not loaded.
     */
    public PathFinder(Terrain terrain, int sx, int sy, int sz, int gx, int gy, int gz, int edgeX, int edgeZ,
                      double edgeRange, int maxNodes, double weight, boolean pearls) {
        this(terrain, sx, sy, sz, gx, gy, gz, edgeX, edgeZ, edgeRange, maxNodes, weight, pearls, MAX_FALL);
    }

    /**
     * The same, taking falls onto solid ground of up to {@code maxFall} blocks, which past
     * {@link #MAX_FALL} may kill: for when there is no other way down.
     */
    public PathFinder(Terrain terrain, int sx, int sy, int sz, int gx, int gy, int gz, int edgeX, int edgeZ,
                      double edgeRange, int maxNodes, double weight, boolean pearls, int maxFall) {
        this.terrain = terrain;
        this.maxNodes = maxNodes;
        this.weight = weight;
        this.usePearls = pearls;
        this.maxFall = maxFall;
        this.edgeX = edgeX;
        this.edgeZ = edgeZ;
        this.edgeRange = edgeRange;
        boolean toEdge = edgeRange != Double.POSITIVE_INFINITY;
        int[] start = nearestNode(sx, sy, sz);
        int[] goal = toEdge ? new int[] {gx, gy, gz} : nearestNode(gx, gy, gz);
        if (start == null || goal == null) {
            this.gx = gx;
            this.gy = gy;
            this.gz = gz;
            goalFloor = gy;
            state = State.FAILED;
            return;
        }
        this.gx = goal[0];
        this.gy = goal[1];
        this.gz = goal[2];
        goalFloor = toEdge ? gy : floor(goal[0], goal[1], goal[2]);
        Node first = node(start[0], start[1], start[2], floor(start[0], start[1], start[2]));
        first.cost = 0;
        double left = heuristic(first);
        open.add(new Open(weight * left, left, first, false));
    }

    public State state() {
        return state;
    }

    /** The route, start first, once {@link #state} is {@link State#FOUND}; empty otherwise. */
    public List<Point> path() {
        return path;
    }

    /** What the route costs to follow, in about the time it takes to walk a block; infinite if none. */
    public double pathCost() {
        return pathCost;
    }

    /** How many positions the search has looked at so far. */
    public int visited() {
        return nodes.size();
    }

    /** Whether the search stopped at its limit of positions, so a route may still exist. */
    public boolean gaveUp() {
        return nodes.size() > maxNodes;
    }

    /**
     * Carries on a search that stopped at its limit of positions, with a new limit and weight and
     * everything it has found so far. The route it ends up with is only as good as the highest
     * weight it has run at.
     */
    public void resume(int maxNodes, double weight) {
        this.maxNodes = maxNodes;
        this.weight = weight;
        List<Open> queued = new ArrayList<>(open);
        open.clear();
        for (Open o : queued) {
            Node n = o.node();
            if (o.pearls()) {
                open.add(new Open(n.cost + PEARL + weight * o.left(), o.left(), n, true));
            } else if (!n.closed) {
                open.add(new Open(n.cost + weight * o.left(), o.left(), n, false));
            }
        }
        state = State.RUNNING;
    }

    /**
     * Runs the search for up to {@code expansions} positions, a pearl's flight counting as one.
     *
     * @return the state afterwards; {@link State#RUNNING} means call again
     */
    public State step(int expansions) {
        for (int i = 0; i < expansions && state == State.RUNNING; i++) {
            Open next = open.poll();
            if (next == null) {
                state = State.FAILED;
                break;
            }
            Node n = next.node();
            if (next.pearls()) {
                int before = flightsLeft;
                pearls(n);
                i += before - flightsLeft;
                continue;
            }
            if (n.closed) {
                continue;
            }
            n.closed = true;
            if ((Math.abs(n.x - gx) <= 1 && Math.abs(n.y - gy) <= 1 && Math.abs(n.z - gz) <= 1) || atEdge(n)) {
                path = trace(n);
                pathCost = n.cost;
                state = State.FOUND;
                break;
            }
            expand(n);
            if (nodes.size() > maxNodes) {
                state = State.FAILED;
            }
        }
        return state;
    }

    /** Whether a search for the way towards a far goal has got as far as it can see. */
    private boolean atEdge(Node n) {
        if (edgeRange == Double.POSITIVE_INFINITY) {
            return false;
        }
        double dx = n.x - edgeX;
        double dz = n.z - edgeZ;
        return dx * dx + dz * dz >= edgeRange * edgeRange
                || !terrain.loaded(n.x + 1, n.z) || !terrain.loaded(n.x - 1, n.z)
                || !terrain.loaded(n.x, n.z + 1) || !terrain.loaded(n.x, n.z - 1);
    }

    private void expand(Node n) {
        Cell here = terrain.cell(n.x, n.y, n.z);
        boolean swimming = here.water();
        double f = n.floor;

        for (int dir = 0; dir < HORIZONTAL.length; dir++) {
            int dx = HORIZONTAL[dir][0];
            int dz = HORIZONTAL[dir][1];
            boolean diagonal = dx != 0 && dz != 0;
            int axis = diagonal ? ANY : dx != 0 ? ALONG_X : ALONG_Z;
            // Cutting a corner needs both blocks beside it to be open, or the player snags on one.
            // What lies low in them, like a carpet, is walked over, not snagged on.
            if (diagonal && (!clear(n.x + dx, n.z, f + STEP_HEIGHT, f + PLAYER_HEIGHT, ANY)
                    || !clear(n.x, n.z + dz, f + STEP_HEIGHT, f + PLAYER_HEIGHT, ANY))) {
                continue;
            }
            int nx = n.x + dx;
            int nz = n.z + dz;
            // The highest position in the next column the player can reach. Anything under it is
            // shut off by the block it stands on.
            for (int ty = n.y + 1; ty >= n.y - MAX_WATER_FALL; ty--) {
                double tf = floor(nx, ty, nz);
                if (Double.isNaN(tf)) {
                    // Nothing to stand on here. Below the level they left, a solid block ends the
                    // fall: the player would have landed on top of it, which was the row above.
                    if (ty <= n.y && top(terrain.cell(nx, ty, nz)) > STEP_HEIGHT + EPS) {
                        break;
                    }
                    continue;
                }
                double rise = tf - f;
                double cost = diagonal ? DIAGONAL : WALK;
                boolean stroll = true;
                if (rise > JUMP_HEIGHT + EPS) {
                    break;
                }
                double tread = rise > STEP_HEIGHT + EPS && !diagonal ? tread(nx, nz, tf, f, dx, dz) : -1;
                if (tread >= 0) {
                    // A stair going up the way they walk: two steps, with no need to jump.
                    if (!clear(n.x, n.z, f, tread + PLAYER_HEIGHT, ANY)
                            || !clear(nx, nz, tf, tf + PLAYER_HEIGHT, axis)) {
                        break;
                    }
                } else if (rise > STEP_HEIGHT + EPS) {
                    // A jump: up in their own column, then across at the new height.
                    if (!clear(n.x, n.z, f, tf + PLAYER_HEIGHT, ANY)
                            || !clear(n.x, n.z, tf, tf + PLAYER_HEIGHT, axis)
                            || !clear(nx, nz, tf, tf + PLAYER_HEIGHT, axis)) {
                        break;
                    }
                    cost += JUMP;
                } else if (rise < -STEP_HEIGHT - EPS) {
                    // A drop: across at the height they stood, then down the next column.
                    double fall = -rise;
                    boolean water = terrain.cell(nx, ty, nz).water();
                    if ((!water && fall > maxFall + EPS)
                            || !clear(n.x, n.z, f, f + PLAYER_HEIGHT, axis)
                            || !clear(nx, nz, f, f + PLAYER_HEIGHT, axis)
                            || !clear(nx, nz, tf, f + PLAYER_HEIGHT, ANY)) {
                        break;
                    }
                    cost += fall * DROP_PER_BLOCK;
                    if (!water && fall > SAFE_DROP + 0.5) {
                        cost += (fall - SAFE_DROP) * FALL_DAMAGE;
                        stroll = false;
                    }
                } else {
                    // Level, or a step: out of this block and into the next, both the way they go.
                    double across = Math.max(f, tf);
                    if (!clear(n.x, n.z, across, across + PLAYER_HEIGHT, axis)
                            || !clear(nx, nz, tf, tf + PLAYER_HEIGHT, axis)) {
                        break;
                    }
                }
                if (swimming || terrain.cell(nx, ty, nz).water()) {
                    cost *= SWIM;
                    stroll = false;
                }
                n.walks |= 1 << dir;
                if (stroll) {
                    n.strolls |= 1 << dir;
                }
                relax(n, nx, ty, nz, tf, cost);
                break;
            }
        }

        // Straight up and down a ladder, vine or water column.
        for (int dy = -1; dy <= 1; dy += 2) {
            int ty = n.y + dy;
            Cell target = terrain.cell(n.x, ty, n.z);
            boolean moves = dy > 0
                    ? (here.climbable() || here.water()) && (target.climbable() || target.water())
                    : target.climbable() || target.water();
            if (moves) {
                double tf = floor(n.x, ty, n.z);
                if (!Double.isNaN(tf)) {
                    relax(n, n.x, ty, n.z, tf, here.water() ? SWIM : CLIMB);
                }
            }
        }

        if (!swimming) {
            for (int dir = 0; dir < 4; dir++) {
                jumps(n, HORIZONTAL[dir][0], HORIZONTAL[dir][1]);
            }
        }

        // Open ground has nothing to throw a pearl over, which leaves most positions out, cheaply.
        if (!swimming && usePearls && n.strolls != ALL_WAYS) {
            double left = heuristic(n);
            open.add(new Open(n.cost + PEARL + weight * left, left, n, true));
        }
    }

    /**
     * Links {@code n} to the places straight ahead a running jump reaches across a gap: up to
     * {@link #PARKOUR_GAP} blocks of it on the level or landing up to {@link #SAFE_DROP} lower, or
     * {@link #PARKOUR_GAP_UP} landing a block higher, given {@link #JUMP_ROOM} above the way; with
     * only room to stand, {@link #PARKOUR_GAP_LOW} and not up. Only over a real gap: ground in front
     * at the player's height is walked, and from a dip in front, one a jump gets back out of, only
     * what is too high to reach from the dip is worth jumping to. Rough ground is full of those, and
     * looking for jumps from every step down of a hillside is most of what a jump search would cost.
     */
    private void jumps(Node n, int dx, int dz) {
        double f = n.floor;
        double ahead = floorAhead(n.x + dx, n.y, n.z + dz, f);
        if (ahead >= f - STEP_HEIGHT - EPS) {
            return;
        }
        boolean dip = !Double.isNaN(ahead);
        double above = dip ? ahead + JUMP_HEIGHT : Double.NEGATIVE_INFINITY;
        int axis = dx != 0 ? ALONG_X : ALONG_Z;
        // Full room for the jump while it lasts, else only room to stand: a short hop.
        boolean room = true;
        double top = f + JUMP_ROOM;
        if (!clear(n.x, n.z, f, top, ANY)) {
            room = false;
            top = f + PLAYER_HEIGHT;
            if (!clear(n.x, n.z, f, top, ANY)) {
                return;
            }
        }
        for (int d = 2; d <= PARKOUR_GAP + 1; d++) {
            if (room && !clear(n.x + dx * (d - 1), n.z + dz * (d - 1), f, top, axis)) {
                // The ceiling comes down over the gap: from here on it is a short hop at most.
                room = false;
                top = f + PLAYER_HEIGHT;
            }
            if (!room && d - 1 > PARKOUR_GAP_LOW) {
                return;
            }
            // The block just jumped over has to be open all the way through the jump.
            if (!clear(n.x + dx * (d - 1), n.z + dz * (d - 1), f, top, axis)) {
                return;
            }
            int lx = n.x + dx * d;
            int lz = n.z + dz * d;
            for (int ty = n.y + 1; ty >= (dip ? n.y : n.y - SAFE_DROP); ty--) {
                double tf = floor(lx, ty, lz);
                if (Double.isNaN(tf)) {
                    if (ty <= n.y && top(terrain.cell(lx, ty, lz)) > STEP_HEIGHT + EPS) {
                        break;
                    }
                    continue;
                }
                double rise = tf - f;
                boolean up = rise > STEP_HEIGHT + EPS;
                int gap = !room ? PARKOUR_GAP_LOW : up ? PARKOUR_GAP_UP : PARKOUR_GAP;
                if (rise > 1.0 + EPS || tf <= above + EPS || (up && !room) || d - 1 > gap
                        || terrain.cell(lx, ty, lz).water()
                        || !clear(lx, lz, tf, Math.max(top, tf + PLAYER_HEIGHT), axis)) {
                    break;
                }
                double cost = distance(d, 0, rise) + JUMP + PARKOUR + PARKOUR_PER_BLOCK * (d - 2);
                Node to = relax(n, lx, ty, lz, tf, cost);
                if (to != null) {
                    to.jump = true;
                    to.gapX = n.x + 0.5 + dx * d / 2.0;
                    to.gapY = Math.max(f, tf) + 1.0;
                    to.gapZ = n.z + 0.5 + dz * d / 2.0;
                }
                break;
            }
        }
    }

    /**
     * The dry floor in the next column that is walked to from {@code level}: within a step up, or low
     * enough down that a jump gets back out of it. NaN if there is none, which makes it a gap.
     */
    private double floorAhead(int x, int y, int z, double level) {
        for (int ty = y + 1; ty >= y - 1; ty--) {
            double tf = floor(x, ty, z);
            if (!Double.isNaN(tf) && tf <= level + STEP_HEIGHT + EPS && tf >= level - JUMP_HEIGHT - EPS
                    && !terrain.cell(x, ty, z).water()) {
                return tf;
            }
        }
        return Double.NaN;
    }

    /**
     * How high a player stands partway onto the stair they reach walking along {@code dx, dz}, with
     * {@code floor} being the top of it; or -1 if this is no stair going that way, or too big a step
     * from {@code from}. What matters is the side they come to: low enough to step onto, with the
     * rest of the block a second step up from there.
     */
    private double tread(int x, int z, double floor, double from, int dx, int dz) {
        int row = (int) Math.floor(floor - EPS);
        double[] b = terrain.cell(x, row, z).boxes();
        double near = -1;
        for (int i = 0; i < b.length; i += 6) {
            boolean atSide = dx > 0 ? b[i] < EPS
                    : dx < 0 ? b[i + 3] > 1 - EPS
                    : dz > 0 ? b[i + 2] < EPS
                    : b[i + 5] > 1 - EPS;
            if (atSide) {
                near = Math.max(near, b[i + 4]);
            }
        }
        double tread = row + near;
        return near > 0 && tread - from <= STEP_HEIGHT + EPS && floor - tread <= STEP_HEIGHT + EPS ? tread : -1;
    }

    /**
     * Links {@code n} to where a pearl would take the player, in the directions they cannot walk.
     * Only from up against what stops them: a pearl is charged its distance, so throwing from further
     * back never beats walking up to it first.
     */
    private void pearls(Node n) {
        for (int d = 0; d < 4; d++) {
            if ((n.walks & (1 << d)) == 0) {
                int dx = HORIZONTAL[d][0];
                int dz = HORIZONTAL[d][1];
                gaps(n, dx, dz);
                climbs(n, dx, dz);
            }
        }
        longThrows(n);
    }

    /**
     * Whether the player walks across a column at about the height of {@code n}: with room for them,
     * whatever lies low in it, or over something they step or jump onto with room above it.
     */
    private boolean walkedOver(Node n, int x, int z, int axis) {
        double f = n.floor;
        if (clear(x, z, f, f + PLAYER_HEIGHT, axis)) {
            return true;
        }
        for (int ty = n.y; ty <= n.y + 1; ty++) {
            double tf = floor(x, ty, z);
            if (!Double.isNaN(tf) && tf - f <= JUMP_HEIGHT + EPS && tf - f >= -STEP_HEIGHT - EPS
                    && clear(x, z, tf, tf + PLAYER_HEIGHT, axis)) {
                return true;
            }
        }
        return false;
    }

    /** Links {@code n} to where a pearl thrown straight ahead through a small gap would land. */
    private void gaps(Node n, int dx, int dz) {
        int axis = dx != 0 ? ALONG_X : ALONG_Z;
        for (int row = n.y; row <= n.y + 2; row++) {
            long windows = -1L >>> (64 - STEPS * STEPS);
            for (int k = 1; k <= PEARL_REACH; k++) {
                int cx = n.x + dx * k;
                int cz = n.z + dz * k;
                Cell c = terrain.cell(cx, row, cz);
                // The pearl keeps one line all the way through the gap.
                windows &= pearlWindows(c, dx != 0);
                if (windows == 0) {
                    break;
                }
                // Still a hole, not open air: the player cannot get through here, and something is
                // beside or over the pearl's way. Long throws see to everything else.
                boolean hole = !walkedOver(n, cx, cz, axis)
                        && (c.boxCount() > 0 || terrain.cell(cx, row + 1, cz).boxCount() > 0);
                if (!hole) {
                    break; // through the wall: the landing was the block before this one
                }
                int lx = n.x + dx * (k + 1);
                int lz = n.z + dz * (k + 1);
                for (int ty = row; ty >= row - MAX_FALL; ty--) {
                    double tf = floor(lx, ty, lz);
                    if (Double.isNaN(tf)) {
                        if (top(terrain.cell(lx, ty, lz)) > STEP_HEIGHT + EPS) {
                            break;
                        }
                        continue;
                    }
                    Node to = relax(n, lx, ty, lz, tf, PEARL + distance(k + 1, 0, tf - n.floor));
                    if (to != null) {
                        // Through the middle of the gap's length, at the opening nearest the
                        // middle of the block: where the slit actually is, not the block centre.
                        int w = centralWindow(windows);
                        double across = PEARL_STEPS[w / STEPS];
                        double along = (1 + k) / 2.0;
                        to.pearl = true;
                        to.gapX = dx != 0 ? n.x + 0.5 + dx * along : n.x + across;
                        to.gapY = row + PEARL_STEPS[w % STEPS];
                        to.gapZ = dx != 0 ? n.z + across : n.z + 0.5 + dz * along;
                    }
                    break;
                }
            }
        }
    }

    /**
     * Links {@code n} to where real flights land, thrown from the middle of its block in each
     * direction it cannot simply walk that heads anything like towards the goal.
     */
    private void longThrows(Node n) {
        for (int d = 0; d < HORIZONTAL.length; d++) {
            int dx = HORIZONTAL[d][0];
            int dz = HORIZONTAL[d][1];
            if ((n.strolls & (1 << d)) != 0 || dx * (gx - n.x) + dz * (gz - n.z) < 0) {
                continue;
            }
            double scale = dx != 0 && dz != 0 ? 1 / DIAGONAL : 1;
            for (double[] flight : FLIGHTS) {
                if (flightsLeft-- <= 0) {
                    return;
                }
                fly(n, flight, dx * scale, dz * scale);
            }
        }
    }

    /** Follows one flight until it hits something, and links {@code n} to where it comes down. */
    private void fly(Node n, double[] flight, double ux, double uz) {
        double fromX = n.x + 0.5;
        double fromZ = n.z + 0.5;
        double fromY = n.floor + THROW_HEIGHT;
        double lastY = fromY;
        int bx = n.x;
        int by = (int) Math.floor(fromY);
        int bz = n.z;
        Cell c = terrain.cell(bx, by, bz);
        for (int i = 0; i < flight.length; i += 2) {
            double x = fromX + ux * flight[i];
            double y = fromY + flight[i + 1];
            double z = fromZ + uz * flight[i];
            int cx = (int) Math.floor(x);
            int cy = (int) Math.floor(y);
            int cz = (int) Math.floor(z);
            if (cx != bx || cy != by || cz != bz) {
                bx = cx;
                by = cy;
                bz = cz;
                c = terrain.cell(bx, by, bz);
            }
            if (c.hazard()) {
                return;
            }
            // Coming down onto water ends a flight as surely as ground does: it barely goes on.
            double top = c.water() ? 1 : hit(c, x - bx, y - by, z - bz);
            if (top >= 0) {
                // Against the side of something, the pearl leaves the player on its face.
                if (c.water() || lastY >= by + top - EPS) {
                    land(n, flight, i, ux, uz, bx, by, bz);
                }
                return;
            }
            lastY = y;
        }
    }

    /** Links {@code n} to the place on or just above the block a flight came down on. */
    private void land(Node n, double[] flight, int end, double ux, double uz, int x, int y, int z) {
        int ty = y;
        double tf = floor(x, ty, z);
        if (Double.isNaN(tf)) {
            ty = y + 1;
            tf = floor(x, ty, z);
        }
        if (Double.isNaN(tf)) {
            return;
        }
        double ticks = end / 2.0 / SAMPLES_A_TICK;
        double step = PEARL + LONG_THROW + ticks * THROW_TICK + distance(x - n.x, z - n.z, tf - n.floor);
        Node to = relax(n, x, ty, z, tf, step);
        if (to != null) {
            // Half way through its flight, so the arc drawn is the shape of the throw.
            int middle = end / 4 * 2;
            to.pearl = true;
            to.gapX = n.x + 0.5 + ux * flight[middle];
            to.gapY = n.floor + THROW_HEIGHT + flight[middle + 1];
            to.gapZ = n.z + 0.5 + uz * flight[middle];
        }
    }

    /** The top of the box a pearl at this point in a block is touching, or -1 if there is none. */
    private static double hit(Cell c, double x, double y, double z) {
        double[] b = c.boxes();
        for (int i = 0; i < b.length; i += 6) {
            if (x > b[i] - PEARL_HALF && x < b[i + 3] + PEARL_HALF
                    && y > b[i + 1] - PEARL_HALF && y < b[i + 4] + PEARL_HALF
                    && z > b[i + 2] - PEARL_HALF && z < b[i + 5] + PEARL_HALF) {
                return b[i + 4];
            }
        }
        return -1;
    }

    /**
     * Links {@code n}, up against a wall, to the places on top of it a pearl thrown up could land:
     * the lowest standing spot in each of the next {@link #CLIMB_REACH} columns that is too high to
     * jump to, up to {@link #CLIMB_HEIGHT} above. The pearl needs open air above the player's head
     * up to the lip and across the top to where it lands; the arc is drawn through the lip.
     */
    private void climbs(Node n, int dx, int dz) {
        double f = n.floor;
        int headRow = (int) Math.floor(f + PLAYER_HEIGHT);
        for (int k = 1; k <= CLIMB_REACH; k++) {
            int lx = n.x + dx * k;
            int lz = n.z + dz * k;
            for (int ty = n.y + 2; ty <= n.y + CLIMB_HEIGHT; ty++) {
                double tf = floor(lx, ty, lz);
                if (Double.isNaN(tf) || tf - f <= JUMP_HEIGHT + EPS) {
                    continue;
                }
                if (pearlCanClimb(n, dx, dz, k, headRow, ty)) {
                    double rise = tf - f;
                    Node to = relax(n, lx, ty, lz, tf, PEARL + Math.sqrt(k * k + rise * rise) * WALK);
                    if (to != null) {
                        // Over the lip: the top of the face the pearl goes up, where it tips over.
                        to.pearl = true;
                        to.gapX = n.x + 0.5 + dx * 0.5;
                        to.gapY = tf + 1.0;
                        to.gapZ = n.z + 0.5 + dz * 0.5;
                    }
                }
                break; // the lowest spot in this column; anything higher is a further throw
            }
        }
    }

    /**
     * Whether a pearl thrown up from {@code n} has room to land at row {@code ty}, {@code k} columns
     * on: open air in the player's own column from above their head to two rows over the landing,
     * and over the top of the wall from there to the landing column.
     */
    private boolean pearlCanClimb(Node n, int dx, int dz, int k, int headRow, int ty) {
        for (int y = headRow; y <= ty + 1; y++) {
            if (terrain.cell(n.x, y, n.z).boxCount() > 0) {
                return false;
            }
        }
        // The columns crossed before the landing one, whose own room is already known: anything in
        // the way there means the lip is higher than where the pearl lands.
        for (int i = 1; i < k; i++) {
            int cx = n.x + dx * i;
            int cz = n.z + dz * i;
            if (terrain.cell(cx, ty, cz).boxCount() > 0 || terrain.cell(cx, ty + 1, cz).boxCount() > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Where a pearl flying through this block along X or Z passes without touching any of its
     * collision boxes: a bit for each pair of {@link #PEARL_STEPS} across the block and up it,
     * numbered {@code across * STEPS + up}.
     */
    private static long pearlWindows(Cell c, boolean alongX) {
        long mask = 0;
        double[] b = c.boxes();
        for (int a = 0; a < STEPS; a++) {
            double crossLo = PEARL_STEPS[a] - PEARL_HALF;
            double crossHi = PEARL_STEPS[a] + PEARL_HALF;
            for (int h = 0; h < STEPS; h++) {
                double lo = PEARL_STEPS[h] - PEARL_HALF;
                double hi = PEARL_STEPS[h] + PEARL_HALF;
                boolean free = true;
                for (int i = 0; i < b.length && free; i += 6) {
                    double crossMin = alongX ? b[i + 2] : b[i];
                    double crossMax = alongX ? b[i + 5] : b[i + 3];
                    if (crossMin < crossHi - EPS && crossMax > crossLo + EPS
                            && b[i + 1] < hi - EPS && b[i + 4] > lo + EPS) {
                        free = false;
                    }
                }
                if (free) {
                    mask |= 1L << (a * STEPS + h);
                }
            }
        }
        return mask;
    }

    /** Of the openings set in a mask, the one nearest the middle of the block. */
    private static int centralWindow(long windows) {
        int middle = STEPS / 2;
        int best = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int w = 0; w < STEPS * STEPS; w++) {
            if ((windows & (1L << w)) != 0) {
                int da = w / STEPS - middle;
                int dh = w % STEPS - middle;
                int distance = da * da + dh * dh;
                if (distance < bestDistance) {
                    best = w;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    /**
     * Records a cheaper way to a position, if this is one.
     *
     * @return the position's node when its way there changed, so a pearl can be noted on it, or
     *         {@code null} when the way it already had was as cheap
     */
    private Node relax(Node from, int x, int y, int z, double floor, double step) {
        Node to = node(x, y, z, floor);
        if (to.closed) {
            return null;
        }
        double cost = from.cost + step;
        if (cost >= to.cost - EPS) {
            return null;
        }
        to.cost = cost;
        to.parent = from;
        to.pearl = false;
        to.jump = false;
        double left = heuristic(to);
        open.add(new Open(cost + weight * left, left, to, false));
        return to;
    }

    /** The least the rest of the way from a position could cost. */
    private double heuristic(Node n) {
        return distance(n.x - gx, n.z - gz, goalFloor - n.floor);
    }

    /**
     * The least it costs to go this far, up or across, on any kind of move: eight-way walking across,
     * and at best a block of cost for a block of height going up. Going down counts for nothing, as a
     * drop is cheap and a pearl can fall any distance: charging for it is what would make the search
     * chase height and overlook a shorter way.
     */
    static double distance(int dx, int dz, double up) {
        int a = Math.abs(dx);
        int b = Math.abs(dz);
        return Math.max(Math.max(a, b) + (DIAGONAL - 1) * Math.min(a, b), up);
    }

    private Node node(int x, int y, int z, double floor) {
        long k = key(x, y, z);
        int slot = nodes.find(k);
        if (slot >= 0) {
            return nodes.object(slot);
        }
        Node n = new Node(x, y, z, floor);
        nodes.putObject(k, n);
        return n;
    }

    private static List<Point> trace(Node end) {
        List<Point> out = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            double cost = n.parent == null ? 0 : n.cost - n.parent.cost;
            out.add(n.pearl || n.jump
                    ? new Point(n.x + 0.5, n.floor, n.z + 0.5, n.pearl, n.gapX, n.gapY, n.gapZ, cost, n.jump)
                    : new Point(n.x + 0.5, n.floor, n.z + 0.5, cost));
        }
        Collections.reverse(out);
        return List.copyOf(out);
    }

    /**
     * The standable position nearest a block, looking a few blocks down first, then around, and last
     * all the way down to whatever someone in the air would land on.
     */
    private int[] nearestNode(int x, int y, int z) {
        for (int r = 0; r <= 2; r++) {
            for (int dy = 1; dy >= -4; dy--) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                            continue;
                        }
                        if (!Double.isNaN(floor(x + dx, y + dy, z + dz))) {
                            return new int[] {x + dx, y + dy, z + dz};
                        }
                    }
                }
            }
        }
        for (int ty = y - 5; ty >= y - MAX_GROUND_SEARCH; ty--) {
            if (!Double.isNaN(floor(x, ty, z))) {
                return new int[] {x, ty, z};
            }
            Cell c = terrain.cell(x, ty, z);
            if (c.hazard() || top(c) > STEP_HEIGHT + EPS) {
                return null;
            }
        }
        return null;
    }

    /**
     * The height a player stands at with their feet in this block, or NaN if they cannot stand there:
     * no floor (unless swimming or climbing), no room for their body, or something that hurts.
     */
    double floor(int x, int y, int z) {
        long k = key(x, y, z);
        int slot = floors.find(k);
        if (slot >= 0) {
            return floors.number(slot);
        }
        double f = computeFloor(x, y, z);
        floors.putNumber(k, f);
        return f;
    }

    private double computeFloor(int x, int y, int z) {
        if (!terrain.loaded(x, z)) {
            return Double.NaN;
        }
        Cell feet = terrain.cell(x, y, z);
        if (feet.hazard()) {
            return Double.NaN;
        }
        double base;
        double low = top(feet);
        if (low > STEP_HEIGHT + EPS) {
            return Double.NaN; // solid where the feet go
        }
        if (low >= 0) {
            base = y + low;
        } else {
            Cell below = terrain.cell(x, y - 1, z);
            double support = top(below);
            if (support >= 0 && !below.hazard()) {
                base = y - 1 + support;
            } else if (feet.water() || feet.climbable()) {
                base = y;
            } else {
                return Double.NaN;
            }
        }
        return clear(x, z, base, base + PLAYER_HEIGHT, ANY) ? base : Double.NaN;
    }

    /**
     * Whether a player's body fits in this column between two heights: crossing it along X or Z, or
     * standing in it ({@link #ANY}, which needs room one way or the other).
     */
    private boolean clear(int x, int z, double lo, double hi, int axis) {
        if (!terrain.loaded(x, z)) {
            return false;
        }
        int bottom = (int) Math.floor(lo + EPS);
        int topCell = (int) Math.floor(hi - EPS);
        int count = 0;
        for (int cy = bottom; cy <= topCell; cy++) {
            Cell c = terrain.cell(x, cy, z);
            if (c.hazard()) {
                return false;
            }
            if (c.door()) {
                continue;
            }
            double[] b = c.boxes();
            for (int i = 0; i < b.length; i += 6) {
                if (cy + b[i + 1] < hi - EPS && cy + b[i + 4] > lo + EPS) {
                    if (count * 2 + 2 > spansX.length) {
                        spansX = java.util.Arrays.copyOf(spansX, spansX.length * 2);
                        spansZ = java.util.Arrays.copyOf(spansZ, spansZ.length * 2);
                    }
                    spansX[count * 2] = b[i];
                    spansX[count * 2 + 1] = b[i + 3];
                    spansZ[count * 2] = b[i + 2];
                    spansZ[count * 2 + 1] = b[i + 5];
                    count++;
                }
            }
        }
        if (count == 0) {
            return true;
        }
        // Crossing along X, what matters is the room left across Z, and the other way about.
        return switch (axis) {
            case ALONG_X -> roomLeft(spansZ, count);
            case ALONG_Z -> roomLeft(spansX, count);
            default -> roomLeft(spansX, count) || roomLeft(spansZ, count);
        };
    }

    /**
     * Whether the spans, laid side by side across a block, leave an opening as wide as a player.
     * Sorts the spans it is given, in place.
     */
    private static boolean roomLeft(double[] spans, int count) {
        // Insertion sort by start: there are only ever a handful.
        for (int i = 1; i < count; i++) {
            double start = spans[i * 2];
            double end = spans[i * 2 + 1];
            int j = i - 1;
            while (j >= 0 && spans[j * 2] > start) {
                spans[(j + 1) * 2] = spans[j * 2];
                spans[(j + 1) * 2 + 1] = spans[j * 2 + 1];
                j--;
            }
            spans[(j + 1) * 2] = start;
            spans[(j + 1) * 2 + 1] = end;
        }
        double reached = 0;
        for (int i = 0; i < count; i++) {
            if (spans[i * 2] - reached >= PLAYER_WIDTH - EPS) {
                return true;
            }
            reached = Math.max(reached, spans[i * 2 + 1]);
        }
        return 1.0 - reached >= PLAYER_WIDTH - EPS;
    }

    /** The top of whatever in this block would carry or stop a player, or -1 if nothing would. */
    private static double top(Cell c) {
        if (c.door()) {
            return -1;
        }
        double top = -1;
        double[] b = c.boxes();
        for (int i = 0; i < b.length; i += 6) {
            if (blocksBody(b, i)) {
                top = Math.max(top, b[i + 4]);
            }
        }
        return top;
    }

    /**
     * Whether a box gets in a player's way. A thin part against one side of the block -- a ladder,
     * an open trapdoor -- leaves room for the player beside it, so it does not.
     */
    private static boolean blocksBody(double[] b, int i) {
        double freeX = Math.max(b[i], 1.0 - b[i + 3]);
        double freeZ = Math.max(b[i + 2], 1.0 - b[i + 5]);
        return freeX < PLAYER_WIDTH - EPS && freeZ < PLAYER_WIDTH - EPS;
    }

    static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
