package dev.spog.teamlocator.client.path;

import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.TrackedPos;
import dev.spog.teamlocator.client.WorldIdentity;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps a route to every teammate worked out ahead of time, so pressing the Show Paths key draws them
 * at once instead of waiting on a search.
 *
 * <p>A teammate past render distance, or in a chunk that is not loaded, has a route as far as the edge
 * of it, at the place along the edge that leaves the shortest way on to them. Their walking about
 * changes little from so far off, so it is you getting nearer the end that carries the route on.
 *
 * <p>Runs within a time budget for each tick, spent a little each frame: searches are spread over as
 * many frames as they need rather than holding up one. A teammate with no route showing gets far
 * more of it than keeping routes fresh does.
 *
 * <p>A route, once found, is kept until there is a better one. Nothing is thrown away because someone
 * moved: walking along it only trims it to start where you are, stepping off it searches only the way
 * back onto it, and the teammate moving searches only the way from its last stretch to where they are
 * now. Meanwhile the best route is searched for in the time left over, again and again while anyone is
 * moving, and it takes over when it is cheaper. It also takes over when it costs more than the one
 * showing could: being the best there is, that means the blocks have changed under the one showing.
 *
 * <p>The first route to a teammate comes from a search weighted to finish soon, which is never more
 * than {@link #QUICK_WEIGHT} times the cost of the best; that search only runs again when there is
 * nothing worth keeping, like after a teleport. Where that looks at too much, as open water and big
 * caves make it, it goes through {@link #QUICK_STAGES}, each surer of the way and less fussy about
 * the route, and the best route replaces what they find if it can. A fall that may kill is the last
 * of these, only for when no other way down was found.
 */
@Environment(EnvType.CLIENT)
public final class PathTracker {
    /** Search time allowed per tick, across all teammates. */
    private static final long BUDGET_NANOS = 2_000_000L;
    /** The same while the Show Paths key is held: the routes are being looked at, so hurry. */
    private static final long HELD_BUDGET_NANOS = 8_000_000L;
    /** The same while a teammate has no route to show at all. It is over as soon as they have one. */
    private static final long URGENT_BUDGET_NANOS = 15_000_000L;
    private static final long TICK_NANOS = 50_000_000L;
    /** Less search time than this is not worth starting on in a frame. */
    private static final long MIN_SLICE_NANOS = 250_000L;
    /** The furthest from the route, in blocks across, that a way back onto it is searched for. */
    private static final double REJOIN_RANGE = 16.0;
    /** How many points of the route are looked through for the one to rejoin it at. */
    private static final int REJOIN_POINTS = 64;
    /** How many points past the nearest one a rejoin aims for, so the line rejoins heading on. */
    private static final int REJOIN_AHEAD = 3;
    /** The most positions a search for the way back looks at before a full search takes over. */
    private static final int REJOIN_NODES = 4_000;
    /** Positions expanded between checks of the time budget. */
    private static final int BATCH = 32;
    /** The most positions one search looks at before deciding there is no route. */
    private static final int MAX_NODES = 60_000;
    /** How far the first, quick search trusts the distance to the teammate; see PathFinder. */
    private static final double QUICK_WEIGHT = 1.25;
    /** One try at a first route: how far it trusts the distance, how much it looks at, how far it falls. */
    private record Stage(double weight, int nodes, int maxFall) {
    }

    /** The tries at a first route, in order; each comes in when the one before looks at too much. */
    private static final Stage[] QUICK_STAGES = {
            new Stage(QUICK_WEIGHT, 8_000, PathFinder.MAX_FALL),
            new Stage(2.5, 20_000, PathFinder.MAX_FALL),
            new Stage(5.0, MAX_NODES, PathFinder.MAX_FALL),
            new Stage(5.0, MAX_NODES, PathFinder.MAX_WATER_FALL)};
    private static final int LAST_STAGE = QUICK_STAGES.length - 1;
    /** How much cheaper a route must be, in blocks' walk, to replace the one being followed. */
    private static final double WORTH_SWITCHING = 1.0;
    /** Minimum gap between searches for one teammate, in ticks, while either end moves. */
    private static final int MOVED_INTERVAL = 5;
    /** Gap after which the best route is searched for again even if nobody moved, in ticks. */
    private static final int REFRESH_INTERVAL = 100;
    /**
     * How close to a point on the route you must be to count as on it, in blocks across; and how
     * many points from its start are checked, since you only ever walk off the front of it.
     */
    private static final double ON_ROUTE = 1.5;
    private static final int ON_ROUTE_POINTS = 16;
    /** Gap before trying again after no route was found, in ticks. */
    private static final int FAILED_INTERVAL = 20;
    /** Teammates closer than this have no route drawn: they are right there. */
    private static final double MIN_DISTANCE = 3.0;
    /** How far you walk, in blocks, before a route to the edge of render distance is carried on. */
    private static final double EDGE_STEP = 16.0;

    /** What a running search is for. */
    private enum Kind {
        /** A route to the teammate, found fast, to show when nothing else is. */
        QUICK,
        /** The best route, to replace the one showing if it is better. */
        BEST,
        /** The way from you back onto the route showing, a few points ahead of its nearest one. */
        REJOIN,
        /** The way from the last stretch of the route showing to where the teammate is now. */
        EXTEND
    }

    private static final class Route {
        List<PathFinder.Point> points;
        /** A search for a whole route, and what it is for: quick or best. */
        PathFinder search;
        Kind kind;
        int searchX;
        int searchY;
        int searchZ;
        boolean searchPearls;
        /** A search to mend the route showing, and what it is for: rejoin or extend. */
        PathFinder patch;
        Kind patchKind;
        /**
         * The version of the route it mends, how many of the route's points come after the one it
         * joins at -- counted from the end, as you walking along the route trims it from the start --
         * and the block the route will then lead to.
         */
        int patchVersion;
        int patchLeft;
        long patchTo;
        /** Goes up when the route showing changes other than by being trimmed. */
        int version;
        long shownTo;
        /** Whether the search behind the shown route could use pearls. */
        boolean shownPearls;
        /** Whether nothing better is expected until someone moves or it is time to look again. */
        boolean best;
        /** Whether the route showing can no longer be mended, and a new one is needed. */
        boolean lost;
        int sinceSearch = Integer.MAX_VALUE;
        int sinceBest = Integer.MAX_VALUE;
        boolean failed;
        /** The teammate's block this tick. */
        int goalX;
        int goalY;
        int goalZ;
        /** Whether the teammate is out of range, so the route stops at the edge of it. */
        boolean far;
        /** Which of {@link #QUICK_STAGES} the quick search is on, or found the route showing. */
        int stage;
        /** Where you were and how far you could see when a whole-route search started. */
        int searchFromX;
        int searchFromY;
        int searchFromZ;
        double searchReach;
        /** Where you were when the route last reached the edge. */
        int aimX;
        int aimZ;
    }

    private static final Map<UUID, Route> routes = new HashMap<>();
    /** This tick's search time, and how much of it is still to be spent. */
    private static long tickBudget;
    private static long credit;
    private static long lastFrame;
    private static ClientWorld terrainLevel;
    private static LevelTerrain terrain;

    private PathTracker() {
    }

    /** The current route to a teammate, start first, or {@code null} if there is none. */
    public static List<PathFinder.Point> route(UUID teammate) {
        Route r = routes.get(teammate);
        return r == null ? null : r.points;
    }

    public static void reset() {
        routes.clear();
        credit = 0;
        terrainLevel = null;
        terrain = null;
    }

    /** Whether a position is under a roof: anything solid between it and the sky. */
    public static boolean underground(ClientWorld level, double x, double y, double z) {
        int bx = MathHelper.floor(x);
        int bz = MathHelper.floor(z);
        if (!level.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        return level.getTopY(Heightmap.Type.MOTION_BLOCKING, bx, bz) > MathHelper.floor(y + 1.62) + 1;
    }

    /** Where a teammate is: their player in the world when it is loaded, else what the relay said. */
    public static double[] position(ClientWorld level, TrackedPos pos) {
        PlayerEntity entity = level.getPlayerByUuid(pos.id());
        if (entity != null) {
            return new double[] {entity.getX(), entity.getY(), entity.getZ()};
        }
        return new double[] {pos.x(), pos.y(), pos.z()};
    }

    /**
     * Cuts the route to start at the point you are standing on, if you are on it.
     *
     * @return whether you are on the route
     */
    private static boolean trim(Route r, double x, double y, double z) {
        List<PathFinder.Point> points = r.points;
        int limit = Math.min(points.size(), ON_ROUTE_POINTS);
        int nearest = -1;
        double nearestDistance = ON_ROUTE * ON_ROUTE;
        for (int i = 0; i < limit; i++) {
            PathFinder.Point p = points.get(i);
            double dx = p.x() - x;
            double dz = p.z() - z;
            double d = dx * dx + dz * dz;
            if (d <= nearestDistance && Math.abs(p.y() - y) <= 2.0) {
                nearest = i;
                nearestDistance = d;
            }
        }
        if (nearest > 0) {
            r.points = List.copyOf(points.subList(nearest, points.size()));
        }
        return nearest >= 0;
    }

    /**
     * Starts a search for the way from you back onto the route showing, aimed a few points past the
     * point on it nearest you. Nothing is started if no point is within {@link #REJOIN_RANGE}.
     *
     * @return whether a search was started
     */
    private static boolean startRejoin(Route r, int sx, int sy, int sz, double x, double z,
                                       boolean pearls) {
        List<PathFinder.Point> points = r.points;
        int nearest = nearest(points, 0, Math.min(points.size(), REJOIN_POINTS), x, z);
        if (nearest < 0) {
            return false;
        }
        // Aimed past the nearest point, but at a walked one: arriving by pearl or jump is the
        // route's own step, and the way back should end where that step begins.
        int at = Math.min(nearest + REJOIN_AHEAD, points.size() - 1);
        while (at > nearest && (points.get(at).pearl() || points.get(at).jump())) {
            at--;
        }
        PathFinder.Point target = points.get(at);
        r.patch = new PathFinder(terrain, sx, sy, sz, MathHelper.floor(target.x()),
                MathHelper.floor(target.y() + 0.01), MathHelper.floor(target.z()), REJOIN_NODES, QUICK_WEIGHT,
                pearls);
        r.patchKind = Kind.REJOIN;
        r.patchVersion = r.version;
        r.patchLeft = points.size() - 1 - at;
        r.patchTo = r.shownTo;
        return true;
    }

    /**
     * Starts a search for the way from a little before the point on the route showing nearest the
     * teammate to where they are now. Nothing is started if no point is within {@link #REJOIN_RANGE}.
     *
     * @return whether a search was started
     */
    private static boolean startExtend(Route r, long to, boolean pearls) {
        List<PathFinder.Point> points = r.points;
        int nearest = nearest(points, Math.max(0, points.size() - REJOIN_POINTS), points.size(),
                r.goalX + 0.5, r.goalZ + 0.5);
        if (nearest < 0) {
            return false;
        }
        int at = Math.max(nearest - REJOIN_AHEAD, 0);
        PathFinder.Point from = points.get(at);
        r.patch = new PathFinder(terrain, MathHelper.floor(from.x()), MathHelper.floor(from.y() + 0.01),
                MathHelper.floor(from.z()), r.goalX, r.goalY, r.goalZ, REJOIN_NODES, QUICK_WEIGHT, pearls);
        r.patchKind = Kind.EXTEND;
        r.patchVersion = r.version;
        r.patchLeft = points.size() - 1 - at;
        r.patchTo = to;
        return true;
    }

    /** Whether you have come far enough towards the end of a route to the edge to carry it on. */
    private static boolean edgeCameNearer(Route r, double x, double z, double reach) {
        PathFinder.Point end = r.points.get(r.points.size() - 1);
        return Math.hypot(x - r.aimX, z - r.aimZ) >= EDGE_STEP && Math.hypot(end.x() - x, end.z() - z) < reach;
    }

    /** Starts a search for the way from the last stretch of the route showing to the edge as it is now. */
    private static void startEdgeExtend(Route r, int sx, int sz, double reach, boolean pearls) {
        List<PathFinder.Point> points = r.points;
        int at = Math.max(points.size() - 1 - REJOIN_AHEAD, 0);
        PathFinder.Point from = points.get(at);
        r.patch = new PathFinder(terrain, MathHelper.floor(from.x()), MathHelper.floor(from.y() + 0.01),
                MathHelper.floor(from.z()), r.goalX, r.goalY, r.goalZ, sx, sz, reach, REJOIN_NODES, QUICK_WEIGHT, pearls);
        r.patchKind = Kind.EXTEND;
        r.patchVersion = r.version;
        r.patchLeft = points.size() - 1 - at;
        r.patchTo = r.shownTo;
        r.aimX = sx;
        r.aimZ = sz;
    }

    /** Of some of a route's points, the one nearest a place and within reach; -1 if there is none. */
    private static int nearest(List<PathFinder.Point> points, int from, int to, double x, double z) {
        int nearest = -1;
        double nearestDistance = REJOIN_RANGE * REJOIN_RANGE;
        for (int i = from; i < to; i++) {
            PathFinder.Point p = points.get(i);
            double dx = p.x() - x;
            double dz = p.z() - z;
            double d = dx * dx + dz * dz;
            if (d <= nearestDistance) {
                nearest = i;
                nearestDistance = d;
            }
        }
        return nearest;
    }

    private static void startSearch(Route r, Kind kind, int sx, int sy, int sz, double reach, boolean pearls) {
        Stage stage = kind == Kind.QUICK ? QUICK_STAGES[r.stage] : new Stage(1.0, MAX_NODES, PathFinder.MAX_FALL);
        r.search = new PathFinder(terrain, sx, sy, sz, r.goalX, r.goalY, r.goalZ, sx, sz,
                r.far ? reach : Double.POSITIVE_INFINITY, stage.nodes(), stage.weight(), pearls, stage.maxFall());
        r.kind = kind;
        r.searchX = r.goalX;
        r.searchY = r.goalY;
        r.searchZ = r.goalZ;
        r.searchFromX = sx;
        r.searchFromY = sy;
        r.searchFromZ = sz;
        r.searchReach = reach;
        r.searchPearls = pearls;
    }

    /**
     * What following a route costs. One stopping at the edge of range counts the least it could cost
     * to go on from there too, or the one that got least far would always look the cheapest.
     */
    private static double cost(Route r, List<PathFinder.Point> points) {
        double cost = 0;
        for (int i = 1; i < points.size(); i++) {
            cost += points.get(i).cost();
        }
        if (r.far) {
            PathFinder.Point end = points.get(points.size() - 1);
            cost += PathFinder.distance(r.goalX - MathHelper.floor(end.x()), r.goalZ - MathHelper.floor(end.z()), r.goalY - end.y());
        }
        return cost;
    }

    /** A route takes over from the one showing: where it starts and ends are its own. */
    private static void show(Route r, List<PathFinder.Point> points) {
        r.points = points;
        r.version++;
        r.shownTo = PathFinder.key(r.searchX, r.searchY, r.searchZ);
        r.shownPearls = r.searchPearls;
        r.lost = false;
        r.aimX = r.searchFromX;
        r.aimZ = r.searchFromZ;
    }

    /** Takes the result of a finished search for a whole route. */
    private static void finishSearch(Route r, PathFinder.State state, double x, double z) {
        if (r.kind == Kind.QUICK) {
            r.failed = state == PathFinder.State.FAILED;
            if (r.failed && r.stage < LAST_STAGE) {
                // Having looked everywhere it could, only a longer fall would change the answer.
                boolean gaveUp = r.search.gaveUp();
                int from = r.stage;
                r.stage = gaveUp ? r.stage + 1 : LAST_STAGE;
                Stage next = QUICK_STAGES[r.stage];
                if (gaveUp && next.maxFall() == QUICK_STAGES[from].maxFall()) {
                    // The same kind of search, only less fussy: what it has found still holds.
                    r.search.resume(next.nodes(), next.weight());
                } else {
                    startSearch(r, Kind.QUICK, r.searchFromX, r.searchFromY, r.searchFromZ, r.searchReach,
                            r.searchPearls);
                }
                return;
            }
            if (r.failed) {
                r.points = null;
                r.version++;
                r.lost = false;
                r.shownPearls = r.searchPearls;
            } else {
                show(r, r.search.path());
            }
            r.best = false;
        } else {
            r.best = true;
            r.sinceBest = 0;
            if (state == PathFinder.State.FOUND) {
                List<PathFinder.Point> path = r.search.path();
                PathFinder.Point start = path.get(0);
                PathFinder.Point end = path.get(path.size() - 1);
                // It runs between where everyone was when it started: allow for how far they have
                // come since, and for the route showing, which runs between where they are now.
                // Both ways of counting a route to the edge go on to where the teammate is now.
                double since = Math.hypot(start.x() - x, start.z() - z)
                        + (r.far ? 0 : Math.hypot(end.x() - r.goalX - 0.5, end.z() - r.goalZ - 0.5));
                double cost = cost(r, path);
                double showing = r.points == null ? Double.POSITIVE_INFINITY : cost(r, r.points);
                if (cost + since < showing - WORTH_SWITCHING || cost - since > showing + WORTH_SWITCHING) {
                    show(r, path);
                    r.stage = 0;
                }
            } else if (!r.search.gaveUp() && r.stage < LAST_STAGE) {
                // Not given up on but searched to the end: there is no way there any more. Unless the
                // route showing took a fall this search does not, which is why it is the one showing.
                r.lost = true;
            }
        }
        r.search = null;
    }

    /** Takes the result of a finished search to mend the route showing. */
    private static void finishPatch(Route r, PathFinder.State state) {
        PathFinder patch = r.patch;
        r.patch = null;
        if (r.points == null || r.version != r.patchVersion) {
            return; // the route it was mending has gone, while it searched
        }
        if (state != PathFinder.State.FOUND) {
            // No way nearby: this route is no use.
            r.lost = true;
            return;
        }
        List<PathFinder.Point> base = r.points;
        int rest = base.size() - r.patchLeft;
        if (rest <= 0) {
            return; // you have walked past where it joins: it is looked for again from here
        }
        List<PathFinder.Point> path = patch.path();
        List<PathFinder.Point> joined = new ArrayList<>(base.size() + path.size());
        if (r.patchKind == Kind.REJOIN) {
            // The way back, then the rest of the route from the point it reaches.
            joined.addAll(path);
            joined.addAll(base.subList(rest, base.size()));
        } else {
            // The route as far as the point the new end starts from, then the new end.
            joined.addAll(base.subList(0, rest));
            joined.addAll(path.subList(1, path.size()));
        }
        r.points = List.copyOf(joined);
        r.version++;
        r.shownTo = r.patchTo;
        r.best = false;
    }

    public static void tick(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        ClientWorld level = mc.world;
        if (player == null || level == null) {
            reset();
            return;
        }
        if (level != terrainLevel) {
            routes.clear();
            terrainLevel = level;
            terrain = new LevelTerrain(level);
        }

        double reach = mc.options.getClampedViewDistance() * 16.0;
        int sx = MathHelper.floor(player.getX());
        int sy = MathHelper.floor(player.getY() + 0.01);
        int sz = MathHelper.floor(player.getZ());
        boolean pearls = switch (TeamLocatorClient.CONFIG.pathPearls) {
            case ON -> true;
            case OFF -> false;
            // Only suggest pearling with a pearl to throw.
            default -> player.getInventory().contains(stack -> stack.isOf(Items.ENDER_PEARL));
        };

        Set<UUID> wanted = new HashSet<>();
        for (TrackedPos pos : WorldIdentity.here(mc)) {
            if (pos.id().equals(player.getUuid())
                    || !pos.dimension().equals(level.getRegistryKey().getValue())) {
                continue;
            }
            double[] at = position(level, pos);
            double dx = at[0] - player.getX();
            double dz = at[2] - player.getZ();
            double dy = at[1] - player.getY();
            wanted.add(pos.id());
            Route r = routes.computeIfAbsent(pos.id(), id -> new Route());
            boolean far = dx * dx + dz * dz > reach * reach
                    || !level.isChunkLoaded(MathHelper.floor(at[0]) >> 4, MathHelper.floor(at[2]) >> 4);
            if (far != r.far) {
                // The route showing is mended from here on as the new kind; searches under way are
                // looking for the old one.
                r.far = far;
                r.search = null;
                r.patch = null;
                r.best = false;
            }
            if (r.sinceSearch < Integer.MAX_VALUE) {
                r.sinceSearch++;
            }
            if (r.sinceBest < Integer.MAX_VALUE) {
                r.sinceBest++;
            }
            if (dx * dx + dy * dy + dz * dz < MIN_DISTANCE * MIN_DISTANCE) {
                r.points = null;
                r.version++;
                r.search = null;
                r.patch = null;
                r.lost = false;
                continue;
            }
            r.goalX = MathHelper.floor(at[0]);
            r.goalY = MathHelper.floor(at[1] + 0.01);
            r.goalZ = MathHelper.floor(at[2]);
            long to = PathFinder.key(r.goalX, r.goalY, r.goalZ);
            boolean onRoute = r.points != null && trim(r, player.getX(), player.getY(), player.getZ());

            // A search for a whole route is left to finish, whoever moves, unless pearls changed under
            // it or the teammate has gone too far from where it was aimed for it to be any use.
            if (r.search != null && (r.searchPearls != pearls || (r.kind == Kind.BEST && !far
                    && Math.max(Math.abs(r.goalX - r.searchX), Math.abs(r.goalZ - r.searchZ)) > REJOIN_RANGE))) {
                r.search = null;
            }
            // A patch is only good while the route and the need for it are the same.
            if (r.patch != null && (r.version != r.patchVersion
                    || (r.patchKind == Kind.REJOIN ? onRoute : !far && to != r.patchTo))) {
                r.patch = null;
            }

            // Picking up or using up the last pearl, or changing the setting, changes which routes
            // are possible: redo it straight away.
            boolean pearlsChanged = r.shownPearls != pearls;
            if (r.points == null || pearlsChanged || r.lost) {
                int wait = pearlsChanged ? 0 : r.failed ? FAILED_INTERVAL : MOVED_INTERVAL;
                if ((r.search == null || r.kind != Kind.QUICK) && r.sinceSearch >= wait) {
                    r.stage = 0;
                    startSearch(r, Kind.QUICK, sx, sy, sz, reach, pearls);
                    r.sinceSearch = 0;
                }
                continue;
            }
            if (r.patch == null && r.sinceSearch >= MOVED_INTERVAL) {
                if (!onRoute) {
                    r.lost = !startRejoin(r, sx, sy, sz, player.getX(), player.getZ(), pearls);
                    r.sinceSearch = 0;
                } else if (far && edgeCameNearer(r, player.getX(), player.getZ(), reach)) {
                    startEdgeExtend(r, sx, sz, reach, pearls);
                    r.sinceSearch = 0;
                } else if (!far && to != r.shownTo) {
                    r.lost = !startExtend(r, to, pearls);
                    r.sinceSearch = 0;
                }
            }
            if (r.search == null && (!r.best || r.sinceBest >= REFRESH_INTERVAL)) {
                startSearch(r, Kind.BEST, sx, sy, sz, reach, pearls);
            }
        }
        routes.keySet().retainAll(wanted);

        // What the frames since the last tick did not get to, as when there were few of them.
        if (credit >= MIN_SLICE_NANOS) {
            run(credit, player);
        }
        boolean urgent = false;
        for (Route r : routes.values()) {
            urgent |= r.search != null && (r.points == null || r.lost);
        }
        tickBudget = urgent ? URGENT_BUDGET_NANOS
                : TeamLocatorClient.showPathsHeld() ? HELD_BUDGET_NANOS : BUDGET_NANOS;
        credit = tickBudget;
    }

    /** Each frame: spends this frame's part of the tick's search time. */
    public static void frame(MinecraftClient mc) {
        long now = System.nanoTime();
        long elapsed = Math.min(now - lastFrame, TICK_NANOS);
        lastFrame = now;
        if (credit < MIN_SLICE_NANOS || mc.player == null) {
            return;
        }
        long slice = Math.max(MIN_SLICE_NANOS, tickBudget * elapsed / TICK_NANOS);
        credit -= run(Math.min(slice, credit), mc.player);
    }

    /**
     * Runs the searches under way for up to the time given.
     *
     * @return the time it took
     */
    private static long run(long nanos, ClientPlayerEntity player) {
        long start = System.nanoTime();
        long deadline = start + nanos;
        boolean working = true;
        while (working && System.nanoTime() < deadline) {
            working = false;
            for (Route r : routes.values()) {
                if (r.patch != null) {
                    PathFinder.State state = r.patch.step(BATCH);
                    if (state == PathFinder.State.RUNNING) {
                        working = true;
                    } else {
                        finishPatch(r, state);
                    }
                }
                if (r.search != null) {
                    PathFinder.State state = r.search.step(BATCH);
                    if (state == PathFinder.State.RUNNING) {
                        working = true;
                    } else {
                        finishSearch(r, state, player.getX(), player.getZ());
                    }
                }
            }
        }
        return System.nanoTime() - start;
    }
}
