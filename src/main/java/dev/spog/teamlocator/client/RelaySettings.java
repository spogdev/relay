package dev.spog.teamlocator.client;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.gui.TeamLocatorConfigScreen;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.List;

/**
 * What the relay says about this mod's settings screen: whether trust lists still exist, and the
 * banners to show in it. Sent with {@code auth-ok} and again on a change, and kept in the config so
 * it holds at the menu and before the relay answers.
 */
@Environment(EnvType.CLIENT)
public final class RelaySettings {
    private static final Gson GSON = new Gson();
    private static final int MAX_BANNERS = 20;
    private static final int MAX_TEXT = 500;

    public boolean trustList = true;
    public List<Banner> banners = new ArrayList<>();

    /** A message in the settings screen: which tab, and what it goes above. */
    public static final class Banner {
        public String tab;
        /** {@code top}, {@code bottom}, or the name of a setting or {@code section.<name>}. */
        public String before;
        /** May break lines, and link to the Groups menu as {@code [words](groups)}. */
        public String text;

        public Banner() {
        }

        public Banner(String tab, String before, String text) {
            this.tab = tab;
            this.before = before;
            this.text = text;
        }
    }

    /** The settings in a relay frame, or null if it cannot be read. */
    public static RelaySettings parse(JsonObject json) {
        try {
            RelaySettings settings = GSON.fromJson(json, RelaySettings.class);
            if (settings != null) {
                settings.clean();
            }
            return settings;
        } catch (JsonParseException e) {
            return null;
        }
    }

    /** Drops what cannot be shown, and bounds the rest: the text ends up on the player's screen. */
    public void clean() {
        List<Banner> kept = new ArrayList<>();
        if (banners != null) {
            for (Banner b : banners) {
                if (b == null || b.tab == null || b.text == null || kept.size() >= MAX_BANNERS) {
                    continue;
                }
                // No section signs or control characters, bar the line break.
                String text = b.text.replaceAll("[\\u00a7\\p{Cntrl}&&[^\\n]]", "");
                if (!text.isBlank()) {
                    kept.add(new Banner(b.tab, b.before,
                            text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text));
                }
            }
        }
        banners = kept;
    }

    /**
     * Takes what the relay said, or null when it says nothing, as an older relay does. In effect at
     * once, for whatever is sent next; a settings screen that is open follows on the game thread.
     */
    public static void apply(RelaySettings next) {
        TeamConfig config = TeamLocatorClient.CONFIG;
        if (GSON.toJson(next).equals(GSON.toJson(config.relaySettings))) {
            return;
        }
        boolean had = config.trustListEnabled();
        config.relaySettings = next;
        boolean tabsChanged = had != config.trustListEnabled();
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            config.save();
            if (tabsChanged && mc.currentScreen instanceof TeamLocatorConfigScreen screen) {
                screen.reopen();
            }
        });
    }
}
