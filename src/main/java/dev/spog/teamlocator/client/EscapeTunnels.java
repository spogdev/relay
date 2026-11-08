package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.Set;
import java.util.UUID;

/**
 * Escape tunnels: using them up, and snapping one onto a shaft as it is placed.
 *
 * <p>Each player who received a tunnel watches only their own fall, since that is the one they can
 * see exactly. Falling the Blocks to Clear setting or more while within the 3x3 chunks centred on
 * the tunnel's chunk removes it here at once and tells the relay, which removes it for its owner and
 * everyone else it was sent to. A tunnel's owner never uses up their own.
 */
@Environment(EnvType.CLIENT)
public final class EscapeTunnels {
    /** How many chunks from the tunnel's own chunk, in each direction, a fall still counts. */
    private static final int CHUNK_REACH = 1;
    /** The most blocks a shaft is followed up or down from where it is found. */
    private static final int MAX_SHAFT = 512;
    /** The shallowest shaft highlighted under a tunnel; anything less is just a hole. */
    private static final int SHAFT_SHOWN = 3;
    /** How far from a tunnel, in blocks, the shaft it marks is looked for. */
    private static final int SHOWN_RANGE = 2;

    /** The highest point of the current fall, or NaN when not falling. */
    private static double fallTop = Double.NaN;
    private static ClientPlayerEntity tracked;

    private EscapeTunnels() {
    }

