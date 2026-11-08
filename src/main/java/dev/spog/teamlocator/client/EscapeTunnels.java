package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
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
    /** How far, in blocks either way, from where the player is looking a shaft is looked for. */
    private static final int SNAP_REACH = 2;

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
     * above the nearest 1x1 shaft at least {@code depth} deep within a couple of blocks, or null if
     * there is none.
     */
    public static Vec3d snap(World level, BlockPos hit, int depth) {
        BlockPos.Mutable at = new BlockPos.Mutable();
        int[] shaft = findShaft((x, y, z) -> {
            at.set(x, y, z);
            return level.isPosLoaded(at) && level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                    && level.getFluidState(at).isEmpty();
        }, hit.getX(), hit.getY(), hit.getZ(), depth, SNAP_REACH);
        return shaft == null ? null : new Vec3d(shaft[0] + 0.5, shaft[1] + 1.0, shaft[2] + 0.5);
    }

    /** Whether a block can be fallen through. */
    @FunctionalInterface
    interface Open {
        boolean at(int x, int y, int z);
    }

    /**
     * The top block of the nearest 1x1 shaft within {@code reach} blocks across of {@code hx, hz}
     * whose top is within {@code depth} blocks above or below {@code hy}: a column of at least
     * {@code depth} open blocks with no open block beside any of them, under one that is not
     * walled in like that. Nearest across first, then nearest in height. Null if there is none.
     */
    static int[] findShaft(Open open, int hx, int hy, int hz, int depth, int reach) {
        int[] best = null;
        int bestAcross = Integer.MAX_VALUE;
        int bestUp = Integer.MAX_VALUE;
        int low = hy - 2 * depth - 2;
        int high = hy + depth + 2;
        for (int x = hx - reach; x <= hx + reach; x++) {
            for (int z = hz - reach; z <= hz + reach; z++) {
                int across = (x - hx) * (x - hx) + (z - hz) * (z - hz);
                if (across > bestAcross) {
                    continue;
                }
                // Up the column, counting walled-in open blocks; a run long enough, ending under a
                // block that is not walled in, is a shaft whose top is the last block of the run.
                int run = 0;
                for (int y = low; y <= high + 1; y++) {
                    boolean walled = y <= high && open.at(x, y, z) && !open.at(x + 1, y, z)
                            && !open.at(x - 1, y, z) && !open.at(x, y, z + 1) && !open.at(x, y, z - 1);
                    if (walled) {
                        run++;
                        continue;
                    }
                    int top = y - 1;
                    if (run >= depth && top - hy <= depth && hy - top <= depth) {
                        int up = Math.abs(top - hy);
                        if (across < bestAcross || up < bestUp) {
                            best = new int[] {x, top, z};
                            bestAcross = across;
                            bestUp = up;
                        }
                    }
                    run = 0;
                }
            }
        }
        return best;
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
