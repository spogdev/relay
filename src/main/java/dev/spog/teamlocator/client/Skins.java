package dev.spog.teamlocator.client;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.spog.teamlocator.TeamLocatorConstants;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.player.SkinTextures;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A player's skin by UUID, whether or not they are in our tab list.
 *
 * <p>The tab list comes first, but only holds players on our own server, so a teammate on another
 * backend of the same network -- a different shard, say -- drew as the default skin. When it has
 * no entry, their profile is fetched from Mojang in the background; the default skin stands in
 * until it arrives, or while the lookup keeps failing.
 *
 * <p>What Mojang answers is saved to {@code config/relay-skins.json}, so a face is there straight
 * away next time. (Only the signed address of the skin: the game keeps the image itself.) Joining
 * a server marks the answers more than a few days old, and each is fetched again the next time
 * that player's face is drawn, the old face staying up meanwhile.
 */
@Environment(EnvType.CLIENT)
public final class Skins {
    private static final String TEXTURES = "textures";
    private static final long MAX_AGE_MILLIS = 3 * 24 * 60 * 60 * 1000L;
    private static final Gson GSON = new Gson();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir()
            .resolve(TeamLocatorConstants.MOD_ID + "-skins.json");

    /** Mojang's answer for one player: their signed textures property, and when it was fetched. */
    private record Saved(String value, String signature, long at) {
    }

    private static final Map<UUID, Saved> saved = new ConcurrentHashMap<>();
    private static final Map<UUID, SkinTextures> loaded = new ConcurrentHashMap<>();
    /** Every player a lookup has been started for since the last join, so each is asked about once. */
    private static final Set<UUID> requested = ConcurrentHashMap.newKeySet();
    /** Saved answers that were old at the last join and have not been fetched again yet. */
    private static final Set<UUID> stale = ConcurrentHashMap.newKeySet();

    static {
        read();
    }

    private Skins() {
    }

    /** The tab list's skin, else the saved or fetched one, else the default while (or if) that fails. */
    public static SkinTextures of(MinecraftClient mc, UUID id) {
        if (mc.getNetworkHandler() != null) {
            PlayerListEntry info = mc.getNetworkHandler().getPlayerListEntry(id);
            if (info != null && info.getSkinTextures() != null) {
                return info.getSkinTextures();
            }
        }
        if (requested.add(id)) {
            Saved known = saved.get(id);
            if (known == null) {
                fetch(mc, id);
            } else if (!loaded.containsKey(id)) {
                load(mc, id, known).thenAccept(found -> {
                    if (!found) {
                        fetch(mc, id);
                    }
                });
            }
        }
        if (stale.remove(id)) {
            fetch(mc, id);
        }
        SkinTextures skin = loaded.get(id);
        return skin != null ? skin : DefaultSkinHelper.getSkinTextures(id);
    }

    /** On joining a server: old answers are due again, and lookups that failed get another try. */
    public static void joinedServer() {
        requested.clear();
        long now = System.currentTimeMillis();
        saved.forEach((id, s) -> {
            // Also one from the future, saved while the clock was wrong.
            if (Math.abs(now - s.at()) > MAX_AGE_MILLIS) {
                stale.add(id);
            }
        });
    }

    private static void fetch(MinecraftClient mc, UUID id) {
        // The profile resolver blocks on Mojang's session server, so off the render thread.
        CompletableFuture.supplyAsync(() -> mc.getApiServices().profileResolver().getProfileById(id))
                .thenAccept(profile -> profile.flatMap(p -> p.properties().get(TEXTURES).stream().findFirst())
                        .ifPresent(p -> {
                            Saved answer = new Saved(p.value(), p.signature(), System.currentTimeMillis());
                            saved.put(id, answer);
                            write();
                            load(mc, id, answer);
                        }))
                .exceptionally(e -> {
                    TeamLocatorConstants.LOGGER.debug("Could not fetch the skin of {}: {}", id, e.toString());
                    return null;
                });
    }

    /** Loads the skin an answer points to, from the game's own copy or the internet; false if it could not. */
    private static CompletableFuture<Boolean> load(MinecraftClient mc, UUID id, Saved answer) {
        GameProfile profile = new GameProfile(id, "", new PropertyMap(ImmutableMultimap.of(TEXTURES,
                new Property(TEXTURES, answer.value(), answer.signature()))));
        return mc.getSkinProvider().fetchSkinTextures(profile)
                .exceptionally(e -> Optional.empty())
                .thenApply(skin -> {
                    skin.ifPresent(s -> loaded.put(id, s));
                    return skin.isPresent();
                });
    }

    private static void read() {
        try {
            if (Files.exists(PATH)) {
                Map<UUID, Saved> map = GSON.fromJson(Files.readString(PATH, StandardCharsets.UTF_8),
                        new TypeToken<Map<UUID, Saved>>() { }.getType());
                if (map != null) {
                    map.forEach((id, s) -> {
                        if (id != null && s != null && s.value() != null) {
                            saved.put(id, s);
                        }
                    });
                }
            }
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.warn("Could not read the saved skins; they will be fetched again", e);
        }
    }

    private static synchronized void write() {
        try {
            Files.createDirectories(PATH.getParent());
            Path temp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(saved), StandardCharsets.UTF_8);
            Files.move(temp, PATH, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.warn("Could not save the skins", e);
        }
    }

    /** When this player's skin was last fetched, or 0 if it is not saved; for the client gametest. */
    public static long savedAtForTest(UUID id) {
        Saved s = saved.get(id);
        return s != null ? s.at() : 0;
    }

    /** Makes a saved skin look this old; for the client gametest. */
    public static void ageForTest(UUID id, long millis) {
        saved.computeIfPresent(id, (k, s) -> new Saved(s.value(), s.signature(), s.at() - millis));
    }
}
