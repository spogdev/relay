package dev.spog.teamlocator.client.net;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.ClientState;
import dev.spog.teamlocator.client.PlayerNames;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingState;
import dev.spog.teamlocator.client.RelayToasts;
import dev.spog.teamlocator.client.TrackedPos;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import dev.spog.teamlocator.client.RelayChatMessages;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.RelaySounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The mod's connection to the user's relay service: a JDK-builtin {@link WebSocket} (no extra
 * dependency shipped in the mod jar) speaking the relay's JSON protocol.
 *
 * <p>Authentication proves account ownership with Mojang: the relay issues a nonce, we call
 * {@code sessionService.joinServer(profileId, accessToken, nonce)}, and the relay confirms it with
 * {@code hasJoinedServer}. The relay then attributes this connection to the UUID <em>Mojang</em>
 * reports — nothing we claim is trusted, and nobody can impersonate us.
 *
 * <p>Reconnects with capped exponential backoff for as long as the relay is wanted — including
 * after a rejected handshake, which a relay reboot produces for every in-flight client — so a
 * restarted relay is picked up again automatically. All sends are serialized through a
 * {@link CompletableFuture} chain because the JDK WebSocket forbids overlapping send operations.
 */
@Environment(EnvType.CLIENT)
public final class RelayClient {
    private static final Gson GSON = new Gson();
    /**
     * 4 drops help alerts: a relay that knows it sends this client none, and leaves it out of the
     * receivers it reports to older clients. The relay accepts older clients from v1 up (and treats
     * newer ones as its own version), so this need not move in lockstep with the relay.
     */
    private static final int PROTOCOL_VERSION = 6;
    /**
     * Ceiling for reconnect backoff. 15s so a relay that goes down (reboot, redeploy) is picked up
     * again within ~15s of returning, rather than leaving clients dark for up to half a minute.
     */
    private static final long MAX_BACKOFF_MS = 15_000L;
    /** Floor for the retry delay after a rejected handshake; see {@link #onAuthFail(String)}. */
    private static final long AUTH_FAIL_BACKOFF_MS = 15_000L;
    /**
     * Floor for the retry delay after Mojang's own client-side rate limiter refuses a joinServer.
     *
     * <p>authlib wraps joinServer in a RateLimiter that allows roughly one call every 15s and throws
     * ("RateLimiter disallowed request") rather than queueing. Our backoff starts at 1s, so a burst
     * of reconnects — relay restart, redeploy, flaky link — spent its first few attempts inside that
     * window and got refused, and because a refusal scheduled another reconnect it fed itself.
     *
     * <p>Worse, vanilla calls joinServer too when joining a real server. A mod stuck in that loop can
     * eat the token the player's own server join needs, turning log noise into a failed join. So a
     * rate-limit refusal backs off past the limiter's window instead of retrying inside it.
     */
    private static final long RATE_LIMIT_BACKOFF_MS = 20_000L;
    /**
     * How long a drop has to last before the user is told. Long enough to cover a retry held back by
     * {@link #RATE_LIMIT_BACKOFF_MS}, so a blip never shows "lost" and then "restored" straight after.
     */
    private static final long LOST_TOAST_GRACE_MS = 20_000L;
    /**
     * The auth-fail reason a relay sends to a blacklisted player. Mirrors
     * {@code Messages.REASON_BANNED}; matched as a code so the relay's wording can change freely.
     */
    private static final String BANNED_REASON = "banned";

