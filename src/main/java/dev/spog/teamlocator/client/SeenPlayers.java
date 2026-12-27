package dev.spog.teamlocator.client;

import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Everyone who has been in the tab list of each server since the game started, to suggest when
 * inviting. Kept by relay scope, which is how a group names its server. Game thread only.
 */
@Environment(EnvType.CLIENT)
public final class SeenPlayers {
    public record Seen(UUID id, String name) {
    }

    private static final int SWEEP_TICKS = 20;
    /** An account's name, which the made-up tab entries some servers fill their list with are not. */
    private static final Pattern ACCOUNT_NAME = Pattern.compile("\\w{2,16}");
    private static final Map<String, Map<UUID, String>> byServer = new HashMap<>();
    private static int ticks;

    private SeenPlayers() {
    }

    public static void tick(MinecraftClient mc) {
        if (++ticks % SWEEP_TICKS != 0 || mc.getNetworkHandler() == null) {
            return;
        }
        String scope = TeamConfig.currentRelayScope();
        if (scope == null) {
            return;
        }
        for (PlayerListEntry info : mc.getNetworkHandler().getListedPlayerListEntries()) {
            add(scope, info.getProfile().id(), info.getProfile().name());
        }
    }

    /** Notes a player as seen on {@code scope}; public for the client gametest. */
    public static void add(String scope, UUID id, String name) {
        // Version 2 is what servers give the NPCs they spawn as players.
        if (id != null && id.version() != 2 && name != null && ACCOUNT_NAME.matcher(name).matches()) {
            byServer.computeIfAbsent(scope, k -> new HashMap<>()).put(id, name);
        }
    }

    /** The player seen on {@code scope} by this exact name, in any case, or null. */
    public static Seen named(String scope, String name) {
        for (Map.Entry<UUID, String> e : byServer.getOrDefault(scope, Map.of()).entrySet()) {
            if (e.getValue().equalsIgnoreCase(name)) {
                return new Seen(e.getKey(), e.getValue());
            }
        }
        return null;
    }

    /**
     * Players seen on {@code scope} whose name has {@code typed} in it, those starting with it
     * first, then by name; at most {@code limit}, and none in {@code except}.
     */
    public static List<Seen> matching(String scope, String typed, Collection<UUID> except, int limit) {
        String part = typed.trim().toLowerCase(Locale.ROOT);
        if (part.isEmpty()) {
            return List.of();
        }
        Set<UUID> skip = Set.copyOf(except);
        List<Seen> starts = new ArrayList<>();
        List<Seen> contains = new ArrayList<>();
        byServer.getOrDefault(scope, Map.of()).forEach((id, name) -> {
            int at = name.toLowerCase(Locale.ROOT).indexOf(part);
            if (at >= 0 && !skip.contains(id)) {
                (at == 0 ? starts : contains).add(new Seen(id, name));
            }
        });
        starts.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        contains.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        starts.addAll(contains);
        return List.copyOf(starts.subList(0, Math.min(limit, starts.size())));
    }
}
