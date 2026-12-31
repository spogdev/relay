package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.spog.teamlocator.relay.auth.MojangVerifier;
import dev.spog.teamlocator.relay.auth.Verifier;
import dev.spog.teamlocator.relay.protocol.Messages;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

/**
 * The relay: a WebSocket service that routes coordinates and attack pings between mutually-trusting
 * TeamLocator clients, independently of any Minecraft server. Clients authenticate with their real
 * Mojang account (see {@link MojangVerifier}), so a UUID cannot be impersonated.
 */
public final class RelayServer extends WebSocketServer {
    private static final Logger LOG = LoggerFactory.getLogger(RelayServer.class);

    /** The four armor slots a client may report; anything else is dropped. */
    private static final Set<String> ARMOR_SLOTS = Set.of("head", "chest", "legs", "feet");
    private static final int MAX_ARMOR_PIECES = 4;
    /** Generous bound for a namespaced item id; keeps a hostile client from sending a huge string. */
    private static final int MAX_ITEM_ID_LENGTH = 256;
    /** A position's server-and-world tag: an address and a hex seed, well under this. */
    private static final int MAX_WORLD_LENGTH = 300;

    private final Gson gson = new Gson();
    private final SessionRegistry registry = new SessionRegistry();
    private final RelayRouter router = new RelayRouter(registry);
    private final Verifier verifier;
    /** Sends group frames to a player's live session, if it is new enough to understand them. */
    private final Groups.Out groupsOut = new Groups.Out() {
        @Override
        public Session session(UUID player) {
            Session s = registry.byUuid(player);
            return s != null && s.protocolVersion() >= Messages.GROUPS_VERSION ? s : null;
        }

        @Override
        public void send(Session session, Object message) {
            registry.send(session, message);
        }
    };

    /** Player groups; in memory only until {@link #storeGroupsIn} names a file. */
    private volatile Groups groups = new Groups(null, groupsOut, new ChatLog(null, null, CHAT_KEPT));
    /** Where chat older than the newest {@link #CHAT_KEPT} lines of a group goes, or null. */
    private volatile ChatLog.Archive chatArchive;
    /** How many lines of each group's chat stay on this machine. */
    static final int CHAT_KEPT = 500;

    /** Who may connect and which ping colours an admin forced; open until a dashboard is linked. */
    private volatile Dashboard dashboard = Dashboard.OPEN;

    /** Who has paid to choose their own ping colour; nobody until {@link #storeSupportersIn}. */
    private volatile Supporters supporters = new Supporters(null);

    /** The trust list switch and banners v6+ clients get; the defaults until a file is named. */
    private volatile ClientConfigFile clientConfig = new ClientConfigFile(null);
    private ScheduledExecutorService clientConfigPoll;

    /** MC-server scope claimed at hello time; applied only once auth succeeds. */
    private final Map<Session, String> pendingScopes = new ConcurrentHashMap<>();

