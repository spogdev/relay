package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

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
 * </ul>
 * Older versions also sent the world's hashed seed, which told apart backends behind one proxy. 26.4
 * no longer sends it, so the tag carries a fixed zero in its place: every backend behind an address
 * reads as one server, as it did with a server that hid its seed, and the tab list and loaded players
 * below still tell who is here.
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
    public static void connecting(ServerAddress address, TransferState transfer) {
        transferredTo = transfer == null ? null
                : address.getHost().toLowerCase(Locale.ROOT) + ":" + address.getPort();
    }

    /**
     * Whether a teammate is on our server. Being in our tab list or loaded in our world is proof the
     * game itself gives us, so it wins over the tags; only someone with neither and a different tag
     * counts as elsewhere. A network sharing one tab list across its servers reads as one server,
     * which is the safe way to be wrong: they show as they did before servers could be told apart.
     */
    public static boolean sameServer(Minecraft mc, TrackedPos teammate) {
        if (teammate.onServer(current(mc))) {
            return true;
        }
        if (mc.getConnection() != null && mc.getConnection().getPlayerInfo(teammate.id()) != null) {
            return true;
        }
        return mc.level != null && mc.level.getPlayerByUUID(teammate.id()) != null;
    }

    /** Teammates to draw in this world: {@link ClientState#latest()}, less those elsewhere. */
    public static List<TrackedPos> here(Minecraft mc) {
        List<TrackedPos> out = ClientState.latest();
        out.removeIf(p -> !sameServer(mc, p));
        return out;
    }

    /** This client's server and world, as sent with its position; null when not in a world. */
    public static String current(Minecraft mc) {
        if (mc.level == null) {
            return null;
        }
        String address = transferredTo;
        // No seed to send: 26.4 dropped it from the join packet.
        return (address == null ? "" : address) + "/0";
    }
}
