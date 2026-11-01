package dev.spog.teamlocator.client;

import dev.spog.teamlocator.mixin.client.BiomeManagerAccessor;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.CookieStorage;
import net.minecraft.client.network.ServerAddress;

import java.util.List;
import java.util.Locale;

/**
 * Which server, of the several a network can run behind one address, this client is on -- so a
 * teammate in the hub is not drawn as a marker in lifesteal at the same coordinates.
 *
 * <p>The client is never told which backend a proxy put it on, so two things stand in for it:
 * <ul>
 *   <li>the address a transfer sent us to, for networks that move players between servers with
 *       transfers rather than a proxy -- each server then has an address of its own;</li>
 *   <li>the world's hashed seed, which every server sends when you join a world. Backends behind a
 *       proxy almost always have their own worlds, and so their own seeds, while shards of one world
 *       share its seed and so still count as one server.</li>
 * </ul>
 * A server that hides its seed sends the same value from every backend, which reads as one server
 * -- how everything behaved before this existed.
 *
 * <p>Those are only hints, and they can differ for two players side by side: a server may send each
 * world its own seed or randomise it per player against seed cracking, and one player may have been
 * transferred in while the other joined directly. So a differing tag only counts when nothing says
 * otherwise: see {@link #sameServer}.
 */
@Environment(EnvType.CLIENT)
public final class WorldIdentity {
    /** Where the last transfer sent us, or null when the last connection was not a transfer. */
    private static volatile String transferredTo;

    private WorldIdentity() {
    }

    /** Every connection starts here; only a transfer carries an address of its own. */
    public static void connecting(ServerAddress address, CookieStorage transfer) {
        transferredTo = transfer == null ? null
                : address.getAddress().toLowerCase(Locale.ROOT) + ":" + address.getPort();
    }

    /**
     * Whether a teammate is on our server. Being in our tab list or loaded in our world is proof the
     * game itself gives us, so it wins over the tags; only someone with neither and a different tag
     * counts as elsewhere. A network sharing one tab list across its servers reads as one server,
     * which is the safe way to be wrong: they show as they did before servers could be told apart.
     */
    public static boolean sameServer(MinecraftClient mc, TrackedPos teammate) {
        if (teammate.onServer(current(mc))) {
            return true;
        }
        if (mc.getNetworkHandler() != null
                && mc.getNetworkHandler().getPlayerListEntry(teammate.id()) != null) {
            return true;
        }
        return mc.world != null && mc.world.getPlayerByUuid(teammate.id()) != null;
    }

    /** Teammates to draw in this world: {@link ClientState#latest()}, less those elsewhere. */
    public static List<TrackedPos> here(MinecraftClient mc) {
        List<TrackedPos> out = ClientState.latest();
        out.removeIf(p -> !sameServer(mc, p));
        return out;
    }

    /** This client's server and world, as sent with its position; null when not in a world. */
    public static String current(MinecraftClient mc) {
        if (mc.world == null) {
            return null;
        }
        long seed = ((BiomeManagerAccessor) mc.world.getBiomeAccess()).relay$biomeZoomSeed();
        String address = transferredTo;
        return (address == null ? "" : address) + "/" + Long.toHexString(seed);
    }
}