    /** Mojang verification is a blocking HTTP call; keep it off the WebSocket I/O threads. */
    private final ExecutorService authPool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "relay-auth");
        t.setDaemon(true);
        return t;
    });

    public RelayServer(InetSocketAddress address) {
        this(address, new MojangVerifier());
    }

    /** Test seam: lets the routing be exercised without live Mojang accounts. */
    RelayServer(InetSocketAddress address, Verifier verifier) {
        super(address);
        this.verifier = verifier;
        setReuseAddr(true);
        router.limitTrust(this::cutOff);
    }

    /** Keep groups in {@code file}, loading any already there. Call before {@link #start}. */
    void storeGroupsIn(java.nio.file.Path file) {
        groups = new Groups(file, groupsOut,
                new ChatLog(file.resolveSibling("chats"), chatArchive, CHAT_KEPT));
    }

    /** Keep who has paid in {@code file}, loading it if it is there. Returns the record to add to. */
    Supporters storeSupportersIn(java.nio.file.Path file) {
        supporters = new Supporters(file);
        return supporters;
    }

    /** The least a payment must be to unlock anything, as the settings screen is told. */
    int supportMinimumPence() {
        return clientConfig.current().supportMinimumPence;
    }

    /** Tells a connected player what they may now do, after a payment or a refund. */
    void supporterChanged(UUID player) {
        Session s = registry.byUuid(player);
        if (s != null && s.protocolVersion() >= Messages.CLIENT_CONFIG_VERSION) {
            registry.send(s, new Messages.Supporter(mayChooseColor(player)));
        }
    }

    /**
     * The colour that replaces the palette check for this player: an administrator's, or else the
     * one they ask for if they have paid to choose it. Null leaves them to their palette.
     */
    String forcedColor(UUID player, String requested) {
        String forced = dashboard.pingColor(player);
        return forced != null ? forced : mayChooseColor(player) ? requested : null;
    }

    /** Whether this player has paid to choose their colour, and the settings still allow it. */
    private boolean mayChooseColor(UUID player) {
        return clientConfig.current().customColors && supporters.has(player);
    }

    /** Archive old group chat here from now on. Call before {@link #storeGroupsIn}. */
    void archiveChatTo(ChatLog.Archive archive) {
        this.chatArchive = archive;
    }

    /**
     * Take the client settings from {@code file} from now on, re-reading it every few seconds and
     * passing changes on to whoever is connected.
     */
    void useClientConfig(java.nio.file.Path file) {
        clientConfig = new ClientConfigFile(file);
        clientConfigPoll = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "relay-client-config");
            t.setDaemon(true);
            return t;
        });
        clientConfigPoll.scheduleWithFixedDelay(this::reloadClientConfig, 5, 5, TimeUnit.SECONDS);
    }

    /** Re-reads the client settings, telling connected v6+ clients if they changed. */
    void reloadClientConfig() {
        if (!clientConfig.reload()) {
            return;
        }
        for (Session s : registry.allSessions()) {
            if (s.protocolVersion() >= Messages.CLIENT_CONFIG_VERSION) {
                registry.send(s, clientConfig.current());
                // The change may have given or taken a colour they paid for.
                registry.send(s, new Messages.Supporter(mayChooseColor(s.uuid())));
            }
        }
    }

    /**
     * With trust lists off, whether {@code to} must not hear from {@code from}: a current client is
     * then reached only through a group, whatever an older client's trust list says.
     */
    private boolean cutOff(UUID from, UUID to) {
        if (clientConfig.current().trustList) {
            return false;
        }
        Session s = registry.byUuid(to);
        return s != null && s.protocolVersion() >= Messages.CLIENT_CONFIG_VERSION
                && !groups.together(from, to, s.scope());
    }

    /**
     * Enforce the dashboard's rules from now on. Admin moderation (blacklist / whitelist, ping
     * colour overrides) lives entirely in the dashboard; the relay only applies what it is told.
     */
    void useDashboard(Dashboard dashboard) {
        this.dashboard = dashboard;
        kickDenied();
    }

    /**
     * Every verified player with the game open, menu and singleplayer included, as the dashboard
     * wants them reported. Each carries its scope, and the dashboard counts playtime only for time
     * on a server or in singleplayer.
     */
    List<Dashboard.Connected> connectedPlayers() {
        List<Dashboard.Connected> out = new ArrayList<>();
        for (Session s : registry.allSessions()) {
            if (s.scope() == null) {
                continue;
            }
            out.add(new Dashboard.Connected(s.uuid(), s.profileName(), s.modVersion, s.protocolVersion(), s.scope()));
        }
        return out;
    }

    @Override
    public void onStart() {
        LOG.info("TeamLocator relay listening on {}", getAddress());
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        registry.open(conn);
        LOG.debug("connection opened from {}", conn.getRemoteSocketAddress());
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        Session s = registry.get(conn);
        if (s != null) {
            pendingScopes.remove(s);
            if (s.authenticated()) {
                router.remove(s.uuid());
                LOG.info("{} disconnected", s.uuid());
            }
        }
        registry.close(conn);
        if (s != null && s.authenticated()) {
            groups.presenceChanged(s.uuid());
        }
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        LOG.warn("socket error: {}", ex.toString());
        if (conn != null) {
            registry.close(conn);
        }
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        Session session = registry.get(conn);
        if (session == null) {
            conn.close();
            return;
        }
        try {
            JsonObject obj = gson.fromJson(message, JsonObject.class);
            if (obj == null || !obj.has("type")) {
                return;
            }
            String type = obj.get("type").getAsString();

            // Only the handshake is allowed before authentication, so an unverified socket can
            // never inject trust state or read anyone's position.
            if (!session.authenticated()) {
                switch (type) {
                    case "hello" -> handleHello(session, obj);
                    case "auth-response" -> handleAuthResponse(session);
                    default -> LOG.debug("dropping {} from unauthenticated socket", type);
                }
                return;
            }

            switch (type) {
                case "set-scope" -> handleSetScope(session, obj);
                case "trust-update" -> handleTrustUpdate(session, obj);
                case "block-update" -> router.setBlocked(session.uuid(), parseUuids(obj, "blocked"));
                case "position-update" -> handlePosition(session, obj);
                case "armor-update" -> handleArmor(session, obj);
                case "ping" -> router.handlePing(session);
                case "availability-query" -> router.handleAvailabilityQuery(session);
                case "availability-response" -> handleAvailabilityResponse(session, obj);
                case "map-ping" -> handleMapPing(session, obj);
                case "remove-map-ping" -> router.removeMapPing(session);
                case "escape-tunnel-used" -> router.useEscapeTunnel(session,
                        UUID.fromString(obj.get("player").getAsString()));
                case "chat" -> handleChat(session, obj);
                case "share-waypoint" -> handleShareWaypoint(session, obj);
                default -> {
                    if (type.startsWith("group-")
                            && session.protocolVersion() >= Messages.GROUPS_VERSION) {
                        handleGroup(session, type, obj);
                    } else {
                        LOG.debug("unknown message type {}", type);
                    }
                }
            }
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException
                 | NullPointerException
                 | UnsupportedOperationException e) {
            LOG.debug("malformed frame: {}", e.toString());
        }
    }

    private void handleHello(Session session, JsonObject obj) {
        if (!obj.has("profileName") || !obj.has("mcServer")) {
            fail(session, "missing fields");
            return;
        }
        int claimed = obj.has("protocolVersion") ? obj.get("protocolVersion").getAsInt() : 0;
        // Accept any client at or above the supported floor. A client older than the floor is
        // genuinely unroutable and is turned away; a client newer than us is served as if it spoke
        // our version — its extra fields are simply ignored downstream — so a not-yet-updated relay
        // never rejects an updated mod. See Messages.MIN_SUPPORTED_VERSION.
        if (claimed < Messages.MIN_SUPPORTED_VERSION) {
            fail(session, "protocol too old (relay supports v" + Messages.MIN_SUPPORTED_VERSION
                    + "+, client is v" + claimed + ")");
            return;
        }
        int negotiated = Math.min(claimed, Messages.PROTOCOL_VERSION);

        String profileName = obj.get("profileName").getAsString();
        String scope = normalizeScope(obj.get("mcServer").getAsString());
        session.beginChallenge(verifier.newChallenge(), profileName, negotiated);
        if (obj.has("modVersion") && obj.get("modVersion").isJsonPrimitive()) {
            String v = obj.get("modVersion").getAsString();
            session.modVersion = v.length() > 32 ? v.substring(0, 32) : v;
        }
        pendingScopes.put(session, scope);

        registry.send(session, new Messages.AuthChallenge(session.pendingServerId()));
    }

    private void handleAuthResponse(Session session) {
        String serverId = session.pendingServerId();
        String profileName = session.pendingProfileName();
        if (serverId == null || profileName == null) {
            fail(session, "no challenge issued");
            return;
        }

        // Skip Mojang's optional IP cross-check (pass null, like vanilla's default). Behind a
        // reverse proxy (Caddy) the remote address is always 127.0.0.1, while Mojang recorded the
        // player's real public IP at joinServer time — the check would fail for every player.
        final java.net.InetAddress ip = null;

        authPool.submit(() -> {
            try {
                UUID verified = verifier.verify(profileName, serverId, ip);
                if (verified == null) {
                    fail(session, "mojang did not verify this session");
                    return;
                }
                // Enforced only now: the access lists are keyed by UUID, and the UUID is not known
                // (and must not be believed) until Mojang has vouched for it.
                if (!dashboard.allows(verified)) {
                    LOG.info("refused {} ({}): denied by the dashboard", profileName, verified);
                    pendingScopes.remove(session);
                    fail(session, Messages.REASON_BANNED);
                    return;
                }
                String scope = pendingScopes.remove(session);
                session.authenticate(verified, scope != null ? scope : "unknown");
                registry.register(session);
                boolean current = session.protocolVersion() >= Messages.CLIENT_CONFIG_VERSION;
                registry.send(session, new Messages.AuthOk(verified.toString(),
                        current ? clientConfig.current() : null, current && mayChooseColor(verified)));
                // Populate the newcomer's HUD immediately with anyone already sharing with them.
                router.sendInitialSnapshot(session);
                // Their groups' other members see them come online. Their own copy of their
                // groups waits for the group-sync naming what they have cached.
                groups.presenceChanged(verified);
                LOG.info("{} ({}) authenticated in scope '{}' (protocol v{})",
                        verified, profileName, session.scope(), session.protocolVersion());
            } catch (Verifier.Unavailable e) {
                LOG.warn("Mojang session server unavailable: {}", e.getCause().toString());
                fail(session, "mojang session server unavailable");
            } catch (Exception e) {
                LOG.warn("auth error", e);
                session.conn().close();
            }
        });
    }

    /**
     * Move an authenticated session to the scope of the server the client just transferred to,
     * without a new Mojang handshake. This is the whole point of the message: a client that keeps its
     * one verified socket across server transfers never calls joinServer again, so it can no longer
     * race vanilla for authlib's shared rate limiter on join.
     *
     * <p>Re-files the session between scope buckets ({@link SessionRegistry#rescope}) so routing
     * follows it, then sends a fresh snapshot for the new scope so the HUD repopulates with the new
     * world's teammates immediately — the same courtesy a full reconnect got via
     * {@link RelayRouter#sendInitialSnapshot}. The session's old-server position is cleared inside
     * rescope, so stale coordinates never leak into the new scope; the client's next position update
     * refills it. Identity is never touched.
     */
    private void handleSetScope(Session session, JsonObject obj) {
        if (!obj.has("mcServer")) {
            return; // nothing to move to; ignore rather than disturb the live session
        }
        String scope = normalizeScope(obj.get("mcServer").getAsString());
        if (scope.equals(session.scope())) {
            return; // already here (e.g. a reconnect that landed on the same server)
        }
        registry.rescope(session, scope);
        router.sendInitialSnapshot(session);
        groups.presenceChanged(session.uuid());
        LOG.info("{} ({}) re-scoped to '{}' without re-auth",
                session.uuid(), session.profileName(), session.scope());
    }

    /** A {@code group-*} request from a v5+ client; see {@link Groups}. */
    private void handleGroup(Session session, String type, JsonObject obj) {
        String group = obj.has("group") ? obj.get("group").getAsString() : null;
        switch (type) {
            case "group-sync" -> {
                Map<String, Integer> known = new java.util.HashMap<>();
                if (obj.has("known") && obj.get("known").isJsonObject()) {
                    for (var e : obj.getAsJsonObject("known").entrySet()) {
                        if (known.size() >= Groups.MAX_GROUPS_PER_PLAYER * 4) {
                            break;
                        }
                        known.put(e.getKey(), e.getValue().getAsInt());
                    }
                }
                if (obj.has("color")) {
                    groups.colorOf(session.uuid(), RelayRouter.resolvePingColor(session.uuid(), str(obj, "color"),
                            forcedColor(session.uuid(), str(obj, "color"))));
                }
                groups.sync(session, known);
            }
            case "group-create" -> groups.create(session,
                    sanitize(str(obj, "name"), Groups.MAX_NAME), sanitize(str(obj, "label"), Groups.MAX_LABEL));
            case "group-rename" -> groups.rename(session, group, sanitize(str(obj, "name"), Groups.MAX_NAME));
            case "group-settings" -> groups.settings(session, group,
                    obj.has("sharing") ? obj.get("sharing").getAsBoolean() : null,
                    obj.has("invites") ? obj.get("invites").getAsBoolean() : null);
            case "group-invite" -> groups.invite(session, group, UUID.fromString(str(obj, "player")),
                    sanitize(str(obj, "name"), 16));
            case "group-uninvite" -> groups.uninvite(session, group, UUID.fromString(str(obj, "player")));
            case "group-answer" -> groups.answer(session, group,
                    obj.has("accept") && obj.get("accept").getAsBoolean());
            case "group-kick" -> groups.kick(session, group, UUID.fromString(str(obj, "player")));
            case "group-admin" -> groups.admin(session, group, UUID.fromString(str(obj, "player")),
                    obj.has("admin") && obj.get("admin").getAsBoolean());
            case "group-transfer" -> groups.transfer(session, group, UUID.fromString(str(obj, "player")));
            case "group-leave" -> groups.leave(session, group);
            case "group-chat" -> groups.chat(session, group, sanitize(str(obj, "text"), MAX_CHAT_LENGTH),
                    RelayRouter.resolvePingColor(session.uuid(), str(obj, "color"),
                            forcedColor(session.uuid(), str(obj, "color"))),
                    obj.has("echo") && obj.get("echo").getAsBoolean());
            case "group-history" -> groups.history(session, group,
                    obj.has("before") && obj.get("before").isJsonPrimitive() ? obj.get("before").getAsLong() : null);
            default -> LOG.debug("unknown group message {}", type);
        }
    }

    private static String str(JsonObject obj, String field) {
        return obj.has(field) && !obj.get(field).isJsonNull() ? obj.get(field).getAsString() : "";
    }

    private void fail(Session session, String reason) {
        registry.send(session, new Messages.AuthFail(reason));
        session.conn().close();
    }

    /**
     * A location ping. The colour the client asks for is only a request — {@link RelayRouter}
     * validates it against the sender's own palette and applies any administrator override, so what
     * goes out is never simply what came in.
     */
    private void handleMapPing(Session session, JsonObject obj) {
        double x = obj.get("x").getAsDouble();
        double y = obj.get("y").getAsDouble();
        double z = obj.get("z").getAsDouble();
        String dimension = obj.has("dimension")
                ? obj.get("dimension").getAsString() : "minecraft:overworld";
        String requested = obj.has("color") ? obj.get("color").getAsString() : null;
        String kind = Messages.pingKind(obj.has("kind") ? obj.get("kind").getAsString() : null);
        router.broadcastMapPing(session, x, y, z, dimension, requested,
                forcedColor(session.uuid(), requested), kind);
    }

    /** Longest chat message the relay will relay; longer ones are truncated rather than rejected. */
    private static final int MAX_CHAT_LENGTH = 256;
    /** Longest waypoint name accepted, for the same reason. */
    private static final int MAX_WAYPOINT_NAME = 48;

    /**
     * Fan a chat message out to the sender's mutually trusted peers.
     *
     * <p>The text is sanitised here rather than trusted: it is player-authored input that ends up
     * rendered in other people's chat, so control characters (including the section sign Minecraft
     * reads as a formatting escape) are stripped and the length is capped. Doing this relay-side
     * means a patched client cannot bypass it.
     */
    private void handleChat(Session session, JsonObject obj) {
        String text = obj.has("text") ? obj.get("text").getAsString() : "";
        text = sanitize(text, MAX_CHAT_LENGTH);
        if (text.isEmpty()) {
            return; // nothing to say; don't spend a broadcast on it
        }
        router.broadcastChat(session, text);
    }

    /** Offer a waypoint to everyone the sender shares with. One-way: see the router for why. */
    private void handleShareWaypoint(Session session, JsonObject obj) {
        String name = sanitize(obj.has("name") ? obj.get("name").getAsString() : "",
                MAX_WAYPOINT_NAME);
        if (name.isEmpty()) {
            name = "Waypoint";
        }
        String dimension = obj.has("dimension")
                ? obj.get("dimension").getAsString() : "minecraft:overworld";
        router.shareWaypoint(session,
                name,
                obj.get("x").getAsInt(),
                obj.get("y").getAsInt(),
                obj.get("z").getAsInt(),
                dimension);
    }

    /**
     * Strip anything that would let player text control how it renders, and bound its length.
     *
     * <p>Removes the section sign (Minecraft's colour/format escape) and any C0/C1 control
     * characters, so a message cannot recolour itself, forge a fake prefix, or inject newlines that
     * would let one message masquerade as several.
     */
    private static String sanitize(String raw, int maxLength) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLength));
        raw.codePoints().forEach(cp -> {
            if (out.length() >= maxLength) {
                return;
            }
            if (cp == '§' || Character.isISOControl(cp)) {
                return;
            }
            out.appendCodePoint(cp);
        });
        return out.toString().trim();
    }

    /** Close every live session the dashboard no longer allows. Runs whenever its rules change. */
    void kickDenied() {
        for (Session s : registry.allSessions()) {
            if (!dashboard.allows(s.uuid())) {
                LOG.info("disconnecting {} ({}): denied by the dashboard", s.profileName(), s.uuid());
                registry.send(s, new Messages.AuthFail(Messages.REASON_BANNED));
                s.conn().close();
            }
        }
    }

    /**
     * Apply both trust sets. {@code alertsWith} gates ping delivery separately from position
     * sharing; an old client omits it, in which case its sharing set doubles as the alert set —
     * exactly the single-set behavior that client was written against.
     */
    private void handleTrustUpdate(Session session, JsonObject obj) {
        Set<UUID> sharing = parseUuids(obj, "sharingWith");
        router.setSharing(session.uuid(), sharing);
        router.setAlerts(session.uuid(),
                obj.has("alertsWith") ? parseUuids(obj, "alertsWith") : sharing);
    }

    private void handlePosition(Session session, JsonObject obj) {
        session.x = obj.get("x").getAsDouble();
        session.y = obj.get("y").getAsDouble();
        session.z = obj.get("z").getAsDouble();
        session.dimension = obj.has("dimension")
                ? obj.get("dimension").getAsString() : "minecraft:overworld";
        // Health rides the position update rather than a message of its own: it changes on the
        // same cadence, is gated by the same sharing trust, and an extra frame per tick would
        // double the chattiest path in the protocol for no benefit. Absent from older clients,
        // which the -1 default leaves as "unknown".
        session.health = obj.has("health") ? obj.get("health").getAsFloat() : -1.0f;
        // Opaque, but untrusted: bounded so a client cannot make every snapshot carry a novel.
        String world = obj.has("world") && !obj.get("world").isJsonNull()
                ? obj.get("world").getAsString() : null;
        session.world = world != null && world.length() <= MAX_WORLD_LENGTH ? world : null;
        // Ping colour rides along for the same reasons, so teammates can tint this player's HUD row
        // to match their pings. Re-resolved rather than trusted: it goes through exactly the
        // validation a ping does, so a client cannot claim a colour outside its own palette, and an
        // administrator's override still wins.
        if (obj.has("pingColor") && !obj.get("pingColor").isJsonNull()) {
            String requested = obj.get("pingColor").getAsString();
            session.pingColor = RelayRouter.resolvePingColor(session.uuid(), requested,
                    forcedColor(session.uuid(), requested));
        }
        session.hasPosition = true;
        router.broadcastPosition(session);
    }

    /**
     * Store the client's reported armor and push it to its viewers. An empty or absent list clears
     * it — that is how a client that turns armor sharing off retracts what it already sent, so the
     * data stops flowing the moment the user opts out rather than lingering until reconnect.
     *
     * <p>Everything here is untrusted client input: the piece count is capped, slots are checked
     * against the four real ones, and item ids are length-bounded, so a hostile client cannot use
     * this to blow up viewers' memory or wedge a frame the relay would then fan out.
     */
    private void handleArmor(Session session, JsonObject obj) {
        List<Messages.ArmorPiece> pieces = null;
        if (obj.has("armor") && obj.get("armor").isJsonArray()) {
            var arr = obj.getAsJsonArray("armor");
            List<Messages.ArmorPiece> parsed = new ArrayList<>();
            for (var el : arr) {
                if (parsed.size() >= MAX_ARMOR_PIECES) {
                    break; // four slots exist; ignore anything beyond them
                }
                Messages.ArmorPiece piece = parseArmorPiece(el);
                if (piece != null) {
                    parsed.add(piece);
                }
            }
            pieces = parsed.isEmpty() ? null : List.copyOf(parsed);
        }
        session.armor = pieces;
        router.broadcastArmor(session);
    }

    /** One armor piece, or null if the entry is malformed or names a slot we don't render. */
    private static Messages.ArmorPiece parseArmorPiece(com.google.gson.JsonElement el) {
        if (!el.isJsonObject()) {
            return null;
        }
        JsonObject o = el.getAsJsonObject();
        if (!o.has("slot") || !o.has("item")) {
            return null;
        }
        String slot = o.get("slot").getAsString();
        if (!ARMOR_SLOTS.contains(slot)) {
            return null;
        }
        String item = o.get("item").getAsString();
        if (item.isEmpty() || item.length() > MAX_ITEM_ID_LENGTH) {
            return null;
        }
        int damage = o.has("damage") ? o.get("damage").getAsInt() : 0;
        int maxDamage = o.has("maxDamage") ? o.get("maxDamage").getAsInt() : 0;
        return new Messages.ArmorPiece(slot, item, Math.max(0, damage), Math.max(0, maxDamage));
    }

    /** A probed client's answer for {@code /available}; a frame without a probeId is dropped. */
    private void handleAvailabilityResponse(Session session, JsonObject obj) {
        if (!obj.has("probeId")) {
            return;
        }
        boolean available = obj.has("available") && obj.get("available").getAsBoolean();
        router.handleAvailabilityResponse(session, obj.get("probeId").getAsString(), available);
    }

    private Set<UUID> parseUuids(JsonObject obj, String field) {
        Set<UUID> out = new LinkedHashSet<>();
        if (!obj.has(field) || !obj.get(field).isJsonArray()) {
            return out;
        }
        for (var el : obj.getAsJsonArray(field)) {
            try {
                out.add(UUID.fromString(el.getAsString()));
            } catch (IllegalArgumentException ignored) {
                // Skip a malformed UUID rather than discarding the whole update.
            }
        }
        return out;
    }

    /**
     * Mirror the mod's address normalization so scopes line up with its per-server trust lists.
     *
     * <p>Case and whitespace only. The client now sends the resolved {@code ip:port} of its live
     * connection, which is already canonical, so there is nothing here to reconcile — and stripping
     * {@code :25565} the way this used to would actively break it: a server really running on
     * {@code 1.2.3.4:25565} would keep its port client-side and lose it here, putting the two
     * halves of one scope in different buckets.
     *
     * <p>Older clients still send a typed address, which lands in its own scope. That is a
     * cosmetic split during a version transition — those clients cannot see the new ones anyway,
     * since the scope key is what changed — and it resolves as soon as they update.
     */
    static String normalizeScope(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unknown";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public void stop(int timeout) throws InterruptedException {
        authPool.shutdownNow();
        if (clientConfigPoll != null) {
            clientConfigPoll.shutdownNow();
        }
        router.shutdown();
        groups.flush();
        super.stop(timeout);
    }
}