    /** Runs the blocking Mojang joinServer call and reconnect timers; never the game thread. */
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "teamlocator-relay");
        t.setDaemon(true);
        return t;
    });

    /** Supplies the current position-sharing set from config (breaks a class cycle). */
    private final Supplier<Set<UUID>> sharingSet;
    /** Supplies the mutual-trust set from config; gates map pings and chat relay-side. */
    private final Supplier<Set<UUID>> alertSet;
    /**
     * Run once every time auth succeeds, including after a reconnect. Lets the client re-push state
     * the relay only learns incrementally (armor), which a new socket would otherwise never see.
     */
    private final Runnable onReauthenticated;

    private volatile WebSocket socket;
    private volatile boolean authenticated;
    /** Set while the player is on a server and wants the relay; cleared by {@link #disconnect()}. */
    private volatile boolean active;
    private volatile String url = "";
    private volatile String mcServerKey = "";
    /**
     * The account UUID the live socket authenticated as, or null when not authenticated. Lets a
     * server transfer reuse the existing verified connection (a cheap {@code set-scope}) instead of a
     * full re-auth — but only while the player is still that same account. If they swapped accounts
     * from the menu (some mods allow this), this no longer matches and a full re-auth is forced, so
     * the relay never keeps attributing the connection to an account the player no longer controls.
     */
    private volatile UUID authedUuid;
    private volatile long backoffMs = 1_000L;
    private volatile long lastForcedMs = 0L;
    /** Whether the relay says this player has paid to choose any ping colour. */
    private volatile boolean customColor;
    private static final long FORCE_RECONNECT_GAP_MS = 5_000L;
    /**
     * When Mojang's rate limiter last refused a joinServer, so a successful auth immediately after
     * doesn't reset the backoff straight back into the limiter's window. 0 means "never".
     */
    private volatile long lastRateLimitMs = 0L;
    /**
     * When the player last joined a Minecraft server, so our first relay auth after a join yields
     * the shared Mojang limiter to vanilla instead of racing it. 0 means "never". See
     * {@link #noteServerJoin()} and the guard in {@link #onChallenge}.
     */
    private volatile long lastServerJoinMs = 0L;
    /**
     * When each player's last accepted map ping arrived, for the local per-player ping cooldown.
     * Bounded by the number of players you have ever seen ping in a session, so it needs no eviction.
     */
    private final java.util.Map<UUID, Long> lastMapPingAt = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * Generation counter for connection attempts. Every open() claims the next number, and every
     * async callback (handshake completion, listener events, the Mojang auth task) first checks it
     * still holds the latest one; a superseded attempt aborts its socket and goes silent instead of
     * acting. Without this, an attempt whose handshake was still in flight when a reconnect timer
     * fired could complete anyway, leaving TWO live sockets for one account — the relay then kicks
     * whichever authenticated first, the kicked one's listener schedules another connection, and
     * the two sockets kick each other forever (each cycle also burning a Mojang joinServer call,
     * which trips their rate limiter).
     */
    private final java.util.concurrent.atomic.AtomicLong attempt = new java.util.concurrent.atomic.AtomicLong();
    /**
     * True once we have told the user the connection dropped. Gates the connection toasts to real
     * state changes: reconnect attempts run every 15s while a relay is down, and toasting each
     * failure — or each success after a merely momentary blip — would be noise. Set when a
     * previously-authenticated connection has stayed lost for {@link #LOST_TOAST_GRACE_MS}, cleared
     * when auth succeeds again.
     */
    private volatile boolean notifiedDisconnect;
    /** The "lost" toast waiting out its grace period, or null; guarded by {@code this}. */
    private ScheduledFuture<?> lostToast;
    /** The relay's last verdict was a ban; its toast is shown once for each run of them. */
    private volatile boolean banned;
    /** Serializes sendText calls; the JDK WebSocket rejects overlapping sends. */
    private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);
    private final Object sendLock = new Object();

    public RelayClient(Supplier<Set<UUID>> sharingSet, Supplier<Set<UUID>> alertSet,
                       Runnable onReauthenticated) {
        this.sharingSet = sharingSet;
        this.alertSet = alertSet;
        this.onReauthenticated = onReauthenticated;
    }

    /** What the settings screen says of the connection. */
    public enum Status {
        CONNECTED,
        /** Not connected, with an attempt in flight or waiting for its turn. */
        RECONNECTING,
        /** Not connected and not trying to be. */
        DISCONNECTED,
        /** The relay turned this account away as banned; still retried, in case the ban is lifted. */
        BANNED
    }

    public Status status() {
        if (isReady()) {
            return Status.CONNECTED;
        }
        if (banned) {
            return Status.BANNED;
        }
        return active ? Status.RECONNECTING : Status.DISCONNECTED;
    }

    /** Stands in for the relay's verdict, for the client gametest. */
    public void setBannedForTest(boolean verdict) {
        banned = verdict;
    }

    /**
     * Drops the connection, if there is one, and makes a new attempt at once. Presses close together
     * count as one: each attempt calls Mojang's joinServer, whose rate limit the game shares.
     */
    public void reconnect() {
        long now = System.currentTimeMillis();
        if (now - lastForcedMs >= FORCE_RECONNECT_GAP_MS) {
            lastForcedMs = now;
            connect(url, mcServerKey);
        }
    }

    public boolean hasCustomColor() {
        return customColor;
    }

    /** Stands in for the relay's word on a payment, for the client gametest. */
    public void setCustomColorForTest(boolean unlocked) {
        customColor = unlocked;
    }

    public boolean isReady() {
        return authenticated && socket != null;
    }

    /** Connect (or switch) to the given relay for the given Minecraft-server scope. */
    public void connect(String relayUrl, String serverKey) {
        disconnect();
        if (relayUrl == null || relayUrl.isBlank() || serverKey == null) {
            return;
        }
        this.url = relayUrl.trim();
        this.mcServerKey = serverKey;
        this.active = true;
        this.backoffMs = 1_000L;
        executor.execute(this::open);
    }

    /**
     * Move to a new Minecraft-server scope, reusing the live authenticated socket when we can rather
     * than tearing it down and re-authenticating.
     *
     * <p>This is the fix for the shared-limiter problem at its root: a client that transfers between
     * servers on the same account keeps one verified connection and just tells the relay "I moved"
     * ({@code set-scope}). It never calls Mojang's joinServer again, so it can no longer race
     * vanilla's own join for authlib's single rate-limit token.
     *
     * <p>Falls back to a full {@link #connect} when reuse is not safe or not possible:
     * <ul>
     *   <li>the relay URL changed — a different relay must be handshaked from scratch;</li>
     *   <li>we are not currently authenticated — there is no socket to re-scope;</li>
     *   <li>the account changed since we authed (an account-switcher mod) — the relay must re-verify
     *       the new identity with Mojang, and reusing the socket would keep us attributed to an
     *       account the player no longer controls.</li>
     * </ul>
     * The account-change fallback does re-auth, and so does touch the limiter — but an account swap
     * happens at the menu, not on a server join, so its joinServer does not collide with vanilla's.
     */
    public void setScope(String relayUrl, String serverKey) {
        if (relayUrl == null || relayUrl.isBlank() || serverKey == null) {
            disconnect();
            return;
        }
        String trimmedUrl = relayUrl.trim();
        var user = Minecraft.getInstance().getUser();
        UUID current = user != null ? user.getProfileId() : null;
        boolean canReuse = isReady()
                && trimmedUrl.equals(this.url)
                && authedUuid != null && authedUuid.equals(current);
        if (!canReuse) {
            // No live same-account socket on the same relay: a full (re-)connect is the only option.
            connect(relayUrl, serverKey);
            return;
        }
        if (serverKey.equals(this.mcServerKey)) {
            return; // already scoped here; nothing to do (e.g. a redundant JOIN for the same server)
        }
        this.mcServerKey = serverKey;
        JsonObject o = new JsonObject();
        o.addProperty("type", "set-scope");
        o.addProperty("mcServer", serverKey);
        sendJson(o);
        // Re-push the state the relay would otherwise only relearn on a fresh auth. The socket did
        // not drop, so the relay still holds our trust and armor — but the client's active per-server
        // sharing list is scoped and has just changed with the server, so trust must be re-sent for
        // the new scope. Armor is only sent on change, so nudge the reporter to resend it too. The
        // new scope's position snapshot comes back from the relay in response to set-scope.
        sendTrust(sharingSet.get(), alertSet.get());
        onReauthenticated.run();
    }

    /** Drop the connection and stop reconnecting (player left the server or changed the URL). */
    public void disconnect() {
        active = false;
        authenticated = false;
        authedUuid = null;
        // Invalidate every in-flight attempt: a handshake completing after this must abort itself,
        // not install a socket the teardown could no longer see.
        attempt.incrementAndGet();
        // A deliberate teardown is not an outage: clear the edge so the next connect does not
        // report itself as a recovery from a drop the user never saw.
        cancelLostToast();
        notifiedDisconnect = false;
        WebSocket ws = socket;
        socket = null;
        if (ws != null) {
            try {
                ws.abort();
            } catch (Exception ignored) {
            }
        }
    }

    private void open() {
        if (!active) {
            return;
        }
        long gen = attempt.incrementAndGet();
        try {
            // Pin HTTP/1.1: with the default client, ALPN can negotiate HTTP/2 against servers
            // that support it (e.g. Caddy), and a WebSocket upgrade cannot ride an h2 connection —
            // the server answers 200 instead of 101 and the handshake fails.
            HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .build()
                    .newWebSocketBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(10))
                    .buildAsync(URI.create(url), new Listener(gen))
                    .whenComplete((ws, err) -> {
                        if (err != null) {
                            logConnectFailure(err);
                            scheduleReconnect(gen);
                        } else if (gen != attempt.get() || !active) {
                            // A newer attempt (or a disconnect) superseded this handshake while it
                            // was in flight; installing it would leave two live sockets.
                            abortQuietly(ws);
                        } else {
                            socket = ws;
                            sendJson(hello());
                        }
                    });
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.warn("Relay connect failed: {}", e.toString());
            scheduleReconnect(gen);
        }
    }

    private static void abortQuietly(WebSocket ws) {
        try {
            ws.abort();
        } catch (Exception ignored) {
        }
    }

    /** Log connect failures with enough detail to diagnose in the field (status, headers). */
    private static void logConnectFailure(Throwable err) {
        Throwable cause = err.getCause() != null ? err.getCause() : err;
        if (cause instanceof java.net.http.WebSocketHandshakeException whe && whe.getResponse() != null) {
            TeamLocatorConstants.LOGGER.warn("Relay handshake rejected: HTTP {} headers={}",
                    whe.getResponse().statusCode(), whe.getResponse().headers().map());
        } else {
            TeamLocatorConstants.LOGGER.warn("Relay connect failed: {}", cause.toString());
        }
    }

    private void scheduleReconnect(long gen) {
        // Only the latest attempt may drive the retry loop. A superseded socket reporting its own
        // death (the relay kicks the older of two connections for the same account) must not spawn
        // yet another connection — that is the two-sockets-kicking-each-other loop.
        if (gen != attempt.get()) {
            return;
        }
        boolean wasAuthenticated = authenticated;
        authenticated = false;
        authedUuid = null; // the socket is gone; a transfer now needs a full re-auth, not set-scope
        socket = null;
        if (!active) {
            return;
        }
        // Only the first failure after a working connection is worth a toast: every retry while the
        // relay stays down funnels through here too. A never-authenticated connection (relay down
        // when we joined) stays silent — the user never had the feature to lose.
        if (wasAuthenticated && !notifiedDisconnect) {
            armLostToast();
        }
        long delay = backoffMs;
        // Escalate for next time, but never clamp BELOW the shared-limiter window while we are inside
        // it. MAX_BACKOFF_MS (15s) is smaller than RATE_LIMIT_BACKOFF_MS (20s), so the ordinary cap
        // would pull a yield backoff back down to 15s — still inside authlib's ~15s joinServer window
        // — and the very next attempt would be refused again, re-arming the limiter forever. That loop
        // is what kept the limiter drained and blocked vanilla's own joinServer. While we are yielding
        // to vanilla (recently rate-limited, or a server join just fired), hold the longer floor so
        // the retry actually lands past the window.
        long cap = shouldYieldJoinServer() ? RATE_LIMIT_BACKOFF_MS : MAX_BACKOFF_MS;
        backoffMs = Math.min(Math.max(backoffMs * 2, delay), cap);
        // A retry that has been overtaken by a newer attempt, forced or not, must not open another.
        executor.schedule(() -> {
            if (gen == attempt.get()) {
                open();
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private synchronized void armLostToast() {
        if (lostToast == null) {
            lostToast = executor.schedule(this::lostToastDue, LOST_TOAST_GRACE_MS, TimeUnit.MILLISECONDS);
        }
    }

    private synchronized void lostToastDue() {
        // Null means it was cancelled just as it came due: the connection is back, or was let go.
        if (lostToast != null) {
            lostToast = null;
            notifiedDisconnect = true;
            RelayToasts.connectionLost();
        }
    }

    private synchronized void cancelLostToast() {
        if (lostToast != null) {
            lostToast.cancel(false);
            lostToast = null;
        }
    }

    // ---- outbound ----

    private JsonObject hello() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("type", "hello");
        o.addProperty("protocolVersion", PROTOCOL_VERSION);
        o.addProperty("mcServer", mcServerKey);
        o.addProperty("profileName", mc.getUser().getName());
        // Only for the dashboard's version breakdown; relays that predate it ignore the field.
        FabricLoader.getInstance().getModContainer(TeamLocatorConstants.MOD_ID).ifPresent(c ->
                o.addProperty("modVersion", c.getMetadata().getVersion().getFriendlyString()));
        return o;
    }

    public void sendTrust(Set<UUID> sharingWith, Set<UUID> alertsWith) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "trust-update");
        o.add("sharingWith", uuidArray(sharingWith));
        // Separate from sharingWith so the share toggle never cuts off map pings and chat, which
        // need trust both ways. An old relay simply ignores this field and keeps one set.
        o.add("alertsWith", uuidArray(alertsWith));
        sendIfReady(o);
        // Muted players ride along with every trust push, so the relay drops their chat, pings and
        // waypoints before they reach us. The relay has always honoured this, but nothing sent it.
        JsonObject blocked = new JsonObject();
        blocked.addProperty("type", "block-update");
        blocked.add("blocked", uuidArray(TeamLocatorClient.CONFIG.mutedPingSet()));
        sendIfReady(blocked);
    }

    /** Whether {@code player} is muted here. Checked on arrival too, for relays that drop nothing. */
    private static boolean muted(UUID player) {
        return TeamLocatorClient.CONFIG.mutedPingSet().contains(player);
    }

    private static com.google.gson.JsonArray uuidArray(Set<UUID> ids) {
        var arr = new com.google.gson.JsonArray();
        ids.forEach(u -> arr.add(u.toString()));
        return arr;
    }

    public void sendPosition(double x, double y, double z, String dimension, String world,
                             float health) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "position-update");
        o.addProperty("health", health);
        // Which server of a network we are on, so teammates elsewhere on it do not draw us here.
        if (world != null) {
            o.addProperty("world", world);
        }
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("dimension", dimension);
        // Our ping colour, so teammates can tint our HUD row to match our pings. Sent every update
        // rather than once at auth so changing it takes effect on their HUDs immediately; the relay
        // re-validates it against our own palette either way.
        Minecraft mc = Minecraft.getInstance();
        if (mc.getUser() != null) {
            o.addProperty("pingColor", PingPalette.own(mc.getUser().getProfileId()));
        }
        sendIfReady(o);
    }

    /**
     * Report our equipped armor. An empty list retracts what the relay holds — that is how opting
     * out of armor sharing takes effect immediately. Only sent when it changes; see
     * {@link dev.spog.teamlocator.client.ArmorReporter}.
     */
    public void sendArmor(List<dev.spog.teamlocator.client.ArmorPiece> pieces) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "armor-update");
        var arr = new com.google.gson.JsonArray();
        for (var piece : pieces) {
            JsonObject p = new JsonObject();
            p.addProperty("slot", piece.slot());
            p.addProperty("item", piece.item());
            p.addProperty("damage", piece.damage());
            p.addProperty("maxDamage", piece.maxDamage());
            arr.add(p);
        }
        o.add("armor", arr);
        sendIfReady(o);
    }

    /**
     * Place a location ping. {@code color} is only a request: the relay validates it against this
     * account's own palette and applies any administrator override, so what teammates actually see
     * is decided there, not here.
     */
    public void sendMapPing(double x, double y, double z, String dimension, String color,
                            PingKind kind) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "map-ping");
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("dimension", dimension);
        o.addProperty("color", color);
        o.addProperty("kind", kind.wireId);
        sendIfReady(o);
    }

    /**
     * Tell the relay we just dropped down {@code owner}'s escape tunnel, so it goes for everyone
     * who has it. The relay ignores this unless the tunnel was sent to us.
     */
    public void sendEscapeTunnelUsed(UUID owner) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "escape-tunnel-used");
        o.addProperty("player", owner.toString());
        sendIfReady(o);
    }

    /** Withdraw our own map ping, so it clears for teammates too rather than only locally. */
    public void sendRemoveMapPing() {
        JsonObject o = new JsonObject();
        o.addProperty("type", "remove-map-ping");
        sendIfReady(o);
    }

    /** Send a relay chat message. The prefix is a client-side trigger and is never transmitted. */
    public void sendChat(String text) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "chat");
        o.addProperty("text", text);
        sendIfReady(o);
    }

    /** Offer a waypoint to everyone we share with. One-way: they need not trust us back. */
    public void shareWaypoint(String name, int x, int y, int z, String dimension) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "share-waypoint");
        o.addProperty("name", name);
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("dimension", dimension);
        sendIfReady(o);
    }

    /**
     * A teammate's location ping. The colour is whatever the relay settled on — our own choice is
     * never applied to someone else's marker, and an administrator override arrives already applied.
     */
    private void onMapPing(JsonObject obj) {
        try {
            UUID owner = UUID.fromString(obj.get("player").getAsString());
            Identifier dim = Identifier.tryParse(obj.get("dimension").getAsString());
            String color = obj.has("color") ? obj.get("color").getAsString() : null;
            if (muted(owner) || !mapPingAllowed(owner)) {
                return;
            }
            PingKind kind = PingKind.fromWire(obj.has("kind") ? obj.get("kind").getAsString() : null);
            if (!obj.has("kind")) {
                // A relay too old to carry the kind still echoes our own ping back to us. Keep the
                // kind we placed rather than turning our own escape tunnel into a plain ping.
                PingState.Ping placed = PingState.get(owner);
                Minecraft mc = Minecraft.getInstance();
                if (placed != null && mc.getUser() != null
                        && owner.equals(mc.getUser().getProfileId())) {
                    kind = placed.kind();
                }
            }
            PingState.put(new PingState.Ping(
                    owner,
                    obj.get("x").getAsDouble(),
                    obj.get("y").getAsDouble(),
                    obj.get("z").getAsDouble(),
                    dim,
                    argbOf(color),
                    System.currentTimeMillis(),
                    kind));
            playMapPingSound(owner);
        } catch (RuntimeException e) {
            TeamLocatorConstants.LOGGER.debug("Bad map ping: {}", e.toString());
        }
    }

    /**
     * Shortest gap between two chimes from the same player. Purely an anti-spam floor: a teammate
     * placing pings faster than this is doing it deliberately, and one sound covers the burst.
     */
    private static final long PING_SOUND_COOLDOWN_MILLIS = 750L;

    /** When each player last made us chime, so a burst of pings does not machine-gun the sound. */
    private final java.util.Map<UUID, Long> lastPingSoundAt =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Chime for an arriving ping, unless we chimed for this player a moment ago.
     *
     * <p>Fires for our own pings too. The relay echoes every ping back to its placer, so this rides
     * that echo — which means the placer hears the same confirmation everyone else does, and a ping
     * that silently failed to reach the relay is distinguishable from one that landed.
     *
     * <p>An earlier version only chimed when the player had no ping on screen at all. That was
     * badly wrong in practice: pings are keyed per player and last for minutes, so every ping after
     * a teammate's first was silent until their marker expired. The guard is now a short per-player
     * cooldown, which stops a burst from machine-gunning the sound without ever swallowing a
     * genuine new callout.
     */
    private void playMapPingSound(UUID owner) {
        if (!TeamLocatorClient.CONFIG.mapPingSound) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        Long last = lastPingSoundAt.get(owner);
        if (last != null && now - last < PING_SOUND_COOLDOWN_MILLIS) {
            return;
        }
        lastPingSoundAt.put(owner, now);
        mc.execute(() -> mc.getSoundManager().playDelayed(
                SimpleSoundInstance.forUI(net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(RelaySounds.PING)), 0));
    }

    /**
     * Whether a map ping from {@code owner} is accepted, given the local per-player ping cooldown.
     *
     * <p>Purely a local viewing preference: a rejected ping is simply not drawn here, and nothing is
     * sent back, so it never affects what anyone else sees. Per-sender rather than global so one
     * teammate spamming pings cannot crowd out everyone else's.
     *
     * <p>Your own pings bypass the limit — you placed them deliberately, and having your own marker
     * silently fail to appear would read as the keybind being broken.
     */
    private boolean mapPingAllowed(UUID owner) {
        int cooldown = TeamLocatorClient.CONFIG.mapPingCooldownSeconds;
        if (cooldown <= 0) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getUser() != null && owner.equals(mc.getUser().getProfileId())) {
            return true;
        }
        long now = System.currentTimeMillis();
        Long last = lastMapPingAt.get(owner);
        if (last != null && now - last < cooldown * 1000L) {
            return false;
        }
        lastMapPingAt.put(owner, now);
        return true;
    }

    /** A teammate withdrew their ping (or the relay echoed our own removal back). */
    private void onMapPingRemoved(JsonObject obj) {
        try {
            PingState.remove(UUID.fromString(obj.get("player").getAsString()));
        } catch (RuntimeException e) {
            TeamLocatorConstants.LOGGER.debug("Bad ping removal: {}", e.toString());
        }
    }

    /**
     * A relay chat message. Rendered on the game thread, since it touches the chat GUI.
     *
     * <p>Honours {@code chatEnabled} as a receive gate too, so turning the feature off silences
     * incoming messages rather than only stopping outgoing ones.
     */
    private void onChat(JsonObject obj) {
        if (!TeamLocatorClient.CONFIG.chatEnabled) {
            return;
        }
        try {
            UUID sender = UUID.fromString(obj.get("player").getAsString());
            if (muted(sender) || TeamLocatorClient.CONFIG.isBlocked(sender)) {
                return;
            }
            String text = obj.get("text").getAsString();
            List<UUID> recipients = new ArrayList<>();
            if (obj.has("recipients")) {
                for (var e : obj.getAsJsonArray("recipients")) {
                    try {
                        recipients.add(UUID.fromString(e.getAsString()));
                    } catch (IllegalArgumentException ignored) {
                        // A malformed entry costs us one name in the tooltip, not the message.
                    }
                }
            }
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                // Another world's: every singleplayer world is one scope to the relay.
                if (!mc.isLocalServer()) {
                    RelayChatMessages.show(mc, sender, text, recipients);
                }
            });
        } catch (RuntimeException e) {
            TeamLocatorConstants.LOGGER.debug("Bad chat frame: {}", e.toString());
        }
    }

    /** A waypoint another player is offering. Presented as an offer; never auto-added. */
    private void onWaypoint(JsonObject obj) {
        try {
            UUID sender = UUID.fromString(obj.get("player").getAsString());
            if (muted(sender) || TeamLocatorClient.CONFIG.isBlocked(sender)) {
                return;
            }
            String name = obj.get("name").getAsString();
            int x = obj.get("x").getAsInt();
            int y = obj.get("y").getAsInt();
            int z = obj.get("z").getAsInt();
            String dimension = obj.has("dimension")
                    ? obj.get("dimension").getAsString() : "minecraft:overworld";
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (!mc.isLocalServer()) {
                    RelayChatMessages.showWaypoint(sender, name, x, y, z, dimension);
                }
            });
        } catch (RuntimeException e) {
            TeamLocatorConstants.LOGGER.debug("Bad waypoint frame: {}", e.toString());
        }
    }

    /** {@code #rrggbb} to opaque ARGB, falling back to white if the relay ever sends junk. */
    private static int argbOf(String hex) {
        if (hex != null && hex.length() == 7 && hex.charAt(0) == '#') {
            try {
                return 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
            } catch (NumberFormatException ignored) {
                // fall through to the default
            }
        }
        return 0xFFFFFFFF;
    }

    /** Sends a frame built elsewhere -- the group requests -- if the relay has let us in. */
    public void sendRaw(JsonObject o) {
        sendIfReady(o);
    }

    private void sendIfReady(JsonObject o) {
        if (isReady()) {
            sendJson(o);
        }
    }

    private void sendJson(JsonObject o) {
        WebSocket ws = socket;
        if (ws == null) {
            return;
        }
        String text = GSON.toJson(o);
        synchronized (sendLock) {
            sendChain = sendChain
                    .exceptionally(ignored -> null) // a failed send must not poison the chain
                    .thenCompose(ignored -> {
                        WebSocket current = socket;
                        return current != null
                                ? current.sendText(text, true)
                                : CompletableFuture.completedFuture(null);
                    });
        }
    }

    // ---- inbound ----

    private final class Listener implements WebSocket.Listener {
        /** The JDK WebSocket may deliver a text frame in fragments; accumulate until last. */
        private final StringBuilder partial = new StringBuilder();
        /** The attempt this socket belongs to; a superseded socket must not act on anything. */
        private final long gen;

        Listener(long gen) {
            this.gen = gen;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (gen != attempt.get()) {
                // Superseded while still receiving (e.g. its auth-ok racing a newer attempt):
                // acting on the frame would corrupt the newer connection's state.
                abortQuietly(webSocket);
                return null;
            }
            partial.append(data);
            if (last) {
                String message = partial.toString();
                partial.setLength(0);
                try {
                    handle(GSON.fromJson(message, JsonObject.class), gen);
                } catch (JsonParseException | IllegalStateException | NullPointerException e) {
                    TeamLocatorConstants.LOGGER.debug("Malformed relay frame: {}", e.toString());
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            TeamLocatorConstants.LOGGER.info("Relay connection closed ({} {})", statusCode, reason);
            scheduleReconnect(gen);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            TeamLocatorConstants.LOGGER.warn("Relay connection error: {}", error.toString());
            scheduleReconnect(gen);
        }
    }

    private void handle(JsonObject obj, long gen) {
        if (obj == null || !obj.has("type")) {
            return;
        }
        switch (obj.get("type").getAsString()) {
            case "auth-challenge" -> onChallenge(obj.get("serverId").getAsString(), gen);
            case "auth-ok" -> onAuthOk(obj);
            case "supporter" -> customColor = obj.has("customColor") && obj.get("customColor").getAsBoolean();
            case "client-config" -> {
                RelaySettings.apply(RelaySettings.parse(obj));
                TeamLocatorClient.syncToServer();
            }
            case "auth-fail" -> onAuthFail(obj.has("reason") ? obj.get("reason").getAsString() : "?", gen);
            case "position-snapshot" -> onSnapshot(obj);
            // Help alerts from older clients ("ping-broadcast") are ignored: this client has none.
            case "availability-probe" -> onAvailabilityProbe(obj);
            case "map-ping-broadcast" -> onMapPing(obj);
            case "map-ping-removed" -> onMapPingRemoved(obj);
            case "chat-broadcast" -> onChat(obj);
            case "waypoint-broadcast" -> onWaypoint(obj);
            default -> dev.spog.teamlocator.client.groups.Groups.handle(obj.get("type").getAsString(), obj);
        }
    }

    private void onChallenge(String serverId, long gen) {
        // joinServer is a blocking HTTP call to Mojang — keep it off the WebSocket receive thread.
        executor.execute(() -> {
            if (gen != attempt.get()) {
                return; // superseded while queued; don't burn a Mojang call for a dead socket
            }
            // Don't even attempt the join while vanilla may still hold Mojang's shared limiter.
            // authlib shares ONE limiter between our joinServer and vanilla's — vanilla calls it to
            // join a real server — so a join fired here that gets refused doesn't just fail our relay:
            // it re-arms the limiter right when the player is trying to connect to a server, blocking
            // THEM. That covers two cases: Mojang already refused us recently, AND the player just
            // joined a server (our connect fires on the same tick as vanilla's join). Skipping the
            // call and backing off keeps the relay entirely out of vanilla's way; the reconnect timer
            // tries again once the window has passed.
            if (shouldYieldJoinServer()) {
                TeamLocatorConstants.LOGGER.debug(
                        "Skipping relay joinServer: yielding Mojang's shared limiter to vanilla");
                WebSocket ws = socket;
                if (ws != null) {
                    abortQuietly(ws);
                }
                // Schedule the retry PAST the window, not on the 1s starting backoff. Otherwise the
                // next attempt fires while we are still yielding, re-connects, gets here again, and
                // loops the WebSocket handshake every second for the whole 20s — harmless (no
                // joinServer is called) but pointless churn. One retry once the window clears is enough.
                backoffMs = Math.max(backoffMs, remainingYieldMs());
                scheduleReconnect(gen);
                return;
            }
            try {
                Minecraft mc = Minecraft.getInstance();
                mc.services().sessionService().joinServer(
                        mc.getUser().getProfileId(), mc.getUser().getAccessToken(), serverId);
                JsonObject o = new JsonObject();
                o.addProperty("type", "auth-response");
                sendJson(o);
            } catch (Exception e) {
                // joinServer also fails transiently (Mojang outage, rate limit, timeout); killing
                // the relay permanently would leave the HUD silently dead for the session. Retry
                // with backoff — the cap keeps a genuinely offline account from hammering Mojang.
                if (isRateLimited(e)) {
                    // Retrying inside authlib's window just gets refused again and re-arms the same
                    // failure, so step outside it. Logged at debug: this is self-correcting and the
                    // warn-level spam was itself part of what users were reporting.
                    TeamLocatorConstants.LOGGER.debug(
                            "Mojang rate-limited joinServer, backing off {}s", RATE_LIMIT_BACKOFF_MS / 1000);
                    lastRateLimitMs = System.currentTimeMillis();
                    backoffMs = Math.max(backoffMs, RATE_LIMIT_BACKOFF_MS);
                } else {
                    TeamLocatorConstants.LOGGER.warn("Mojang joinServer failed, will retry: {}", e.toString());
                }
                WebSocket ws = socket;
                if (ws != null) {
                    abortQuietly(ws); // abort() invokes neither onClose nor onError — no double reconnect
                }
                scheduleReconnect(gen);
            }
        });
    }

    /**
     * Whether a joinServer failure is Mojang's client-side rate limiter rather than a real fault.
     *
     * <p>Matched on the message across the cause chain rather than on an exception type: authlib
     * signals this through a general-purpose exception, so the type alone doesn't identify it, and
     * the wrapper class has changed between versions while the wording has not. A miss here is
     * harmless — it just falls back to the ordinary retry path.
     */
    /** Whether a rate-limit refusal happened recently enough that another join would likely refuse too. */
    private boolean rateLimitedRecently() {
        long at = lastRateLimitMs;
        return at != 0L && System.currentTimeMillis() - at < RATE_LIMIT_BACKOFF_MS;
    }

    /**
     * Record that the player just joined a Minecraft server. Vanilla calls Mojang's {@code joinServer}
     * during that join, and authlib shares ONE rate limiter (~one call per 15s) between vanilla and
     * us — so if our relay auth fires its own joinServer in the same window, one of the two is refused
     * with "RateLimiter disallowed request". Whichever loses re-arms the limiter, and if it's vanilla
     * that loses, the player's own server connection fails.
     *
     * <p>Called from the JOIN handler, which runs on the very tick the player enters the world —
     * moments after vanilla's join call. Our first relay auth after this yields the limiter to vanilla
     * (see {@link #onChallenge}); pings resume a few seconds later, and the player's join is never at
     * risk.
     */
    public void noteServerJoin() {
        lastServerJoinMs = System.currentTimeMillis();
    }

    /** Whether a server join happened recently enough that vanilla may still hold the shared limiter. */
    private boolean serverJoinRecently() {
        long at = lastServerJoinMs;
        return at != 0L && System.currentTimeMillis() - at < RATE_LIMIT_BACKOFF_MS;
    }

    /**
     * Whether we should skip our joinServer for now and let vanilla have the shared Mojang limiter:
     * either Mojang already refused us recently, or the player just joined a server and vanilla's own
     * join is likely still inside the limiter's window.
     */
    private boolean shouldYieldJoinServer() {
        return rateLimitedRecently() || serverJoinRecently();
    }

    /**
     * Milliseconds until the shared-limiter window clears for whichever reason we are yielding, plus
     * a small margin. Used to schedule one retry just past the window rather than churning inside it.
     * Never below {@link #MAX_BACKOFF_MS} so a stale clock or an already-expired timestamp still backs
     * off sensibly rather than retrying immediately.
     */
    private long remainingYieldMs() {
        long now = System.currentTimeMillis();
        long newest = Math.max(lastRateLimitMs, lastServerJoinMs);
        long elapsed = newest == 0L ? RATE_LIMIT_BACKOFF_MS : now - newest;
        long remaining = RATE_LIMIT_BACKOFF_MS - elapsed + 1_000L; // +1s margin past the window
        return Math.max(MAX_BACKOFF_MS, remaining);
    }

    private static boolean isRateLimited(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String msg = t.getMessage();
            if (msg != null && msg.toLowerCase(java.util.Locale.ROOT).contains("ratelimiter")) {
                return true;
            }
            if (t.getCause() == t) {
                break; // self-referential cause chain; don't spin
            }
        }
        return false;
    }

    /**
     * The relay refused our handshake. This is not necessarily fatal: when the relay reboots it
     * loses the nonce it issued us, so an in-flight handshake — and any reconnect racing the
     * restart — comes back rejected. Treating that as permanent (the old behavior) left every
     * connected client dead until a manual reconnect, even once the relay was back.
     *
     * <p>So retry on the normal backoff, but floor the delay at {@link #AUTH_FAIL_BACKOFF_MS}: a
     * genuinely doomed account (banned, bad session) then re-handshakes only every 15s rather than
     * hammering Mojang's session server, and the socket is aborted first so the relay is not left
     * holding a dead connection.
     */
    private void onAuthFail(String reason, long gen) {
        TeamLocatorConstants.LOGGER.warn("Relay rejected auth ({}), retrying in {}s",
                reason, AUTH_FAIL_BACKOFF_MS / 1000);
        // A ban is a standing state, not a transient failure: say so plainly, and only once, rather
        // than letting the generic "disconnected, reconnecting..." toast repeat on every retry and
        // imply the relay is merely down. Older relays never send this code, so nothing changes for
        // them. We still retry on the same floor — a lifted ban then reconnects on its own.
        if (BANNED_REASON.equals(reason)) {
            // A live session kicked by a new ban is no outage either: without this it would count as
            // a lost connection below, and that toast would replace this one with the wrong reason.
            authenticated = false;
            cancelLostToast();
            if (!banned) {
                banned = true;
                RelayToasts.banned();
            }
        } else {
            banned = false;
        }
        WebSocket ws = socket;
        if (ws != null) {
            abortQuietly(ws); // abort() invokes neither onClose nor onError — no double reconnect
        }
        backoffMs = Math.max(backoffMs, AUTH_FAIL_BACKOFF_MS);
        scheduleReconnect(gen);
    }

    private void onAuthOk(JsonObject obj) {
        authenticated = true;
        customColor = obj.has("customColor") && obj.get("customColor").getAsBoolean();
        // Before trust is pushed below, which the settings may change. A relay too old to send any
        // puts them back to the built-in ones.
        RelaySettings.apply(obj.has("config") && obj.get("config").isJsonObject()
                ? RelaySettings.parse(obj.getAsJsonObject("config")) : null);
        // Remember which account this socket is verified as, so a later server transfer can reuse it
        // (set-scope, no re-auth) only while the player is still that account. getUser() is who we
        // just called joinServer as, which is exactly what the relay verified.
        var user = Minecraft.getInstance().getUser();
        authedUuid = user != null ? user.getProfileId() : null;
        // Back to a snappy retry now the relay is known good — unless Mojang rate-limited us
        // recently. A connection that authenticates then drops seconds later (relay restarting, bad
        // link) would otherwise restart the 1s/2s/4s ladder and spend every rung inside authlib's
        // ~15s joinServer window, which is exactly the loop that produced the reports.
        backoffMs = rateLimitedRecently() ? RATE_LIMIT_BACKOFF_MS : 1_000L;
        TeamLocatorConstants.LOGGER.info("Relay authenticated");
        // Balance the "lost" toast, so the user knows teammates are live again. Silent on a first
        // connect, or back within the grace period, neither of which announced anything.
        cancelLostToast();
        banned = false; // let in, so a later ban is a new one to tell them about
        if (notifiedDisconnect) {
            notifiedDisconnect = false;
            RelayToasts.connectionRestored();
        }
        // The relay lost our routing state with the old socket; push it fresh. Armor is only sent
        // on change, so without this a reconnect (a relay reboot, say) would leave teammates seeing
        // no armor for us until our next equipment change.
        sendTrust(sharingSet.get(), alertSet.get());
        // The group revisions we have cached; the relay answers with whatever moved since.
        dev.spog.teamlocator.client.groups.Groups.sync();
        onReauthenticated.run();
    }

    private void onSnapshot(JsonObject obj) {
        if (!obj.has("entries") || !obj.get("entries").isJsonArray()) {
            return;
        }
        for (var el : obj.getAsJsonArray("entries")) {
            try {
                JsonObject e = el.getAsJsonObject();
                UUID id = UUID.fromString(e.get("id").getAsString());
                dev.spog.teamlocator.client.PlayerNames.check(id);
                Identifier dim = Identifier.tryParse(e.get("dimension").getAsString());
                ClientState.updatePosition(new TrackedPos(
                        id,
                        e.get("x").getAsDouble(),
                        e.get("y").getAsDouble(),
                        e.get("z").getAsDouble(),
                        dim != null ? dim : Identifier.parse("minecraft:overworld"),
                        parseArmor(e),
                        // Absent from an older client, and from a relay that predates health.
                        e.has("health") ? e.get("health").getAsFloat()
                                : TrackedPos.UNKNOWN_HEALTH,
                        e.has("pingColor") && !e.get("pingColor").isJsonNull()
                                ? e.get("pingColor").getAsString() : null,
                        // Absent from an older client or relay: taken to be our own server.
                        e.has("world") && !e.get("world").isJsonNull()
                                ? e.get("world").getAsString() : null));
            } catch (RuntimeException ex) {
                TeamLocatorConstants.LOGGER.debug("Bad snapshot entry: {}", ex.toString());
            }
        }
    }

    /**
     * A snapshot entry's armor, or an empty list when the teammate shares none (opted out, or the
     * field is simply absent). A malformed piece is skipped rather than dropping the whole entry —
     * losing a teammate's position over one bad armor field would be a poor trade.
     */
    private static List<dev.spog.teamlocator.client.ArmorPiece> parseArmor(JsonObject entry) {
        if (!entry.has("armor") || !entry.get("armor").isJsonArray()) {
            return List.of();
        }
        List<dev.spog.teamlocator.client.ArmorPiece> pieces = new ArrayList<>();
        for (var el : entry.getAsJsonArray("armor")) {
            try {
                JsonObject p = el.getAsJsonObject();
                pieces.add(new dev.spog.teamlocator.client.ArmorPiece(
                        p.get("slot").getAsString(),
                        p.get("item").getAsString(),
                        p.has("damage") ? p.get("damage").getAsInt() : 0,
                        p.has("maxDamage") ? p.get("maxDamage").getAsInt() : 0));
            } catch (RuntimeException ex) {
                TeamLocatorConstants.LOGGER.debug("Bad armor piece: {}", ex.toString());
            }
        }
        return List.copyOf(pieces);
    }

    /**
     * The relay asking, on an older client's behalf, whether we would show their help alert. This
     * client has no alerts, so the answer is always no -- given at once, so their {@code /available}
     * is not left waiting on us until it times out.
     */
    private void onAvailabilityProbe(JsonObject obj) {
        if (!obj.has("probeId")) {
            return;
        }
        JsonObject r = new JsonObject();
        r.addProperty("type", "availability-response");
        r.addProperty("probeId", obj.get("probeId").getAsString());
        r.addProperty("available", false);
        sendJson(r);
    }
}
