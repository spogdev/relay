package dev.spog.teamlocator.test;

import dev.spog.teamlocator.client.ClientState;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.TrackedPos;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.path.PathFinder;
import dev.spog.teamlocator.client.path.PathTracker;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.UUID;

/**
 * Routes worked out in a real world, from the client's own copy of the blocks.
 *
 * <p>Builds a wall the player cannot get past with a one-block hole in it, puts a teammate on the far
 * side, and checks the route that is kept ready for them goes through the hole with a pearl. Then
 * opens a doorway beside the hole and checks the route switches to walking through it. Then real
 * carpets and stairs, which are to be walked over and not pearled, and throws up a tall cliff and across
 * a long gap. The unit tests cover the search itself on made-up worlds; this covers reading real blocks,
 * the tick that keeps routes ready, and drawing them -- the screenshots are what to look at for that.
 */
public class PathFindingGameTest implements FabricClientGameTest {
    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!Selected.run(PathFindingGameTest.class)) {
            return;
        }
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(20);
            int[] at = context.computeOnClient(client -> new int[] {
                    MathHelper.floor(client.player.getX()),
                    MathHelper.floor(client.player.getY() + 0.01),
                    MathHelper.floor(client.player.getZ())});
            int x = at[0];
            int y = at[1];
            int z = at[2];

            check(context.computeOnClient(client ->
                            client.options.getSoundVolumeOption(net.minecraft.sound.SoundCategory.MASTER).getValue()) == 0.0,
                    "the test window makes no noise");

            // Facing the wall from five blocks back, so both routes are in the screenshots.
            world.getServer().runCommand("tp @a " + x + " " + y + " " + z + " -90 25");
            world.getServer().runCommand("fill " + (x + 5) + " " + y + " " + (z - 12) + " "
                    + (x + 5) + " " + (y + 3) + " " + (z + 12) + " minecraft:stone");
            world.getServer().runCommand("setblock " + (x + 5) + " " + y + " " + z + " minecraft:air");
            context.runOnClient(client -> {
                TeamConfig config = TeamLocatorClient.CONFIG;
                config.pathFindingMode = TeamConfig.PathFindingMode.ALWAYS;
                config.pathPearls = TeamConfig.PathPearls.AUTO;
            });
            context.waitTicks(10);

            // Ender Pearls on Auto, with none to throw: the hole is no way through, and the route
            // walks round the end of the wall instead.
            world.getServer().runCommand("clear @a minecraft:ender_pearl");
            report(context, x + 10, y, z);
            List<PathFinder.Point> round = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(round == null || round.stream().noneMatch(PathFinder.Point::pearl),
                    "no pearl in the route without a pearl to throw, got " + round);

            // Picking one up opens the hole as a way through.
            world.getServer().runCommand("give @a minecraft:ender_pearl");
            report(context, x + 10, y, z);
            List<PathFinder.Point> pearled = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(pearled != null, "a route was found through the hole");
            check(pearled.stream().anyMatch(PathFinder.Point::pearl),
                    "the route pearls through the hole, got " + pearled);
            context.takeScreenshot("path-pearl-hole");
            // From the side and above, where the arc's shape and the rings at its ends show.
            world.getServer().runCommand("tp @a " + (x + 2) + " " + y + " " + (z - 3)
                    + " -55 30");
            report(context, x + 10, y, z);
            context.takeScreenshot("path-pearl-side");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + z + " -90 25");

            // A doorway beside the hole: walking through it is quicker than throwing a pearl.
            world.getServer().runCommand("fill " + (x + 5) + " " + y + " " + (z + 1) + " "
                    + (x + 5) + " " + (y + 1) + " " + (z + 1) + " minecraft:air");
            context.waitTicks(10);
            // A route is redone at least every couple of seconds, so blocks changing are picked up.
            for (int i = 0; i < 3; i++) {
                report(context, x + 10, y, z);
            }
            List<PathFinder.Point> walked = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(walked != null, "a route was found through the doorway");
            check(walked.stream().noneMatch(PathFinder.Point::pearl),
                    "the route walks through the doorway, got " + walked);
            context.takeScreenshot("path-doorway");

            // A wall six blocks high, too tall to jump and too long to walk round quickly, with the
            // teammate on top: the route pearls up onto it.
            int cz = z + 60;
            world.getServer().runCommand("fill " + (x + 5) + " " + y + " " + (cz - 20) + " "
                    + (x + 8) + " " + (y + 5) + " " + (cz + 20) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + cz + " -90 -10");
            report(context, x + 7, y + 6, cz);
            List<PathFinder.Point> climbed = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(climbed != null && climbed.stream().anyMatch(p -> p.pearl() && p.y() >= y + 5.9),
                    "the route pearls up onto the wall, got " + climbed);
            context.takeScreenshot("path-climb");

            // A cliff nearly as high as a pearl goes, and just as far to walk round.
            cz = z + 120;
            world.getServer().runCommand("fill " + (x + 5) + " " + y + " " + (cz - 20) + " "
                    + (x + 8) + " " + (y + 25) + " " + (cz + 20) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + cz + " -90 -35");
            report(context, x + 7, y + 26, cz);
            List<PathFinder.Point> tall = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(tall != null && tall.stream().anyMatch(p -> p.pearl() && p.y() >= y + 25.9),
                    "the route pearls up onto the tall cliff, got " + tall);
            context.takeScreenshot("path-climb-tall");

            // Two islands in the air, too far apart to do anything but throw from one to the other.
            cz = z + 180;
            world.getServer().runCommand("fill " + (x - 6) + " " + (y + 10) + " " + (cz - 6) + " "
                    + (x + 2) + " " + (y + 10) + " " + (cz + 6) + " minecraft:stone");
            world.getServer().runCommand("fill " + (x + 28) + " " + (y + 10) + " " + (cz - 6) + " "
                    + (x + 36) + " " + (y + 10) + " " + (cz + 6) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + (y + 11) + " " + cz + " -90 0");
            report(context, x + 32, y + 11, cz);
            List<PathFinder.Point> thrown = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(thrown != null && thrown.stream().anyMatch(p -> p.pearl() && p.x() >= x + 28 && p.y() >= y + 10.9),
                    "the route throws a pearl across the gap, got " + thrown);
            context.takeScreenshot("path-long-throw");

            // Two platforms in the air four blocks apart under a three-high ceiling: a jump, not a pearl.
            cz = z + 210;
            world.getServer().runCommand("tp @a " + x + " " + (y + 11) + " " + cz + " -90 20");
            context.waitTicks(20);
            world.getServer().runCommand("fill " + (x - 4) + " " + (y + 10) + " " + (cz - 3) + " "
                    + (x + 2) + " " + (y + 10) + " " + (cz + 3) + " minecraft:stone");
            world.getServer().runCommand("fill " + (x + 7) + " " + (y + 10) + " " + (cz - 3) + " "
                    + (x + 12) + " " + (y + 10) + " " + (cz + 3) + " minecraft:stone");
            world.getServer().runCommand("fill " + (x - 4) + " " + (y + 14) + " " + (cz - 3) + " "
                    + (x + 12) + " " + (y + 14) + " " + (cz + 3) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + (y + 11) + " " + cz + " -90 20");
            report(context, x + 10, y + 11, cz);
            // The route from the last check holds until the search from here finishes.
            final int pz = cz;
            for (int i = 0; i < 20; i++) {
                List<PathFinder.Point> r = context.computeOnClient(client -> PathTracker.route(NOTCH));
                if (r != null && Math.abs(r.get(0).z() - (pz + 0.5)) < 2) {
                    break;
                }
                report(context, x + 10, y + 11, cz);
            }
            List<PathFinder.Point> parkour = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(parkour != null && parkour.stream().noneMatch(PathFinder.Point::pearl)
                            && parkour.stream().anyMatch(p -> p.jump() && p.x() >= x + 6),
                    "the route jumps the four block gap rather than pearl it, got " + parkour);
            context.takeScreenshot("path-parkour-jump");
            // From the side, where the shape of the arc shows.
            world.getServer().runCommand("tp @a " + (x + 2.5) + " " + (y + 11) + " " + (cz + 3.5) + " -130 5");
            context.waitTicks(5);
            context.takeScreenshot("path-parkour-jump-side");

            // A carpeted doorway across a floor of moss carpet: real carpets to walk over, not gaps.
            cz = z + 240;
            world.getServer().runCommand("fill " + (x + 5) + " " + y + " " + (cz - 20) + " "
                    + (x + 5) + " " + (y + 3) + " " + (cz + 20) + " minecraft:stone");
            world.getServer().runCommand("fill " + (x + 1) + " " + y + " " + (cz - 3) + " "
                    + (x + 4) + " " + y + " " + (cz + 3) + " minecraft:moss_carpet");
            world.getServer().runCommand("fill " + (x + 6) + " " + y + " " + (cz - 3) + " "
                    + (x + 9) + " " + y + " " + (cz + 3) + " minecraft:moss_carpet");
            world.getServer().runCommand("setblock " + (x + 5) + " " + y + " " + cz + " minecraft:white_carpet");
            world.getServer().runCommand("setblock " + (x + 5) + " " + (y + 1) + " " + cz + " minecraft:air");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + cz + " -90 25");
            report(context, x + 10, y, cz);
            List<PathFinder.Point> carpeted = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(carpeted != null && carpeted.stream().noneMatch(PathFinder.Point::pearl),
                    "the route walks over the carpets, got " + carpeted);
            context.takeScreenshot("path-carpet");

            // A staircase up to a platform, under a roof, with no other way up nearby.
            cz = z + 300;
            for (int i = 0; i <= 5; i++) {
                if (i > 0) {
                    world.getServer().runCommand("fill " + (x + 3 + i) + " " + y + " " + (cz - 20) + " "
                            + (x + 3 + i) + " " + (y + i - 1) + " " + (cz + 20) + " minecraft:stone");
                }
                world.getServer().runCommand("fill " + (x + 3 + i) + " " + (y + i) + " " + (cz - 20) + " "
                        + (x + 3 + i) + " " + (y + i) + " " + (cz + 20) + " minecraft:oak_stairs[facing=east]");
                world.getServer().runCommand("fill " + (x + 3 + i) + " " + (y + i + 4) + " " + (cz - 20) + " "
                        + (x + 3 + i) + " " + (y + i + 4) + " " + (cz + 20) + " minecraft:stone");
            }
            world.getServer().runCommand("fill " + (x + 9) + " " + y + " " + (cz - 20) + " "
                    + (x + 14) + " " + (y + 5) + " " + (cz + 20) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + cz + " -90 -10");
            report(context, x + 12, y + 6, cz);
            List<PathFinder.Point> stairs = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(stairs != null && stairs.stream().noneMatch(PathFinder.Point::pearl),
                    "the route walks up the stairs, got " + stairs);
            context.takeScreenshot("path-stairs");

            // The teammate walking about keeps the route they are on the end of, rather than starting
            // over: it stays one route all the way, as cheap as a straight walk.
            cz = z + 360;
            world.getServer().runCommand("tp @a " + x + " " + y + " " + cz + " -90 25");
            report(context, x + 30, y, cz);
            for (int i = 1; i <= 6; i++) {
                report(context, x + 30, y, cz + i * 2);
            }
            List<PathFinder.Point> followed = context.computeOnClient(client -> PathTracker.route(NOTCH));
            double length = 0;
            for (int i = 1; i < followed.size(); i++) {
                length += Math.hypot(followed.get(i).x() - followed.get(i - 1).x(),
                        followed.get(i).z() - followed.get(i - 1).z());
            }
            check(length <= Math.hypot(30, 12) * 1.15,
                    "the route to a teammate on the move stays short, " + length + " blocks: " + followed);

            // A teammate far past render distance: the route goes as far as the edge, towards them.
            double reach = context.computeOnClient(client -> client.options.getClampedViewDistance() * 16.0);
            int rz = cz;
            world.getServer().runCommand("tp @a " + x + " " + y + " " + rz + " -90 10");
            context.waitTicks(40);
            report(context, x + 5000, y, rz);
            List<PathFinder.Point> edge = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(edge != null, "a route towards a teammate past render distance");
            PathFinder.Point edgeEnd = edge.get(edge.size() - 1);
            check(edgeEnd.x() > x + reach / 2 && edgeEnd.x() <= x + reach + 2 && Math.abs(edgeEnd.z() - rz) < reach / 4,
                    "the route ends at the edge of render distance, heading for them, got " + edgeEnd);
            context.takeScreenshot("path-edge");

            // Walking on along it carries it on, to the edge as it is from there.
            int onX = MathHelper.floor(edge.get(Math.min(32, edge.size() - 1)).x());
            int onY = MathHelper.floor(edge.get(Math.min(32, edge.size() - 1)).y() + 0.01);
            int onZ = MathHelper.floor(edge.get(Math.min(32, edge.size() - 1)).z());
            world.getServer().runCommand("tp @a " + onX + " " + onY + " " + onZ + " -90 10");
            context.waitTicks(40);
            report(context, x + 5000, y, rz);
            List<PathFinder.Point> on = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(on != null && on.get(on.size() - 1).x() > edgeEnd.x(),
                    "the route carries on as you walk it, from " + edgeEnd + " got " + on);

            // A teammate high in the air, falling or flying: the route goes to the ground under them.
            world.getServer().runCommand("clear @a minecraft:ender_pearl");
            world.getServer().runCommand("tp @a " + x + " " + y + " " + rz + " -90 10");
            context.waitTicks(20);
            report(context, x + 30, y + 60, rz);
            List<PathFinder.Point> toAir = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(toAir != null && toAir.get(toAir.size() - 1).y() < y + 2,
                    "a route to the ground under a teammate in the air, got " + toAir);

            // Deep open water, which is more to look through than one search will: still a route across
            // it, near and past render distance.
            int wz = z + 480;
            world.getServer().runCommand("tp @a " + x + " " + y + " " + wz + " -90 10");
            context.waitTicks(40);
            for (int i = 0; i < 9; i++) {
                world.getServer().runCommand("fill " + (x - 10 + i * 10) + " " + y + " " + (wz - 60) + " "
                        + (x - 1 + i * 10) + " " + (y + 7) + " " + (wz + 60) + " minecraft:water");
            }
            world.getServer().runCommand("tp @a " + x + " " + (y + 7) + " " + wz + " -90 10");
            context.waitTicks(20);
            int across = (int) (reach * 0.85);
            report(context, x + across, y + 7, wz);
            List<PathFinder.Point> swum = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(swum != null && swum.get(swum.size() - 1).x() > x + across - 2
                            && swum.stream().filter(p -> p.cost() >= 1.9).count() >= 20,
                    "a route across open water, got " + swum);
            report(context, x + 5000, y + 7, wz);
            List<PathFinder.Point> swumFar = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(swumFar != null && swumFar.get(swumFar.size() - 1).x() > x + reach / 2,
                    "a route across open water towards a teammate past render distance, got " + swumFar);

            // A sheer drop too far to survive with no other way down: taken, as nothing else will do.
            int dz = z + 600;
            world.getServer().runCommand("tp @a " + x + " " + y + " " + dz + " -90 10");
            context.waitTicks(40);
            world.getServer().runCommand("fill " + (x - 15) + " " + y + " " + (dz - 15) + " "
                    + (x + 15) + " " + (y + 29) + " " + (dz + 15) + " minecraft:stone");
            world.getServer().runCommand("tp @a " + x + " " + (y + 30) + " " + dz + " -90 10");
            context.waitTicks(20);
            report(context, x + 25, y, dz);
            List<PathFinder.Point> fell = context.computeOnClient(client -> PathTracker.route(NOTCH));
            check(fell != null && fell.get(0).y() > y + 29 && fell.get(fell.size() - 1).y() < y + 2,
                    "the route takes a long fall with no other way down, got " + fell);
            context.takeScreenshot("path-long-fall");
            // It stays, though the search for a better route finds no way at all without that fall.
            report(context, x + 25, y, dz);
            report(context, x + 25, y, dz);
            check(context.computeOnClient(client -> PathTracker.route(NOTCH)) != null, "the long fall stays the route");

            // A way down beside it, a staircase of ledges: that is taken instead.
            for (int i = 0; i < 30; i++) {
                world.getServer().runCommand("fill " + (x + 16 + i) + " " + y + " " + (dz + 16) + " "
                        + (x + 16 + i) + " " + (y + 29 - i) + " " + (dz + 16) + " minecraft:stone");
            }
            for (int i = 0; i < 6; i++) {
                report(context, x + 25, y, dz);
            }
            List<PathFinder.Point> walkedDown = context.computeOnClient(client -> PathTracker.route(NOTCH));
            boolean bigDrop = false;
            for (int i = 1; walkedDown != null && i < walkedDown.size(); i++) {
                bigDrop |= walkedDown.get(i - 1).y() - walkedDown.get(i).y() > 21;
            }
            check(walkedDown != null && !bigDrop, "the route walks down rather than fall to its death, got " + walkedDown);

            world.getServer().runCommand("tp @a " + x + " " + y + " " + z + " -90 25");
            report(context, x + 10, y, z);

            // Keybind Only: the route is still kept ready, but nothing is drawn without the key.
            context.runOnClient(client ->
                    TeamLocatorClient.CONFIG.pathFindingMode = TeamConfig.PathFindingMode.KEYBIND);
            report(context, x + 10, y, z);
            check(context.computeOnClient(client -> PathTracker.route(NOTCH)) != null,
                    "a route is kept ready in Keybind Only");
            context.takeScreenshot("path-keybind-only");

            context.runOnClient(client -> {
                TeamLocatorClient.CONFIG.pathFindingMode = TeamConfig.PathFindingMode.KEYBIND;
                ClientState.reset();
            });
        }
    }

    /** Reports the teammate where the relay would, and gives the tracker time to route to them. */
    private static void report(ClientGameTestContext context, int x, int y, int z) {
        for (int i = 0; i < 4; i++) {
            context.runOnClient(client -> ClientState.updatePosition(new TrackedPos(NOTCH,
                    x + 0.5, y, z + 0.5, client.world.getRegistryKey().getValue())));
            context.waitTicks(15);
        }
    }

    private static void check(boolean ok, String what) {
        System.out.println("PathFindingGameTest " + (ok ? "ok: " : "FAILED: ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