    /** Each client tick. */
    public static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player != tracked) {
            // A new world or a respawn: whatever fall was under way is over.
            tracked = player;
            fallTop = Double.NaN;
        }
        if (player == null || client.getSession() == null) {
            return;
        }
        boolean resting = player.isOnGround() || player.isInFluid() || player.isClimbing()
                || player.getAbilities().flying || player.isGliding() || player.hasVehicle();
        fallTop = fallTop(fallTop, player.getY(), resting);
        if (Double.isNaN(fallTop)
                || fallTop - player.getY() < TeamLocatorClient.CONFIG.escapeTunnelClearBlocks) {
            return;
        }
        UUID self = client.getSession().getUuidOrNull();
        Identifier dimension = player.getEntityWorld().getRegistryKey().getValue();
        for (PingState.Ping ping : PingState.visible(dimension,
                TeamLocatorClient.CONFIG.pingLifetimeMillis(), Set.of())) {
            if (ping.kind() == PingKind.ESCAPE_TUNNEL && !ping.owner().equals(self)
                    && near(player.getX(), player.getZ(), ping.x(), ping.z())) {
                PingState.remove(ping);
                TeamLocatorClient.RELAY.sendEscapeTunnelUsed(ping.owner());
            }
        }
    }

    /**
     * Where an escape tunnel aimed at {@code hit} goes when tunnel snapping is on: on the block
     * above the top of a 1x1 shaft at least {@code depth} deep with a block of it within
     * {@code range} blocks, or null if there is none. Aimed anywhere along the shaft, even near its
     * bottom, it goes to the top. With more than one in range, see {@link #findShaft} for which.
     */
    public static Vec3d snap(World level, BlockPos hit, int depth, int range) {
        BlockPos.Mutable at = new BlockPos.Mutable();
        int[] shaft = findShaft((x, y, z) -> {
            at.set(x, y, z);
            return level.isPosLoaded(at) && level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                    && level.getFluidState(at).isEmpty();
        }, (x, y, z) -> {
            at.set(x, y, z);
            return level.isPosLoaded(at) && level.getFluidState(at).isIn(FluidTags.WATER);
        }, hit.getX(), hit.getY(), hit.getZ(), depth, range);
        return shaft == null ? null : new Vec3d(shaft[0] + 0.5, shaft[1] + 1.0, shaft[2] + 0.5);
    }

    /**
     * The shaft an escape tunnel at {@code x, y, z} marks, as {x, top y, z, bottom y}, or null if
     * there is none: the best shaft at least {@link #SHAFT_SHOWN} deep within {@link #SHOWN_RANGE}
     * blocks. A snapped tunnel sits just above its shaft's top.
     */
    public static int[] shaftAt(World level, double x, double y, double z) {
        BlockPos.Mutable at = new BlockPos.Mutable();
        return findShaft((bx, by, bz) -> {
            at.set(bx, by, bz);
            return level.isPosLoaded(at) && level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                    && level.getFluidState(at).isEmpty();
        }, (bx, by, bz) -> {
            at.set(bx, by, bz);
            return level.isPosLoaded(at) && level.getFluidState(at).isIn(FluidTags.WATER);
        }, (int) Math.floor(x), (int) Math.floor(y - 0.5), (int) Math.floor(z), SHAFT_SHOWN, SHOWN_RANGE);
    }

    /** Whether a block can be fallen through. */
    @FunctionalInterface
    interface Open {
        boolean at(int x, int y, int z);
    }

    /**
     * The top block of the best 1x1 shaft, as {x, top y, z, bottom y}, with a block of it within {@code range} blocks of
     * {@code hx, hy, hz}: a column of at least {@code depth} open blocks, none with an open block
     * beside it. Null if there is none.
     *
     * <p>Among several, one with water at the bottom wins, since landing in it takes no damage;
     * then the longer, which takes the player further; then the nearer to where they aimed.
     *
     * @param water whether a block is water, for the block under a shaft
     */
    static int[] findShaft(Open open, Open water, int hx, int hy, int hz, int depth, int range) {
        int[] best = null;
        boolean bestWet = false;
        int bestLength = 0;
        double bestDistance = Double.MAX_VALUE;
        for (int x = hx - range; x <= hx + range; x++) {
            for (int z = hz - range; z <= hz + range; z++) {
                int across = (x - hx) * (x - hx) + (z - hz) * (z - hz);
                if (across > range * range) {
                    continue;
                }
                for (int y = hy - range; y <= hy + range; y++) {
                    if (!walled(open, x, y, z)) {
                        continue;
                    }
                    // Part of a shaft: follow it to both ends.
                    int top = y;
                    while (top - y < MAX_SHAFT && walled(open, x, top + 1, z)) {
                        top++;
                    }
                    int bottom = y;
                    while (y - bottom < MAX_SHAFT && walled(open, x, bottom - 1, z)) {
                        bottom--;
                    }
                    if (top - bottom + 1 >= depth) {
                        int nearestY = Math.clamp(hy, bottom, top);
                        double distance = Math.sqrt(across + (double) (hy - nearestY) * (hy - nearestY));
                        boolean wet = water.at(x, bottom - 1, z);
                        int length = top - bottom + 1;
                        boolean better = wet != bestWet ? wet
                                : length != bestLength ? length > bestLength
                                : distance < bestDistance;
                        if (distance <= range && (best == null || better)) {
                            best = new int[] {x, top, z, bottom};
                            bestWet = wet;
                            bestLength = length;
                            bestDistance = distance;
                        }
                    }
                    y = top; // the rest of this run is the same shaft
                }
            }
        }
        return best;
    }

    /** An open block with no open block beside it: part of a 1x1 shaft. */
    private static boolean walled(Open open, int x, int y, int z) {
        return open.at(x, y, z) && !open.at(x + 1, y, z) && !open.at(x - 1, y, z)
                && !open.at(x, y, z + 1) && !open.at(x, y, z - 1);
    }

    /**
     * The top of the fall after this tick: none while resting, otherwise the highest point since
     * the player last rested.
     */
    static double fallTop(double top, double y, boolean resting) {
        if (resting) {
            return Double.NaN;
        }
        return Double.isNaN(top) ? y : Math.max(top, y);
    }

    /** Whether a point is within the 3x3 chunks centred on the tunnel's chunk. */
    static boolean near(double x, double z, double tunnelX, double tunnelZ) {
        return Math.abs(chunk(x) - chunk(tunnelX)) <= CHUNK_REACH
                && Math.abs(chunk(z) - chunk(tunnelZ)) <= CHUNK_REACH;
    }

    private static int chunk(double coordinate) {
        return Math.floorDiv((int) Math.floor(coordinate), 16);
    }
}
