package dev.spog.teamlocator.client;

import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.toast.SporeToast;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/**
 * Every toast the mod shows, and the one place that decides whether and how it shows.
 *
 * <p>Each kind can be switched off on the Toasts tab, and they are drawn either in the Spore style
 * -- the default -- or as vanilla's own system toasts.
 *
 * <p>The connection toasts share one token, so a reconnect landing while "lost" is still up swaps it
 * for "restored" instead of leaving two contradictory toasts stacked. They are fired only on real
 * state changes -- never per reconnect attempt -- by {@code RelayClient}, which tracks the edge.
 */
@Environment(EnvType.CLIENT)
public final class RelayToasts {
    /** The toasts the mod shows, each of which can be switched off on its own. */
    public enum Kind {
        CONNECTION_LOST("relay.config.toast.connection_lost"),
        CONNECTION_RESTORED("relay.config.toast.connection_restored"),
        BANNED("relay.config.toast.banned"),
        UPDATE_AVAILABLE("relay.config.toast.update_available"),
        GROUP_INVITE("relay.config.toast.group_invite");

        /** The label of this toast's switch on the Toasts tab. */
        public final String labelKey;

        Kind(String labelKey) {
            this.labelKey = labelKey;
        }
    }

    /**
     * One toast at a time per token, in either style: vanilla's are matched on these ids, and a
     * Spore toast takes any object as its token, so the same ids serve for both.
     */
    private static final SystemToast.SystemToastId CONNECTION_TOAST = new SystemToast.SystemToastId();
    private static final SystemToast.SystemToastId UPDATE_TOAST = new SystemToast.SystemToastId();
    private static final SystemToast.SystemToastId INVITE_TOAST = new SystemToast.SystemToastId();
    private static final int CONNECTION_LOST_ACCENT = 0xFFE8A04C;
    private static final int BANNED_ACCENT = 0xFFE05A50;

    private RelayToasts() {
    }

    /** The relay connection dropped; we are retrying in the background. */
    public static void connectionLost() {
        show(Kind.CONNECTION_LOST, CONNECTION_TOAST, CONNECTION_LOST_ACCENT,
                RelayLang.text("relay.connection.lost"),
                RelayLang.text("relay.connection.lost.detail"));
    }

    /** The relay is back and authenticated. */
    public static void connectionRestored() {
        show(Kind.CONNECTION_RESTORED, CONNECTION_TOAST, SporeTheme.SWITCH_ON,
                RelayLang.text("relay.connection.restored"),
                RelayLang.text("relay.connection.restored.detail"));
    }

    /**
     * This account is blacklisted on the relay. Shown once per run of rejections rather than on
     * every retry — a ban is a standing state, and repeating the generic "reconnecting..." toast
     * would wrongly suggest the relay is merely down.
     */
    public static void banned() {
        show(Kind.BANNED, CONNECTION_TOAST, BANNED_ACCENT,
                RelayLang.text("relay.banned.title"),
                RelayLang.text("relay.banned.detail"));
    }

    /** A newer Relay is out for this Minecraft version; see {@link UpdateChecker}. */
    public static void updateAvailable(int behind) {
        show(Kind.UPDATE_AVAILABLE, UPDATE_TOAST, SporeTheme.ACCENT,
                RelayLang.text("relay.update.title"),
                RelayLang.text(behind == 1 ? "relay.update.detail.one" : "relay.update.detail", behind));
    }

    /** Someone invited this player to a group; answered from the Groups tab. */
    public static void groupInvite(String from, String group) {
        show(Kind.GROUP_INVITE, INVITE_TOAST, SporeTheme.ACCENT,
                RelayLang.text("relay.groups.invite.toast", from == null ? "?" : from),
                RelayLang.text("relay.groups.invite.toast.detail", group == null ? "?" : group));
    }

    /** What a toast looks like now, for the Toasts tab when the style is switched. */
    public static void preview() {
        show(null, NoToken.INSTANCE, SporeTheme.ACCENT, RelayLang.text("relay.config.toast.preview"),
                RelayLang.text("relay.config.toast.preview.detail"));
    }

    /** Whether a kind of toast is switched on. */
    public static boolean enabled(Kind kind) {
        TeamConfig config = TeamLocatorClient.CONFIG;
        return switch (kind) {
            case CONNECTION_LOST -> config.toastConnectionLost;
            case CONNECTION_RESTORED -> config.toastConnectionRestored;
            case BANNED -> config.toastBanned;
            case UPDATE_AVAILABLE -> config.toastUpdateAvailable;
            case GROUP_INVITE -> config.toastGroupInvite;
        };
    }

    /** Switches a kind of toast on or off; the caller saves. */
    public static void setEnabled(Kind kind, boolean on) {
        TeamConfig config = TeamLocatorClient.CONFIG;
        switch (kind) {
            case CONNECTION_LOST -> config.toastConnectionLost = on;
            case CONNECTION_RESTORED -> config.toastConnectionRestored = on;
            case BANNED -> config.toastBanned = on;
            case UPDATE_AVAILABLE -> config.toastUpdateAvailable = on;
            case GROUP_INVITE -> config.toastGroupInvite = on;
        }
    }

    /** Marks a preview as having no token of its own, so previews stack rather than replace. */
    private enum NoToken { INSTANCE }

    /**
     * Toasts must be added on the game thread; relay state changes happen on the WebSocket receive
     * thread or the relay executor.
     *
     * @param kind which toast this is, or null for a preview, which always shows
     */
    private static void show(Kind kind, Object token, int accent, Component title, Component detail) {
        if (kind != null && !enabled(kind)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (TeamLocatorClient.CONFIG.customToasts) {
                SporeToast.show(new SporeToast(token == NoToken.INSTANCE ? SporeToast.NO_TOKEN : token,
                        title, detail, SporeToast.DEFAULT_DISPLAY_MS, accent));
            } else if (token instanceof SystemToast.SystemToastId id) {
                SystemToast.addOrUpdate(mc.gui.toastManager(), id, title, detail);
            } else {
                SystemToast.add(mc.gui.toastManager(), new SystemToast.SystemToastId(), title, detail);
            }
        });
    }
}
