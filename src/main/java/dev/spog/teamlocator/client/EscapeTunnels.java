package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;

import java.util.Set;
import java.util.UUID;

/**
 * Uses up teammates' escape tunnels: when this player falls far enough near one, it goes.
 *
 * <p>Each player who received a tunnel watches only their own fall, since that is the one they can
 * see exactly. Falling {@link #FALL_BLOCKS} or more while within the 3x3 chunks centred on the
 * tunnel's chunk removes it here at once and tells the relay, which removes it for its owner and
 * everyone else it was sent to. A tunnel's owner never uses up their own.
 */
@Environment(EnvType.CLIENT)
public final class EscapeTunnels {
    /** How far a player must fall to use up a tunnel. */
    public static final double FALL_BLOCKS = 20.0;
    /** How many chunks from the tunnel's own chunk, in each direction, a fall still counts. */
    private static final int CHUNK_REACH = 1;

    /** The highest point of the current fall, or NaN when not falling. */
    private static double fallTop = Double.NaN;
    private static LocalPlayer tracked;

    private EscapeTunnels() {
    }

    /** Each client tick. */
    public static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        if (player != tracked) {
            // A new world or a respawn: whatever fall was under way is over.
            tracked = player;
            fallTop = Double.NaN;
        }
        if (player == null || client.getUser() == null) {
            return;
        }
        boolean resting = player.onGround() || player.isInLiquid() || player.onClimbable()
                || player.getAbilities().flying || player.isFallFlying() || player.isPassenger();
        fallTop = fallTop(fallTop, player.getY(), resting);
        if (Double.isNaN(fallTop) || fallTop - player.getY() < FALL_BLOCKS) {
            return;
        }
        UUID self = client.getUser().getProfileId();
        Identifier dimension = player.level().dimension().identifier();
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
