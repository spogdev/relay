package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.UUID;

/** The name to show for a player, wherever they are. */
@Environment(EnvType.CLIENT)
public final class PlayerNames {
    private PlayerNames() {
    }

    /**
     * A test player's name, then the name cached on their trust-list entry (which works when they
     * are not on our server), then the tab list, then a UUID stub so a player is never nameless.
     */
    public static String displayName(Minecraft mc, UUID player) {
        String name = TestPlayers.name(player);
        if (name != null) {
            return name;
        }
        name = TeamLocatorClient.CONFIG.nameFor(player);
        if (name != null) {
            return name;
        }
        if (mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(player);
            if (info != null) {
                return info.getProfile().name();
            }
        }
        return player.toString().substring(0, 8);
    }

    /** How often a player's name is looked up again while they stay on the relay. */
    private static final long RECHECK_MILLIS = 10 * 60 * 1000L;
    /** When each player's name was last looked up. */
    private static final java.util.Map<UUID, Long> checkedAt = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A player is on the relay: look up what their account is called now, and update the name
     * saved on the trust list if it has changed. The saved name is only what they were called when
     * added, and names change. At most once every ten minutes a player; safe from any thread.
     */
    public static void check(UUID player) {
        if (TestPlayers.name(player) != null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = checkedAt.get(player);
        if (last != null && now - last < RECHECK_MILLIS) {
            return;
        }
        checkedAt.put(player, now);
        dev.spog.teamlocator.client.net.NameLookup.currentName(player).thenAccept(name -> {
            if (name == null || name.isBlank()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (TeamLocatorClient.CONFIG.rename(player, name)) {
                    TeamLocatorClient.CONFIG.save();
                }
            });
        });
    }
}
